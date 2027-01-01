package com.openband.app.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.net.ConnectivityManager
import android.os.Bundle
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.openband.app.model.VoiceInput
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Speech to text. When the person has agreed to it, the whole message is recorded and [transcriber] turns it into text
 * in one go. Otherwise the recognizer that runs on the phone itself does it in short rounds, or the one that may go
 * online, which needs an agreement of its own. English only, like the rest of the assistant.
 */
class PhoneVoice(private val context: Context, private val transcriber: Transcriber? = null) : VoiceInput {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val current = MutableStateFlow<VoiceState>(VoiceState.Off)
    private val dictation = Dictation(scope, current, System::currentTimeMillis)
    private val recording = WholeMessage(scope, current, System::currentTimeMillis)
    private var preparing: Job? = null

    override val state: StateFlow<VoiceState> = current.asStateFlow()

    init { (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(Leaving(scope) { recording.endedBy(VoiceProblem.MICROPHONE_BUSY) }) }

    override fun start(allowOnline: Boolean, record: Boolean) {
        if (dictation.active || recording.active) return
        recording.cancel()
        when {
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> dictation.problem(VoiceProblem.NO_PERMISSION)
            // Without a network, the phone's own recognizer still works.
            record && transcriber != null && (transcriber as? LanguageModel)?.enabled?.value != false && online() -> recording.start(PhoneMicrophone { work -> context.mainExecutor.execute(work) }, transcriber)
            allowOnline && SpeechRecognizer.isRecognitionAvailable(context) -> {
                val language = wanted().first()
                dictation.start { AndroidRecognizer(SpeechRecognizer.createSpeechRecognizer(context), intent(language)) }
            }
            SpeechRecognizer.isOnDeviceRecognitionAvailable(context) -> {
                dictation.preparing()
                preparing = scope.launch {
                    val language = installedLanguage()
                    if (language == null) dictation.problem(elsewhere())
                    else dictation.start { AndroidRecognizer(SpeechRecognizer.createOnDeviceSpeechRecognizer(context), intent(language)) }
                }
            }
            else -> dictation.problem(elsewhere())
        }
    }

    override suspend fun again(): String? = recording.again()

    override suspend fun finish(): String? {
        if (recording.active) return recording.finish()
        // Nothing can have been said while the speech model was still on its way.
        if (preparing?.isActive == true) { preparing?.cancel(); dictation.problem(VoiceProblem.NOTHING_HEARD); return null }
        return dictation.finish()
    }

    override fun cancel() { preparing?.cancel(); dictation.cancel(); recording.cancel() }

    private fun online() = context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

    private fun elsewhere() = if (SpeechRecognizer.isRecognitionAvailable(context)) VoiceProblem.ONLINE_ONLY else VoiceProblem.NOT_AVAILABLE

    /** English as the person has it set, then the kinds most phones have. */
    private fun wanted(): List<String> {
        val locales = context.resources.configuration.locales
        val own = (0 until locales.size()).map { locales[it] }.filter { it.language == Locale.ENGLISH.language && it.country.isNotEmpty() }.map { it.toLanguageTag() }
        return (own + listOf("en-US", "en-GB", "en-CA", "en-IN", "en-AU")).distinct()
    }

    private fun List<String>.english(): String? = wanted().firstNotNullOfOrNull { w -> find { it.replace('_', '-').equals(w, ignoreCase = true) } }
        ?: find { it.startsWith("en", ignoreCase = true) }

    /** Fetches the speech model when the phone doesn't have it yet. null when it can't do English by itself. */
    private suspend fun installedLanguage(): String? {
        // Before Android 13 a phone can't be asked, so it is simply tried.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return wanted().first()
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        try {
            val support = withTimeoutOrNull(SUPPORT_MS) { support(recognizer) } ?: return wanted().first()
            support.installedOnDeviceLanguages.english()?.let { return it }
            val language = (support.supportedOnDeviceLanguages + support.pendingOnDeviceLanguages).english() ?: return null
            if (!download(recognizer, language)) return null
            return language
        } finally {
            recognizer.destroy()
        }
    }

    @SuppressLint("NewApi") // Only called on Android 13 and later.
    private suspend fun support(recognizer: SpeechRecognizer): RecognitionSupport? = suspendCancellableCoroutine { go ->
        recognizer.checkRecognitionSupport(intent(wanted().first()), context.mainExecutor, object : RecognitionSupportCallback {
            override fun onSupportResult(support: RecognitionSupport) { if (go.isActive) go.resume(support) }
            override fun onError(error: Int) { if (go.isActive) go.resume(null) }
        })
    }

    @SuppressLint("NewApi")
    private suspend fun download(recognizer: SpeechRecognizer, language: String): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 13 fetches it without saying when it is done.
            recognizer.triggerModelDownload(intent(language))
            return false
        }
        return withTimeoutOrNull(DOWNLOAD_MS) {
            suspendCancellableCoroutine { go ->
                fun done(ok: Boolean) { if (go.isActive) go.resume(ok) }
                recognizer.triggerModelDownload(intent(language), context.mainExecutor, object : ModelDownloadListener {
                    override fun onProgress(completedPercent: Int) { if (go.isActive) dictation.preparing(completedPercent.coerceIn(0, 100)) }
                    override fun onSuccess() = done(true)
                    // Android fetches it later, for example on Wi-Fi.
                    override fun onScheduled() = done(false)
                    override fun onError(error: Int) = done(false)
                })
            }
        } ?: false
    }

    private fun intent(language: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
        .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        // Fewer rounds, so fewer seams. Recognizers may ignore this.
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS)
        .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, PAUSE_MS)

    private companion object {
        const val SUPPORT_MS = 3_000L
        const val DOWNLOAD_MS = 10 * 60_000L
        const val PAUSE_MS = 5_000
    }
}

/** Calls [onLeave] when the app goes to the background, but not when folding or turning the phone rebuilds its screen. */
private class Leaving(private val scope: CoroutineScope, private val onLeave: () -> Unit) : Application.ActivityLifecycleCallbacks {
    private var shown = 0
    private var wait: Job? = null
    override fun onActivityStarted(activity: Activity) { shown++; wait?.cancel() }
    override fun onActivityStopped(activity: Activity) { if (--shown <= 0) { shown = 0; wait?.cancel(); wait = scope.launch { delay(1_500); onLeave() } } }
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

private class AndroidRecognizer(private val recognizer: SpeechRecognizer, private val intent: Intent) : Recognizer {
    override fun listen(listener: Recognizer.Listener) {
        recognizer.setRecognitionListener(object : RecognitionListener {
            private fun Bundle?.words() = this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            override fun onReadyForSpeech(params: Bundle?) = listener.ready()
            override fun onPartialResults(partialResults: Bundle?) = listener.partial(partialResults.words())
            override fun onResults(results: Bundle?) = listener.final(results.words())
            // Android gives about -2 for silence and 10 for a loud voice.
            override fun onRmsChanged(rmsdB: Float) = listener.level(((rmsdB + 2) / 12).coerceIn(0f, 1f))
            override fun onError(error: Int) = listener.failed(failure(error))
            override fun onBeginningOfSpeech() = Unit
            override fun onEndOfSpeech() = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(intent)
    }
    override fun stop() = recognizer.stopListening()
    override fun close() = recognizer.destroy()

    private fun failure(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> Failure.SILENCE
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> Failure.NO_PERMISSION
        SpeechRecognizer.ERROR_AUDIO -> Failure.MICROPHONE
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> Failure.OFFLINE
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> Failure.LANGUAGE
        else -> Failure.HICCUP
    }
}
