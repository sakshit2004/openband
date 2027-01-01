package com.openband.app.ui

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Goes up with every release that has something to show, together with the list in OpenBandApp. */
internal const val NEWS = 10

/** What the assistant started to send with each change, oldest first. The setup page says all of it. */
internal val SENDS = listOf(
    "What the assistant sends has changed. To compare your day with your band, it now also sends the results that fit what you tell it, such as your average heart rate around a time you mention. Your heart rate recordings still never leave this phone.",
    "The assistant now remembers lasting things you tell it about yourself, such as your routine or a goal. The list is kept on this phone and goes to OpenRouter with every message. You can see and delete it in the AI setup.",
    "The assistant now saves what you tell it by itself, and sends more to compare it with your band. With every message also go last night's sleep, recovery, heart rate figures, strain, stress, steps and workouts of today, and what you logged today, including food and water. So do the names of the habits you keep an eye on, and whether you are taking a break. Your goals, habit answers and weight go only when they fit. Heart rate recordings, routes, medicine and your cycle log never go.",
    "You can now set things up by telling the assistant. When you ask it to set something up, your goals, habits, rest days, alarm, reminders, routines and training plan go along too, and whether a trip is planned. If you tell it a blood pressure or glucose reading, those words are sent as well. Readings stored in the app are not.",
    "An earlier note left something out: if your phone counts your steps, today's number also goes to OpenRouter with every message.",
)

/** All of [SENDS] in one, for a person who missed more than one. Change it together with them. */
internal const val SENDS_ALL = "The assistant now sends more to OpenRouter.\nAlways: last night's sleep, recovery and heart rate figures, today's strain, stress, steps, workouts and log with food and water, habit names, breaks, and what it remembers about you.\nWhen it fits: other results and journal entries, goals, habit answers, weight.\nTo set something up: also rest days, alarm, reminders, routines, training plan, and whether a trip is planned.\nNever, unless you tell it yourself: routes, medicine, cycle log, stored blood pressure or glucose. Heart rate recordings never go."

/** The next thing to read, null when the person has read it all. */
internal fun unreadSends(read: Int): String? = if (SENDS.size - read > 1) SENDS_ALL else SENDS.getOrNull(read)

/** Who writes down recorded voice messages. Changing it shows [VOICE_NOTE] again to everybody who records. */
internal const val VOICE_WRITERS = "Google or Microsoft"

/** For a person who agreed to recording when somebody else wrote the messages down. */
internal const val VOICE_NOTE = "Voice messages are now written down by a different AI model, from $VOICE_WRITERS, through OpenRouter. It promises not to keep them."

/** @param since the [NEWS] it came with, so that a person sees only what they have not closed yet */
internal data class NewsItem(val since: Int, val title: String, val text: String, val onOpen: () -> Unit)

/** What the person closed or chose. It is about this phone's screens, not health data, so it stays out of the store and backups. */
internal class ScreenMemory(context: Context) {
    private val saved = context.getSharedPreferences("screens", Context.MODE_PRIVATE)
    /** The newest [NEWS] that was closed. */
    val seen: Int get() = saved.getInt("news", 0)
    fun close() = saved.edit().putInt("news", NEWS).apply()
    /** How many of [SENDS] the person has read. */
    var sendsRead: Int
        get() = saved.getInt("sends", 0)
        set(value) = saved.edit().putInt("sends", value).apply()
    /** Titles, so that a new tile shows up by itself. */
    var hiddenTiles: Set<String>
        get() = saved.getStringSet("hidden tiles", null)?.toSet().orEmpty()
        set(value) = saved.edit().putStringSet("hidden tiles", value).apply()
    /** When this phone first had marks. Older taps can come from stopping the alarm, which the band's part leaves out since. */
    fun marksFrom(now: Long): Long {
        if (!saved.contains("marks from")) saved.edit().putLong("marks from", now).apply()
        return saved.getLong("marks from", now)
    }
    /** Whether a voice message is recorded and sent to be written down. null until the person was asked. */
    var record: Boolean?
        get() = if (saved.contains("record voice")) saved.getBoolean("record voice", false) else null
        set(value) = saved.edit().run { if (value == null) remove("record voice") else putBoolean("record voice", value) }.apply()
    /** The [VOICE_WRITERS] the person knows about. */
    var voiceWriters: String?
        get() = saved.getString("voice writers", null)
        set(value) = saved.edit().putString("voice writers", value).apply()
    var unit: WeightUnit
        get() = if (saved.getString("weight", null) == WeightUnit.LB.word) WeightUnit.LB else WeightUnit.KG
        set(value) = saved.edit().putString("weight", value.word).apply()
}

/** One line until the person opens it, so that the scores stay in sight. */
@Composable
internal fun NewsCard(items: List<NewsItem>, onClose: () -> Unit, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (!open) {
        Surface({ open = true }, modifier.fillMaxWidth(), shape = RectangleShape, color = Field.effort, contentColor = Field.ink) {
            Row(Modifier.padding(start = 18.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(if (items.size == 1) "1 new thing" else "${items.size} new things", Modifier.weight(1f), style = Type.strong)
                Text("Show", style = Type.strong)
                GlyphButton(Glyph.CLOSE, "Close what's new", onClose, Field.ink)
            }
        }
        return
    }
    Card(Field.effort, Field.ink, modifier) {
        Text("What's new", Modifier.semantics { heading() }, style = Type.card)
        items.forEachIndexed { i, item ->
            if (i > 0) HorizontalDivider(color = Field.effortDeep)
            Surface(item.onOpen, Modifier.fillMaxWidth().heightIn(min = 56.dp), color = Color.Transparent, contentColor = Field.ink) {
                Row(Modifier.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.title, style = Type.strong)
                        Text(item.text, style = Type.small)
                    }
                    Text("Open", style = Type.strong)
                }
            }
        }
        Pill("Got it", Field.ink, Color.White, onClose, Modifier.padding(top = 8.dp))
    }
}
