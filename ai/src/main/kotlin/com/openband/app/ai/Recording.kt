package com.openband.app.ai

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import com.openband.app.model.AssistantProblem
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Turns a whole recording into text. Fails with a [ModelException]. */
interface Transcriber {
    /** @param audio AAC with ADTS headers */
    suspend fun transcribe(audio: ByteArray): String
}

/** An open microphone. Its calls arrive on the thread that made it. */
internal interface Microphone {
    interface Listener {
        /** 0..1, several times a second. */
        fun level(value: Float)
        /** Something else took the microphone. */
        fun lost()
    }
    /** False when it can't be opened. */
    fun open(listener: Listener): Boolean
    /** Lets go of the microphone and gives everything it heard. Also works after [Listener.lost]. */
    fun close(): ByteArray
}

/**
 * Records a whole message and has it turned into text in one go, so that no pause costs a word. The recording is held
 * in memory until its text is there, and can be tried again until then. Used from one thread only.
 */
internal class WholeMessage(private val scope: CoroutineScope, private val state: MutableStateFlow<VoiceState>, private val now: () -> Long) {
    private var microphone: Microphone? = null
    private var transcriber: Transcriber? = null
    private var watch: Job? = null
    private var writing: Deferred<String?>? = null
    private var audio: ByteArray? = null
    private var startedMs = 0L
    private var heardMs = 0L
    private var heard = false

    val active get() = microphone != null || writing?.isActive == true

    fun start(microphone: Microphone, transcriber: Transcriber) {
        cancel()
        this.transcriber = transcriber
        startedMs = now(); heardMs = startedMs; heard = false
        val opened = microphone.open(object : Microphone.Listener {
            override fun level(value: Float) {
                if (this@WholeMessage.microphone !== microphone) return
                if (value >= SOUND) { heard = true; heardMs = now() }
                state.value = VoiceState.Listening("", value)
            }
            override fun lost() { if (this@WholeMessage.microphone === microphone) endedBy(VoiceProblem.MICROPHONE_BUSY) }
        })
        if (!opened) { microphone.close(); state.value = VoiceState.Problem(VoiceProblem.MICROPHONE_BUSY); return }
        this.microphone = microphone
        state.value = VoiceState.Listening("", 0f)
        watch = scope.launch {
            while (true) {
                delay(1_000)
                // Someone who forgot about it doesn't want an open microphone.
                if (now() - heardMs > SILENCE_MS) { endedBy(VoiceProblem.NOTHING_HEARD); break }
                if (now() - startedMs > LONGEST_MS) { endedBy(VoiceProblem.FAILED); break }
            }
        }
    }

    suspend fun finish(): String? {
        if (microphone == null) return null
        letGo()
        return write(null)
    }

    suspend fun again(): String? = if (audio == null || active) null else write(null)

    /** Lets go of the microphone at once. What was said so far still becomes text, and is shown with the problem. */
    fun endedBy(why: VoiceProblem) {
        if (microphone == null) return
        letGo()
        scope.launch { write(why) }
    }

    fun cancel() {
        microphone?.also { microphone = null }?.close()
        watch?.cancel(); writing?.cancel(); writing = null
        audio = null
        state.value = VoiceState.Off
    }

    private fun letGo() {
        val m = microphone ?: return
        microphone = null
        watch?.cancel()
        val all = m.close()
        // Nobody needs to get a recording of silence.
        audio = all.takeIf { heard && it.isNotEmpty() }
    }

    private suspend fun write(why: VoiceProblem?): String? {
        val sound = audio
        if (sound == null) { state.value = VoiceState.Problem(why ?: VoiceProblem.NOTHING_HEARD); return null }
        state.value = VoiceState.Writing
        val work = scope.async {
            try {
                val text = transcriber!!.transcribe(sound).trim()
                audio = null
                state.value = when { why != null -> VoiceState.Problem(why, text); text.isEmpty() -> VoiceState.Problem(VoiceProblem.NOTHING_HEARD); else -> VoiceState.Off }
                text.takeIf { it.isNotEmpty() && why == null }
            } catch (e: ModelException) {
                state.value = VoiceState.Problem(if (e.problem == AssistantProblem.OFFLINE) VoiceProblem.OFFLINE else VoiceProblem.FAILED)
                null
            }
        }
        writing = work
        // Cancelled by cancel(), which has set the state.
        return try { work.await() } catch (e: kotlinx.coroutines.CancellationException) { if (work.isCancelled) null else throw e }
    }

    private companion object {
        /** Speech close to the phone is well above this, a quiet room below. */
        const val SOUND = 0.25f
        const val SILENCE_MS = 3 * 60_000L
        const val LONGEST_MS = 15 * 60_000L
    }
}

/** Records speech as AAC in memory, about 250 kB a minute. */
internal class PhoneMicrophone(private val onMain: (() -> Unit) -> Unit) : Microphone {
    private val out = ByteArrayOutputStream()
    @Volatile private var running = false
    private var worker: Thread? = null

    // Checked by PhoneVoice right before.
    @SuppressLint("MissingPermission")
    override fun open(listener: Microphone.Listener): Boolean {
        val smallest = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (smallest <= 0) return false
        // A buffer of two seconds, so that a busy phone loses nothing.
        val record = try { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(smallest, RATE * 4)) } catch (_: IllegalArgumentException) { return false }
        val codec = try {
            MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 32_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2)
                }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
        } catch (_: Exception) { record.release(); return false }
        val started = record.state == AudioRecord.STATE_INITIALIZED && runCatching { record.startRecording() }.isSuccess && record.recordingState == AudioRecord.RECORDSTATE_RECORDING
        if (!started) { record.release(); codec.release(); return false }
        running = true
        val watcher = object : AudioManager.AudioRecordingCallback() {
            // During a call, Android hands out silence instead of an error.
            override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                if (running && configs.any { it.clientAudioSessionId == record.audioSessionId && it.isClientSilenced }) listener.lost()
            }
        }
        record.registerAudioRecordingCallback({ onMain(it::run) }, watcher)
        worker = thread(name = "voice") {
            val samples = ShortArray(CHUNK)
            var done = 0L
            try {
                while (running) {
                    val n = record.read(samples, 0, CHUNK)
                    if (n < 0) { onMain(listener::lost); break }
                    if (n == 0) continue
                    encode(codec, samples, n, done * 1_000_000 / RATE, last = false); done += n
                    val level = level(samples, n)
                    onMain { if (running) listener.level(level) }
                }
                encode(codec, samples, 0, done * 1_000_000 / RATE, last = true)
            } catch (_: IllegalStateException) {
                onMain(listener::lost)
            } finally {
                runCatching { record.unregisterAudioRecordingCallback(watcher) }
                runCatching { record.stop() }; record.release()
                runCatching { codec.stop() }; codec.release()
            }
        }
        return true
    }

    override fun close(): ByteArray {
        running = false
        worker?.join(1_500)
        return synchronized(out) { out.toByteArray() }
    }

    private fun encode(codec: MediaCodec, samples: ShortArray, n: Int, timeUs: Long, last: Boolean) {
        var i: Int
        do { i = codec.dequeueInputBuffer(20_000); drain(codec, false) } while (i < 0)
        val buffer = codec.getInputBuffer(i)!!
        buffer.clear(); buffer.order(java.nio.ByteOrder.nativeOrder()).asShortBuffer().put(samples, 0, n)
        codec.queueInputBuffer(i, 0, n * 2, timeUs, if (last) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
        drain(codec, last)
    }

    private fun drain(codec: MediaCodec, toEnd: Boolean) {
        val info = MediaCodec.BufferInfo()
        var empty = 0
        while (true) {
            val i = codec.dequeueOutputBuffer(info, if (toEnd) 20_000 else 0)
            if (i < 0) { if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue; if (!toEnd || ++empty > 25) return else continue }
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val frame = ByteArray(info.size)
                codec.getOutputBuffer(i)!!.apply { position(info.offset); get(frame) }
                synchronized(out) { out.write(Adts.header(frame.size)); out.write(frame) }
            }
            codec.releaseOutputBuffer(i, false)
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    companion object {
        const val RATE = 16_000
        private const val CHUNK = 1_600
        /** -60 dB is 0 and -10 dB is 1. */
        fun level(samples: ShortArray, n: Int): Float {
            var sum = 0.0
            for (i in 0 until n) sum += samples[i].toDouble() * samples[i]
            val db = 20 * log10(maxOf(sqrt(sum / n) / 32768, 1e-6))
            return ((db + 60) / 50).toFloat().coerceIn(0f, 1f)
        }
    }
}

/** What goes before each AAC frame, so that the recording can be played without a file around it. */
internal object Adts {
    /** AAC-LC, 16 kHz, one channel. */
    fun header(frame: Int): ByteArray {
        val size = frame + 7
        return intArrayOf(0xFF, 0xF1, (1 shl 6) or (8 shl 2), (1 shl 6) or (size shr 11), (size shr 3) and 0xFF, ((size and 7) shl 5) or 0x1F, 0xFC).map { it.toByte() }.toByteArray()
    }
}
