package com.openband.app.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.openband.app.model.Assistant
import com.openband.app.model.AssistantProblem
import com.openband.app.model.AssistantReply
import com.openband.app.model.Draft
import com.openband.app.model.DraftState
import com.openband.app.model.Insight
import com.openband.app.model.KeyCheck
import com.openband.app.model.Remembered
import com.openband.app.model.VoiceInput
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch

private val questions = listOf("How did I sleep this week?", "How is my resting heart rate?", "Was my strain higher than usual?")

private const val PAGE = 50
private const val QUIET_MS = 3 * 60 * MINUTE

/** The text not sent yet, and whether speech may go online. Kept while the person looks at another tab. */
internal class Composer(text: String = "", online: Boolean = false) {
    var text by mutableStateOf(text)
    var online by mutableStateOf(online)
    /** A whole recording is with [VoiceInput], so a problem can be tried again. */
    var recorded by mutableStateOf(false)

    companion object {
        val Saver = listSaver<Composer, Any>({ listOf(it.text, it.online) }, { Composer(it[0] as String, it[1] as Boolean) })
    }
}

/**
 * The one conversation, newest at the bottom. Older messages load on the way up.
 *
 * @param scope outlives this tab, so that leaving it loses neither the last words nor a save
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalCoroutinesApi::class)
@Composable
internal fun ChatScreen(assistant: Assistant, voice: VoiceInput?, composer: Composer, scope: CoroutineScope, now: () -> Long, zone: ZoneId, unit: WeightUnit, /** Whether voice messages are recorded, null until asked. */ record: Boolean?, onRecord: (Boolean) -> Unit, /** The next thing it began to send that the person has not read about, one at a time so that none is overlooked. */ newSends: String?, onSendsRead: () -> Unit, /** What the band says, above the chat. */ strip: @Composable () -> Unit, /** What the day looks like so far, null until it is read. */ words: Headline?, insight: Insight?, onInsight: () -> Unit, onMore: () -> Unit, onSetup: () -> Unit) {
    val palette = LocalPalette.current
    val enabled by assistant.enabled.collectAsStateWithLifecycle()
    val answering by assistant.answering.collectAsStateWithLifecycle()
    var latest by remember { mutableIntStateOf(PAGE) }
    val messages = remember(assistant) { snapshotFlow { latest }.flatMapLatest(assistant::messages) }.collectAsStateWithLifecycle(null).value
    val rows = remember(messages, zone) { chatRows(messages.orEmpty(), zone) }
    val today = Instant.ofEpochMilli(now()).atZone(zone).toLocalDate()
    /** The message being saved or taken back, and those where that failed. */
    var storing by remember { mutableStateOf<Long?>(null) }
    val failed = remember { mutableStateMapOf<Long, String>() }
    fun store(id: Long, problem: String, work: suspend () -> Boolean) {
        if (storing != null) return
        storing = id
        failed -= id
        scope.launch { try { if (!work()) failed[id] = problem } finally { storing = null } }
    }

    /** A new day, or a while after the last message, starts with the day and not with an old answer. What was said is above it. */
    val greets = words != null && !answering && messages.orEmpty().lastOrNull()?.let { now() - it.timeMs > QUIET_MS || Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalDate() != today } == true

    val list = rememberLazyListState()
    val loaded by rememberUpdatedState(messages?.size ?: 0)
    LaunchedEffect(list) {
        snapshotFlow { list.layoutInfo.run { visibleItemsInfo.lastOrNull()?.index ?: 0 } >= list.layoutInfo.totalItemsCount - 5 && loaded >= latest }
            .collect { if (it) latest += PAGE }
    }
    val newest = messages?.lastOrNull()?.id
    var seen by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(newest) {
        val first = seen == null
        seen = newest
        if (newest == null || first) return@LaunchedEffect
        list.scrollToItem(0)
        // A long reply starts at its top, so its entries are read before Save is reached.
        val row = snapshotFlow { list.layoutInfo.visibleItemsInfo.find { it.key == newest } }.filterNotNull().first()
        val room = list.layoutInfo.run { viewportEndOffset - viewportStartOffset - beforeContentPadding - afterContentPadding }
        if (row.size > room) list.scrollBy((row.size - room).toFloat())
    }

    val typing = WindowInsets.isImeVisible
    Surface(Modifier.fillMaxSize(), color = palette.surface, contentColor = palette.ink) {
        Column(if (typing) Modifier.imePadding() else Modifier.navigationBarsPadding()) {
            Box(Modifier.statusBarsPadding()) { if (!typing) strip() }
            // Not while typing, when there is too little room for it. It stays until it is closed.
            if (enabled && newSends != null && !typing) SendsCard(newSends, onSendsRead, onSetup)
            if (messages != null && messages.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Gutter)) {
                    if (words != null && !typing) Text(words.title, Modifier.padding(bottom = 24.dp).semantics { heading() }, style = Type.headline)
                    Welcome(enabled, assistant::send, onSetup)
                    if (answering) Working()
                }
            } else {
                LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, PaddingValues(start = Gutter, end = Gutter, top = if (greets) 0.dp else Gutter, bottom = Gutter), reverseLayout = true) {
                    // Always there, so the list stays at the bottom when a message arrives.
                    item("end") { Box(Modifier.heightIn(min = 1.dp)) { if (answering) Working() } }
                    if (greets) item("greeting") {
                        Greeting(words, if (voice != null) "Tap the microphone and tell me what you ate, drank, did or how you feel. I fill in the rest." else "Tell me what you ate, drank, did or how you feel. I fill in the rest.", Modifier.fillParentMaxHeight().padding(top = 24.dp, bottom = 4.dp), insight?.title, onInsight)
                    }
                    items(rows, { if (it is ChatRowItem.Message) it.message.id else "$it" }) { row ->
                        when (row) {
                            is ChatRowItem.Day -> Text(dayName(row.date, today), Modifier.fillMaxWidth().padding(bottom = 16.dp).semantics { heading() }, style = Type.small, color = palette.muted, textAlign = TextAlign.Center)
                            is ChatRowItem.Message -> Box(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
                                val m = row.message
                                m.said?.let { Said(it, Modifier.align(Alignment.CenterEnd)) }
                                m.reply?.let { reply ->
                                    ReplyBlock(
                                        reply, m.drafts, m.id == newest, storing != null, failed[m.id], now(), zone, unit, enabled, assistant::send,
                                        onLeaveOut = { store(m.id, "") { assistant.leaveOut(m.id, it); true } },
                                        onSave = { store(m.id, "This could not be saved. Nothing was stored.") { assistant.save(m.id) } },
                                        onUndo = { store(m.id, "This could not be taken back.") { assistant.undo(m.id) } },
                                        onSetup = onSetup,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            ComposerBar(composer, voice, scope, answering, assistant, enabled, record, onRecord, onMore)
        }
    }
}

@Composable
private fun Said(text: String, modifier: Modifier) {
    Surface(modifier.widthIn(max = 280.dp), shape = RectangleShape, color = LocalPalette.current.strong, contentColor = LocalPalette.current.onStrong) {
        Text(text, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
    }
}

/** What agreeing to a recording means, also on the setup page. */
private const val RECORDING = "Your recording goes to OpenRouter and a transcription provider that promises not to keep it."

/** Problems that a second try with the same recording can get past. */
private val retried = setOf(VoiceProblem.OFFLINE, VoiceProblem.FAILED)

/** Typing, or talking. With nothing typed, the main button is the microphone. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ComposerBar(composer: Composer, voice: VoiceInput?, scope: CoroutineScope, answering: Boolean, assistant: Assistant, enabled: Boolean, record: Boolean?, onRecord: (Boolean) -> Unit, onMore: () -> Unit) {
    val palette = LocalPalette.current
    val activity = LocalActivity.current
    val context = LocalContext.current
    val heard = voice?.state?.collectAsStateWithLifecycle()?.value ?: VoiceState.Off
    var trouble by rememberSaveable { mutableStateOf<VoiceProblem?>(null) }
    var finishing by remember { mutableStateOf(false) }

    var asking by rememberSaveable { mutableStateOf(false) }
    /** The yes was just given, so listening starts as soon as it has arrived here. */
    var agreed by remember { mutableStateOf(false) }
    val recording = enabled && record == true

    fun start() {
        trouble = null
        asking = false
        composer.recorded = recording
        voice?.start(composer.online, recording)
    }
    /** What was said goes to the assistant, or in the text field while that is busy. */
    fun deliver(send: Boolean = true, words: suspend () -> String?) {
        finishing = true
        scope.launch {
            try {
                val said = words()?.trim().orEmpty()
                if (said.isEmpty()) {
                    // The same problem twice in a row is no change of state, so it is read here too.
                    val problem = voice?.state?.value as? VoiceState.Problem
                    if (problem != null) trouble = problem.why
                    else if (composer.recorded) { composer.recorded = false; trouble = VoiceProblem.NOTHING_HEARD }
                    return@launch
                }
                composer.recorded = false
                val message = joined(composer.text, said)
                // The assistant takes one message at a time, and nothing said may be lost.
                if (!send || assistant.answering.value) composer.text = message else { assistant.send(message); composer.text = "" }
            } finally { finishing = false }
        }
    }
    LaunchedEffect(agreed, record) { if (agreed && record != null) { agreed = false; start() } }
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) start() else trouble = VoiceProblem.NO_PERMISSION
    }
    /** True for a tap on the microphone, until Android's own question was shown once for it. */
    var mayAsk by remember { mutableStateOf(false) }
    if (voice != null) {
        LaunchedEffect(heard) {
            val problem = heard as? VoiceState.Problem ?: return@LaunchedEffect
            composer.text = joined(composer.text, problem.text)
            // The words made it, so there is nothing to try again.
            if (problem.text.isNotBlank()) composer.recorded = false
            // A recording is kept until it was written down or the person gives it up.
            if (!composer.recorded || problem.why !in retried) voice.cancel()
            if (problem.why == VoiceProblem.NO_PERMISSION && mayAsk) {
                mayAsk = false
                askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
            } else {
                trouble = problem.why
            }
        }
        /** Stops listening when nobody can see it, and keeps the words. Folding the phone does not count. */
        val leave = { appLeft: Boolean ->
            val state = voice.state.value
            if (activity?.isChangingConfigurations != true && (state is VoiceState.Listening || state is VoiceState.Preparing) && !finishing) {
                if (state is VoiceState.Listening && composer.recorded && state.text.isBlank()) {
                    // When the app is left, a recording ends by itself and its words come back with the state.
                    if (!appLeft) deliver(send = false) { voice.finish() }
                } else {
                    if (state is VoiceState.Listening) composer.text = joined(composer.text, state.text)
                    voice.cancel()
                }
            }
        }
        LifecycleEventEffect(Lifecycle.Event.ON_STOP) { leave(true) }
        DisposableEffect(voice) { onDispose { leave(false) } }
    }

    if (heard is VoiceState.Listening || heard is VoiceState.Preparing || heard is VoiceState.Writing || finishing) {
        VoicePanel(heard, finishing, composer.recorded, onCancel = { voice?.cancel() }) { deliver { voice?.finish() } }
        return
    }
    Column {
        if (asking) Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp)) {
            Text("Catch everything you say?", Modifier.semantics { heading(); liveRegion = LiveRegionMode.Polite }, style = Type.strong)
            Text("$RECORDING It is never stored on this phone.", Modifier.padding(top = 4.dp))
            FlowRow(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                Pill("Yes, record it", palette.strong, palette.onStrong, { onRecord(true); asking = false; agreed = true })
                Pill("Use the phone's own recognition", palette.panel, palette.ink, { onRecord(false); asking = false; agreed = true })
            }
        }
        trouble?.let { why ->
            Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp)) {
                Text(voiceText(why) + if (composer.recorded && why in retried) " What you said is still here." else "", Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                Row(Modifier.padding(top = 8.dp), Arrangement.spacedBy(8.dp)) {
                    when (why) {
                        VoiceProblem.ONLINE_ONLY -> {
                            Pill("Yes, use it", palette.strong, palette.onStrong, { composer.online = true; start() })
                            Pill("No, I'll type", palette.panel, palette.ink, { trouble = null })
                        }
                        VoiceProblem.NO_PERMISSION -> {
                            // After a second no, Android does not show its question again.
                            val canAsk = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)
                            if (canAsk) Pill("Allow microphone", palette.strong, palette.onStrong, { trouble = null; askForMicrophone.launch(Manifest.permission.RECORD_AUDIO) })
                            else Pill("Open settings", palette.strong, palette.onStrong, { context.openAppSettings() })
                            Pill("I'll type", palette.panel, palette.ink, { trouble = null })
                        }
                        else -> if (composer.recorded && why in retried) {
                            Pill("Try again", palette.strong, palette.onStrong, { trouble = null; deliver { voice?.again() } })
                            Pill("Delete the recording", palette.panel, palette.ink, { trouble = null; composer.recorded = false; voice?.cancel() })
                        } else Pill("OK", palette.panel, palette.ink, { trouble = null })
                    }
                }
            }
        }
        HardLine()
        Row(Modifier.fillMaxWidth().heightIn(min = DockHeight), verticalAlignment = Alignment.Bottom) {
            FlatField(
                composer.text, { composer.text = it }, Modifier.weight(1f), placeholder = { Text(if (voice == null) "Slept around 1, up at 9, tired" else "Talk or type") }, textStyle = Type.lead, maxLines = 5,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences), contentPadding = PaddingValues(start = Gutter, end = 12.dp, top = 20.dp, bottom = 20.dp),
            )
            if (voice != null && composer.text.isBlank()) {
                GlyphButton(Glyph.MIC, "Talk to the assistant", { mayAsk = true; if (enabled && record == null) { trouble = null; asking = true } else start() }, Field.ink, background = Field.heart, size = DockHeight)
            } else {
                val ready = composer.text.isNotBlank() && !answering
                GlyphButton(Glyph.SEND, "Send", { assistant.send(composer.text.trim()); composer.text = "" }, if (ready) palette.onStrong else palette.muted, Modifier, if (ready) palette.strong else palette.panel, DockHeight, ready)
            }
            MoreButton(onMore)
        }
    }
}

/** A text field without a box of its own, since the lines around it are the box. */
@Composable
private fun FlatField(text: String, onText: (String) -> Unit, modifier: Modifier, placeholder: @Composable () -> Unit, textStyle: TextStyle, maxLines: Int, keyboardOptions: KeyboardOptions, contentPadding: PaddingValues) {
    val palette = LocalPalette.current
    BasicTextField(text, onText, modifier, textStyle = textStyle.copy(color = palette.ink), maxLines = maxLines, keyboardOptions = keyboardOptions, cursorBrush = SolidColor(Field.heart)) { field ->
        Box(Modifier.padding(contentPadding)) {
            if (text.isEmpty()) CompositionLocalProvider(LocalContentColor provides palette.muted) { placeholder() }
            field()
        }
    }
}

private fun Context.openAppSettings() {
    try {
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "This phone did not open that screen. Look for this app in Settings.", Toast.LENGTH_LONG).show()
    }
}

/** Pauses do not end it. The person sees their words, sees that the phone hears them, and stops it themselves. */
@Composable
private fun VoicePanel(state: VoiceState, finishing: Boolean, /** The words come only at the end. */ recorded: Boolean, onCancel: () -> Unit, onFinish: () -> Unit) {
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // The last words stay on screen while they are being finished.
    var words by remember { mutableStateOf("") }
    val levels = remember { mutableStateListOf<Float>() }
    var seconds by remember { mutableIntStateOf(0) }
    val running = state is VoiceState.Listening && recorded && !finishing
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val from = SystemClock.elapsedRealtime()
        while (true) { seconds = ((SystemClock.elapsedRealtime() - from) / 1000).toInt(); delay(250) }
    }
    LaunchedEffect(state) {
        if (state !is VoiceState.Listening) return@LaunchedEffect
        words = state.text
        levels += state.level.coerceIn(0f, 1f)
        if (levels.size > BARS) levels.removeRange(0, levels.size - BARS)
    }
    Surface(Modifier.fillMaxWidth(), shape = RectangleShape, color = Field.talk, contentColor = Field.talkInk) {
        Column(Modifier.padding(horizontal = Gutter, vertical = 16.dp)) {
            val scroll = rememberScrollState()
            LaunchedEffect(scroll.maxValue) { scroll.scrollTo(scroll.maxValue) }
            val line = when {
                state is VoiceState.Writing || finishing && recorded -> "Writing it down"
                finishing && words.isEmpty() -> "One moment"
                state is VoiceState.Preparing -> state.percent?.let { "Getting speech ready for the first time, $it%. Wait before you talk." } ?: "Getting ready. Wait before you talk."
                recorded && words.isEmpty() -> "Listening, ${seconds / 60}:${"%02d".format(Locale.ROOT, seconds % 60)}. Take your time, pauses are fine."
                words.isEmpty() -> "Listening. Take your time, pauses are fine."
                else -> words
            }
            Text(line, Modifier.heightIn(min = 52.dp, max = 180.dp).verticalScroll(scroll), style = Type.lead)
            if (state !is VoiceState.Preparing && state !is VoiceState.Writing) Loudness(levels, Modifier.padding(top = 12.dp))
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                if (!finishing) Pill("Cancel", Color.Transparent, Field.talkInk, onCancel)
                if (state !is VoiceState.Preparing && state !is VoiceState.Writing) WideButton(if (finishing) "Sending" else "Stop and send", onFinish, Field.talkInk, Field.talk, Modifier.weight(1f), enabled = !finishing)
            }
        }
    }
}

private const val BARS = 32

@Composable
private fun Loudness(levels: List<Float>, modifier: Modifier) = Canvas(modifier.fillMaxWidth().height(36.dp).semantics { contentDescription = "How loud it is" }) {
    val step = size.width / BARS
    val width = step * 0.5f
    repeat(BARS) { i ->
        // The newest is on the right.
        val level = levels.getOrNull(i - (BARS - levels.size)) ?: 0f
        val half = maxOf(width, level * size.height) / 2
        val x = step * (i + 0.5f)
        drawLine(Field.talkInk, Offset(x, size.height / 2 - half + width / 2), Offset(x, size.height / 2 + half - width / 2), width, StrokeCap.Round)
    }
}

/** A long message can take 20 seconds. */
@Composable
private fun Working() {
    var long by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(6_000); long = true }
    Text(if (long) "Still working on it. Long messages can take half a minute." else "Working on it", Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = LocalPalette.current.muted)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Welcome(enabled: Boolean, onAsk: (String) -> Unit, onSetup: () -> Unit) {
    val palette = LocalPalette.current
    Column {
        Text("Tell me everything.", Modifier.semantics { heading() }, style = Type.section)
        Text("\"Slept around 1, up at 9, tired. Had eggs and a coffee, then a run.\" Food, water, sleep, workouts and how you feel go where they belong, and you can undo it.", Modifier.padding(top = 8.dp))
        Text("Or ask.", Modifier.padding(top = 24.dp).semantics { heading() }, style = Type.section)
        FlowRow(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            questions.forEach { Pill(it, palette.panel, palette.ink, { onAsk(it) }) }
        }
        if (!enabled) {
            Card(palette.panel, palette.ink, Modifier.padding(top = 24.dp)) {
                Text("AI is off, all on this phone. Common phrases already work. With an OpenRouter key it also understands rougher writing and answers more freely.")
                Pill("Turn on AI", palette.strong, palette.onStrong, onSetup, Modifier.padding(top = 12.dp))
            }
        }
        Text("It can be wrong, and it is not medical advice.", Modifier.padding(top = 16.dp), style = Type.small, color = palette.muted)
    }
}

/** Only the [last] reply can still be answered. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReplyBlock(reply: AssistantReply, state: DraftState, last: Boolean, busy: Boolean, failed: String?, nowMs: Long, zone: ZoneId, unit: WeightUnit, enabled: Boolean, onChoose: (String) -> Unit, onLeaveOut: (Draft) -> Unit, onSave: () -> Unit, onUndo: () -> Unit, onSetup: () -> Unit) {
    val palette = LocalPalette.current
    // Most replies store their entries a moment after they arrive, and the way to do it by hand must not flash up.
    var settled by remember(state) { mutableStateOf(!last || state == DraftState.SAVED) }
    LaunchedEffect(state) { delay(600); settled = true }
    Column(Modifier.fillMaxWidth()) {
        Text(reply.text, if (last) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier, style = Type.lead)
        if (reply.evidence.isNotEmpty()) {
            var open by rememberSaveable { mutableStateOf(false) }
            Surface({ open = !open }, Modifier.padding(top = 4.dp), color = Color.Transparent, contentColor = palette.muted) {
                Text(if (open) "Hide what this is based on" else "See what this is based on", Modifier.padding(vertical = 10.dp), style = Type.small.copy(textDecoration = TextDecoration.Underline))
            }
            if (open) reply.evidence.forEach { Text(it, Modifier.padding(bottom = 2.dp), style = Type.small, color = palette.muted) }
        }
        reply.problem?.let { Text(problemText(it), Modifier.padding(top = 8.dp), style = Type.small, color = palette.muted) }
        if (last && reply.problem == AssistantProblem.KEY_REFUSED) Pill("Change the key", palette.panel, palette.ink, onSetup, Modifier.padding(top = 8.dp))
        if (last && reply.choices.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
                reply.choices.forEach { Pill(it, Field.talk, Field.talkInk, { onChoose(it) }) }
            }
        }
        if (state == DraftState.ASKING && settled && reply.drafts.isNotEmpty()) Text("Understood so far", Modifier.padding(top = 16.dp), style = Type.strong)
        if (state == DraftState.ASKING || state == DraftState.OFFERED || state == DraftState.SAVED) {
            reply.drafts.forEach { DraftCard(draftText(it, nowMs, zone, unit), if (state == DraftState.SAVED) "Remove" else "Leave out", if (state != DraftState.ASKING && !busy) ({ onLeaveOut(it) }) else null) }
        }
        when (state) {
            DraftState.OFFERED -> if (settled && reply.drafts.isNotEmpty()) WideButton(if (reply.drafts.size == 1) "Save" else "Save all ${reply.drafts.size}", onSave, palette.strong, palette.onStrong, Modifier.padding(top = 12.dp), enabled = !busy)
            DraftState.SAVED -> Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Saved", style = Type.strong)
                    if (last && enabled) Text("Something wrong? Just say so.", style = Type.small, color = palette.muted)
                }
                Pill(if (reply.drafts.size > 1) "Undo all" else "Undo", palette.panel, palette.ink, onUndo)
            }
            DraftState.TAKEN_BACK -> Text("Taken back. Nothing from this is saved.", Modifier.padding(top = 8.dp), color = palette.muted)
            DraftState.LEFT_OUT -> Text("Left out. Nothing is saved.", Modifier.padding(top = 8.dp), color = palette.muted)
            DraftState.ASKING, DraftState.CLOSED -> Unit
        }
        failed?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.strong) }
    }
}

@Composable
private fun Evidence(lines: List<String>, modifier: Modifier = Modifier) {
    val muted = LocalPalette.current.muted
    Column(modifier) {
        Text("Based on", style = Type.small.copy(fontWeight = Type.strong.fontWeight), color = muted)
        lines.forEach { Text(it, Modifier.padding(top = 2.dp), style = Type.small, color = muted) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DraftCard(draft: DraftText, /** What the cross does. */ action: String, onLeaveOut: (() -> Unit)?) {
    val palette = LocalPalette.current
    Surface(Modifier.fillMaxWidth().padding(top = 6.dp), shape = RectangleShape, border = edge(), color = palette.panel, contentColor = palette.ink) {
        Row(Modifier.padding(start = 14.dp, end = 2.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp).semantics(mergeDescendants = true) {}) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    if (draft.title.isNotEmpty()) Text(draft.title, color = palette.muted)
                    Text(draft.value, style = Type.strong)
                }
                if (draft.detail != null) Text(draft.detail, style = Type.small, color = palette.muted)
            }
            if (onLeaveOut != null) GlyphButton(Glyph.CLOSE, "$action ${listOf(draft.title, draft.value).filter { it.isNotEmpty() }.joinToString()}", onLeaveOut, palette.muted)
        }
    }
}

/** How :ai starts the ids of insights that join what the person said with what the band measured. */
private val aboutWhatWasSaid = listOf("said.", "after.", "early.")

@Composable
internal fun InsightCard(insight: Insight, modifier: Modifier = Modifier, onAssistant: (() -> Unit)? = null) {
    val palette = LocalPalette.current
    Card(palette.panel, palette.ink, modifier) {
        Text(confidenceText(insight.confidence), style = Type.small, color = palette.muted)
        Text(insight.title, Modifier.padding(top = 2.dp).semantics { heading() }, style = Type.card)
        Text(insight.body, Modifier.padding(top = 6.dp))
        insight.suggestion?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.strong) }
        Evidence(insight.evidence, Modifier.padding(top = 10.dp))
        if (onAssistant != null && aboutWhatWasSaid.any(insight.id::startsWith)) Pill("Ask the assistant", Field.talk, Field.talkInk, onAssistant, Modifier.padding(top = 12.dp))
    }
}

private const val KEYS_PAGE = "https://openrouter.ai/settings/keys"

/** For a person who turned the AI on before what it sends changed. */
@Composable
private fun SendsCard(text: String, onRead: () -> Unit, onSetup: () -> Unit) {
    val palette = LocalPalette.current
    Card(palette.panel, palette.ink, Modifier.padding(start = Gutter, end = Gutter, top = 16.dp)) {
        // The buttons stay in sight with large text.
        Text(text, Modifier.heightIn(max = 310.dp).verticalScroll(remember(text) { ScrollState(0) }))
        FlowRow(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            Pill("Got it", palette.strong, palette.onStrong, onRead)
            Pill("AI setup", Color.Transparent, palette.ink, onSetup, border = palette.ink)
        }
    }
}

@Composable
internal fun AiSetupScreen(assistant: Assistant, enabled: Boolean, zone: ZoneId, record: Boolean, /** null without voice. */ onRecord: ((Boolean) -> Unit)?, /** This page said what is sent before the person turned it on. */ onTurnedOn: () -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    val links = LocalUriHandler.current
    val scope = rememberCoroutineScope()
    // Not saveable: Android would write the key to its saved state.
    var key by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf(false) }
    var cleared by remember { mutableStateOf(false) }
    val remembered by remember(assistant) { assistant.remembered() }.collectAsStateWithLifecycle(emptyList())
    var forgetting by remember { mutableStateOf<Remembered?>(null) }
    forgetting?.let { one ->
        Confirm("Forget this?", "\"${one.text}\" is deleted for good. The message where you said it stays in the chat.", "Forget it", "Keep it", palette, { forgetting = null }) {
            forgetting = null
            scope.launch { assistant.forget(one.id) }
        }
    }
    if (asking) {
        Confirm("Clear the whole chat?", "All messages are deleted from this phone. That cannot be undone. Everything you saved stays, such as journal entries, nights, workouts and goals. So does what it remembers about you, which you can delete one by one on this page.", "Clear chat", "Keep it", palette, { asking = false }) {
            asking = false
            scope.launch { assistant.clearChat(); cleared = true }
        }
    }
    Surface(Modifier.fillMaxSize(), color = palette.surface, contentColor = palette.ink) {
        Column(Modifier.imePadding().verticalScroll(rememberScrollState())) {
            ColourField(Field.talk, Field.talkInk) {
                Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    GlyphButton(Glyph.BACK, "Back", onBack, Field.talkInk)
                    Text("AI assistant", style = Type.strong)
                }
                Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp, bottom = 24.dp)) {
                    Text(if (enabled) "AI is on." else "AI is off.", Modifier.semantics { heading() }, style = Type.headline)
                    Text(
                        if (enabled) "The assistant understands rough writing and answers in its own words. To change the key, turn it off first." else "The assistant still understands common phrases, and nothing leaves this phone.",
                        Modifier.padding(top = 10.dp), style = Type.lead,
                    )
                }
            }
            Column(Modifier.navigationBarsPadding().padding(start = Gutter, end = Gutter, top = 24.dp, bottom = 32.dp)) {
                SectionTitle("What leaves this phone")
                Text(
                    "When the assistant is on, what you write or say to it goes to OpenRouter and the AI provider it picks. Up to 12 of the latest messages of this chat go with it, and the results and journal entries that fit, such as your average heart rate around a time you mention. What it remembers about you goes with every message. With every message also go last night's sleep, recovery, heart rate figures, strain, stress and workouts of today, and what you logged today, including food and water. So do the names of the habits you keep an eye on, and whether you are taking a break. Your goals, habit answers and weight go only when they fit. When you ask it to set something up, your goals, habits, rest days, alarm, reminders, routines and training plan go along too, and whether a trip is planned. If you tell it a blood pressure or glucose reading, those words are sent as well. Readings stored in the app are not. Only providers that don't keep your messages are used. Your heart rate recordings, routes, medicine and cycle log never go. Speech is turned into text on this phone, and the sound is not kept. If your phone can only do that online, the app asks first. Only if you agree to have voice messages recorded does the sound itself go out, to OpenRouter and a transcription provider that promises not to keep it.",
                    Modifier.padding(top = 8.dp),
                )
                Text("OpenRouter may charge your account for messages.", Modifier.padding(top = 8.dp), color = palette.muted)
                if (enabled) {
                    WideButton("Turn off", { assistant.disable(); message = "AI is off, and the key was removed from this phone." }, palette.panel, palette.ink, Modifier.padding(top = 24.dp))
                } else {
                    SectionTitle("Your OpenRouter key", Modifier.padding(top = 28.dp))
                    Text("Make a key on OpenRouter, copy it and paste it here. It is stored on this phone and used only with OpenRouter.", Modifier.padding(top = 8.dp))
                    Pill("Open openrouter.ai", palette.panel, palette.ink, {
                        try { links.openUri(KEYS_PAGE) } catch (_: IllegalArgumentException) { message = "No browser was found. Go to openrouter.ai/settings/keys." }
                    }, Modifier.padding(top = 10.dp))
                    OutlinedTextField(
                        key, { key = it; message = null }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("Key") }, textStyle = Type.body, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    )
                    val ready = key.isNotBlank() && !checking
                    WideButton(
                        if (checking) "Checking the key" else "Turn on",
                        {
                            checking = true
                            scope.launch {
                                try {
                                    val check = assistant.enable(key.trim())
                                    message = keyText(check)
                                    if (check == KeyCheck.ACCEPTED) { key = ""; onTurnedOn() }
                                } finally { checking = false }
                            }
                        },
                        if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 12.dp), enabled = ready,
                    )
                }
                if (enabled && onRecord != null) {
                    SectionTitle("Your voice", Modifier.padding(top = 32.dp))
                    ToggleRow("Record voice messages", "Catches everything you say. $RECORDING It is never stored on this phone. Off, this phone turns speech into text and can miss parts.", record, onRecord)
                }
                message?.let { Text(it, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, style = Type.strong) }
                if (enabled || remembered.isNotEmpty()) {
                    SectionTitle("What it remembers about you", Modifier.padding(top = 32.dp))
                    if (remembered.isEmpty()) {
                        Text("Nothing yet. When you mention something lasting, like your routine or a goal, it is kept here.", Modifier.padding(top = 8.dp))
                    }
                    remembered.asReversed().forEachIndexed { i, one ->
                        if (i > 0) HorizontalDivider(color = palette.rule)
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                                Text("\"${one.text}\"")
                                Text("You said this on ${Instant.ofEpochMilli(one.timeMs).atZone(zone).toLocalDate().show("d MMM yyyy")}", style = Type.small, color = palette.muted)
                            }
                            GlyphButton(Glyph.CLOSE, "Forget: ${one.text}", { forgetting = one }, palette.muted)
                        }
                    }
                }
                SectionTitle("Your chat", Modifier.padding(top = 32.dp))
                Text(if (cleared) "The chat is cleared." else "The whole chat is kept on this phone, and in any copy you save. Clearing it keeps the entries you saved from it, and what the assistant remembers about you. You can delete that one by one in the list above.", Modifier.padding(top = 8.dp))
                if (!cleared) Pill("Clear chat", palette.panel, palette.ink, { asking = true }, Modifier.padding(top = 10.dp))
            }
        }
    }
}
