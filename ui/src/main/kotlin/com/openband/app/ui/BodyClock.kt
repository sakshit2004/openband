package com.openband.app.ui

import android.icu.util.TimeZone
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.BodyClock
import com.openband.app.model.JetLagDay
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.ScreenTime
import com.openband.app.model.Trip
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun LocalTime.minutes(): Int = hour * 60 + minute

private const val DAY = 24 * 60

/** Between the panel and [Field.asleep], and visible on both. */
private val dim = Color(0xFF7E84D6)

/** Where a time sits on a strip that runs from noon to noon, 0 to 1. */
internal fun onStrip(time: LocalTime): Float = ((time.minutes() - 12 * 60 + DAY) % DAY) / DAY.toFloat()

/** Parts of the strip between two times. Two when it wraps around noon. */
internal fun stripParts(from: LocalTime, to: LocalTime): List<Pair<Float, Float>> {
    val a = onStrip(from)
    val b = onStrip(to)
    return if (a <= b) listOf(a to b) else listOf(a to 1f, 0f to b)
}

/**
 * True from the arrival until the day back, or until the plan is over. The usual times are read in the phone's time
 * zone, so nights at home look like other hours then.
 */
internal fun isAway(trip: Trip?, plan: List<JetLagDay>, today: LocalDate): Boolean =
    trip != null && today >= trip.arrival && hoursAhead(trip.from, trip.to, trip.arrival) != 0.0 && (trip.back?.let { today < it } ?: plan.any { it.date >= today })

internal fun clockTile(clock: BodyClock?, nights: Int, /** null when at home. */ away: Trip?, onOpen: () -> Unit): Tile =
    if (away != null) Tile("Body clock", "Trip to ${placeName(away.to)}", "See your plan", onOpen)
    else Tile("Body clock", clock?.let { "Coffee until ${it.caffeineUntil.show()}" } ?: NONE, if (clock != null) "Light, coffee and trips" else if (nights == 1) "1 night so far, needs a few more" else "$nights nights so far, needs a few more", onOpen)

/** The coffees of today that came later than advised. */
internal fun lateCoffee(clock: BodyClock, journal: List<JournalEntry>, zone: ZoneId): String? {
    val late = journal.filter { it.kind == JournalKind.CAFFEINE && Instant.ofEpochMilli(it.timeMs).atZone(zone).toLocalTime().let { t -> t > clock.caffeineUntil && t.hour >= 6 } }.maxByOrNull { it.timeMs } ?: return null
    return "You logged one at ${clock(late.timeMs, zone)} today, which is later than that."
}

/** A usual day from noon to noon, so that the night is in one piece. */
@Composable
private fun DayStrip(clock: BodyClock, modifier: Modifier = Modifier) = Column(modifier) {
    Canvas(Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = "Asleep ${clock.usualAsleep.show()} to ${clock.usualWake.show()}, daylight ${clock.lightFrom.show()} to ${clock.lightTo.show()}, dim light from ${clock.dimFrom.show()}" }) {
        val r = CornerRadius(6.dp.toPx())
        drawRoundRect(Field.nightPanel, cornerRadius = r)
        fun part(from: LocalTime, to: LocalTime, colour: Color) = stripParts(from, to).forEach { (a, b) -> drawRoundRect(colour, Offset(a * size.width, 0f), Size((b - a) * size.width, size.height), r) }
        part(clock.dimFrom, clock.usualAsleep, dim)
        part(clock.usualAsleep, clock.usualWake, Field.asleep)
        part(clock.lightFrom, clock.lightTo, Field.effort)
        val coffee = onStrip(clock.caffeineUntil) * size.width
        drawLine(Field.nightInk, Offset(coffee, 0f), Offset(coffee, size.height), 3.dp.toPx())
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) { listOf("12:00", "18:00", "00:00", "06:00", "12:00").forEach { Text(it, style = Type.small) } }
}

@Composable
private fun Line(colour: Color, title: String, value: String, note: String? = null) {
    HorizontalDivider(color = Field.nightRule)
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.padding(top = 5.dp).size(14.dp)) { drawRoundRect(colour, cornerRadius = CornerRadius(4.dp.toPx())) }
        Column(Modifier.weight(1f)) {
            Text(title, style = Type.strong)
            if (note != null) Text(note, style = Type.small)
        }
        Text(value, style = Type.strong)
    }
}

/** @param trip null without one. @param plan its days, empty when there is nothing to adjust */
@Composable
internal fun BodyClockScreen(clock: BodyClock?, nights: Int, journal: List<JournalEntry>, zone: ZoneId, today: LocalDate, trip: Trip?, plan: List<JetLagDay>, away: Boolean, /** null without a place to keep it. */ onTrip: (() -> Unit)?, onRemoveTrip: () -> Unit, onBack: () -> Unit) {
    Screen(Field.night) {
        ColourField(Field.night, Field.nightInk) {
            PageBar("Body clock", Field.nightInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp)) {
                if (away && trip != null) {
                    Text("Trip to ${placeName(trip.to)}", Modifier.semantics { heading() }, style = Type.headline)
                    Text("Your usual times are from home, so they are hidden ${if (trip.back != null) "until you are back" else "until this plan is over"}.", Modifier.padding(top = 10.dp), style = Type.lead)
                } else if (clock == null) {
                    Text("Your body clock shows once there are enough nights.", Modifier.semantics { heading() }, style = Type.headline)
                    Text("It is read from when you usually sleep. ${if (nights == 0) "No night is recorded yet." else if (nights == 1) "1 night is recorded so far." else "$nights nights are recorded so far."}", Modifier.padding(top = 10.dp), style = Type.lead)
                } else {
                    Text("Coffee until ${clock.caffeineUntil.show()}", Modifier.semantics { heading() }, style = Type.headline)
                    Text("That is for one cup. Later ones are more likely to disturb your usual night, but people differ a lot." + lateCoffee(clock, journal, zone)?.let { " $it" }.orEmpty(), Modifier.padding(top = 8.dp), style = Type.lead)
                    DayStrip(clock, Modifier.padding(top = 20.dp))
                    Column(Modifier.padding(top = 16.dp)) {
                        Line(Field.asleep, "Usually asleep", "${clock.usualAsleep.show()} to ${clock.usualWake.show()}")
                        Line(Field.effort, "Get daylight", "${clock.lightFrom.show()} to ${clock.lightTo.show()}", "Helps most to keep your rhythm")
                        Line(dim, "Dim the lights", "From ${clock.dimFrom.show()}")
                    }
                    Text("General advice for your usual nights, from the times of ${clock.nights} of them. Your real body clock is not measured.", Modifier.padding(top = 8.dp), style = Type.small)
                }
                if (trip == null && onTrip == null) return@Column
                if (!away) Text("Travelling?", Modifier.padding(top = 28.dp).semantics { heading() }, style = Type.section)
                if (trip == null) {
                    Text(if (clock == null) "With enough nights, the app can plan light and sleep for another time zone." else "Get a day by day plan of light and sleep for another time zone.", Modifier.padding(top = 8.dp))
                    if (clock != null && onTrip != null) Pill("Plan a trip", Field.nightInk, Field.night, onTrip, Modifier.padding(top = 12.dp))
                } else {
                    Text("${placeName(trip.to)}, from ${trip.arrival.show("EEE d MMM")}${trip.back?.let { " until ${it.show("EEE d MMM")}" }.orEmpty()}. ${aheadText(trip)}", Modifier.padding(top = 8.dp), style = Type.lead)
                    val left = plan.filter { it.date >= today }
                    when {
                        clock == null && plan.isEmpty() -> Text("The plan needs a few more recorded nights.", Modifier.padding(top = 8.dp))
                        plan.isEmpty() -> Text(if (trip.back != null && abs(hoursAhead(trip.from, trip.to, trip.arrival)) >= 3) "This trip is so short that keeping your home times is usually better." else "The clocks differ too little to need a plan.", Modifier.padding(top = 8.dp))
                        left.isEmpty() -> Text("The plan is over. Your rhythm should have arrived by now.", Modifier.padding(top = 8.dp))
                    }
                    left.forEach { d ->
                        Card(Field.nightPanel, Field.nightInk, Modifier.padding(top = 12.dp)) {
                            Text(if (d.date == today) "Today" else d.date.show("EEE d MMM"), Modifier.semantics { heading() }, style = Type.card)
                            Text(if (d.date < trip.arrival) "Times at home" else "Times in ${placeName(trip.to)}", style = Type.small)
                            listOf("Sleep" to (d.asleep to d.wake), "Get light" to (d.lightFrom to d.lightTo), "Avoid light" to (d.avoidFrom to d.avoidTo)).forEach { (name, span) ->
                                Row(Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) {}, Arrangement.SpaceBetween) {
                                    Text(name)
                                    Text("${span.first.show()} to ${span.second.show()}", style = Type.strong)
                                }
                            }
                        }
                    }
                    if (left.isNotEmpty()) Text("A general plan that doesn't know your flight times, and not medical advice.${if (trip.back == null) " For a stay of a few days, keeping your home times is often better." else ""}", Modifier.padding(top = 12.dp), style = Type.small)
                    Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
                        if (onTrip != null) Pill("Change trip", Field.nightPanel, Field.nightInk, onTrip)
                        Pill("Remove trip", Field.nightPanel, Field.nightInk, onRemoveTrip)
                    }
                }
            }
        }
    }
}

/** Such as "Ho Chi Minh" for Asia/Ho_Chi_Minh. */
internal fun placeName(zone: ZoneId): String = zone.id.substringAfterLast('/').replace('_', ' ')

/** Hours between the two places on the day of arrival. Summer time can make it differ through the year. */
internal fun hoursAhead(from: ZoneId, to: ZoneId, on: LocalDate): Double =
    on.atTime(12, 0).atZone(from).toInstant().let { (to.rules.getOffset(it).totalSeconds - from.rules.getOffset(it).totalSeconds) / 3600.0 }

internal fun aheadText(trip: Trip): String = hoursAhead(trip.from, trip.to, trip.arrival).let { h ->
    val hours = if (h % 1.0 == 0.0) abs(h).roundToInt().toString() else abs(h).toString()
    if (h == 0.0) "The same time as at home." else "$hours ${if (hours == "1") "hour" else "hours"} ${if (h > 0) "ahead of" else "behind"} home."
}

internal data class ZoneChoice(val id: String, val city: String, val country: String)

/** Real places only, without the old names and the technical ones. */
internal fun zoneChoices(): List<ZoneChoice> = ZoneId.getAvailableZoneIds()
    .filter { it.substringBefore('/') in setOf("Africa", "America", "Antarctica", "Asia", "Atlantic", "Australia", "Europe", "Indian", "Pacific") }
    .mapNotNull { id ->
        // Old names such as Asia/Calcutta lead to the same place as the new ones.
        val region = runCatching { TimeZone.getRegion(id) }.getOrNull()?.takeIf { it.length == 2 } ?: return@mapNotNull null
        ZoneChoice(id, placeName(ZoneId.of(id)), Locale.Builder().setRegion(region).build().getDisplayCountry(Locale.ENGLISH))
    }
    .sortedBy { it.city }

/** Best matches first: cities that start with the words, then the rest. */
internal fun findZones(all: List<ZoneChoice>, text: String): List<ZoneChoice> {
    val words = text.trim()
    if (words.length < 2) return emptyList()
    val (first, rest) = all.filter { it.city.contains(words, true) || it.country.contains(words, true) }.partition { it.city.startsWith(words, true) }
    return (first + rest).take(12)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TripSheet(trip: Trip?, home: ZoneId, today: LocalDate, onClose: () -> Unit, onSave: (Trip) -> Unit) {
    val palette = LocalPalette.current
    val all = remember { zoneChoices() }
    var to by rememberSaveable { mutableStateOf(trip?.to?.id) }
    var text by rememberSaveable { mutableStateOf("") }
    var arrival by rememberSaveable { mutableStateOf(trip?.arrival?.toEpochDay()) }
    var back by rememberSaveable { mutableStateOf(trip?.back?.toEpochDay()) }
    /** 1 picks the arrival, 2 the day back. */
    var picking by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.imePadding().verticalScroll(rememberScrollState()).padding(start = Gutter, end = Gutter, bottom = 24.dp)) {
        SheetTitle("Where are you going?", onClose)
        val chosen = to
        if (chosen != null) {
            NotedButton(placeName(ZoneId.of(chosen)), "Tap to change") { to = null; text = "" }
        } else {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().padding(top = 12.dp), label = { Text("City or country") }, textStyle = Type.body, singleLine = true)
            val found = findZones(all, text)
            found.forEach { z -> NotedButton(z.city, z.country) { to = z.id } }
            if (found.isEmpty()) Text(if (text.trim().length < 2) "Only bigger cities are listed. Pick one in the same time zone." else "Nothing found. Try the country, or a bigger city in the same time zone.", Modifier.padding(top = 8.dp), color = palette.muted)
        }
        NotedButton(arrival?.let { LocalDate.ofEpochDay(it).show("EEE d MMM yyyy") } ?: "Pick the day", "Your first day there") { picking = 1 }
        NotedButton(back?.let { LocalDate.ofEpochDay(it).show("EEE d MMM yyyy") } ?: "Not said", "Your first day back home, if you know it") { picking = 2 }
        val ready = chosen != null && arrival != null
        WideButton(
            "Make the plan", { if (chosen != null) arrival?.let { onSave(Trip(LocalDate.ofEpochDay(it), trip?.from ?: home, ZoneId.of(chosen), back?.let(LocalDate::ofEpochDay))) } },
            if (ready) palette.strong else palette.panel, if (ready) palette.onStrong else palette.muted, Modifier.padding(top = 16.dp), enabled = ready,
        )
        Text("Kept on this phone. Home is ${placeName(trip?.from ?: home)}.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
    }
    if (picking != 0) key(picking) {
        val first = if (picking == 2) (arrival ?: today.toEpochDay()) + 1 else today.toEpochDay() - 7
        val dates = object : SelectableDates {
            // The plan can still help in the first days there.
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY_MS in first..today.toEpochDay() + 400
            override fun isSelectableYear(year: Int) = year in today.year - 1..today.year + 1
        }
        val state = rememberDatePickerState(((if (picking == 2) back ?: first else arrival) ?: today.toEpochDay()) * DAY_MS, selectableDates = dates)
        DatePickerDialog(
            { picking = 0 },
            { TextButton({ 
                state.selectedDateMillis?.let { ms ->
                    val day = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                    if (picking == 2) back = day else { arrival = day; back = back?.takeIf { it > day } }
                }
                picking = 0
            }) { Text("Use this day", color = palette.ink, style = Type.strong) } },
            dismissButton = { TextButton({ if (picking == 2) back = null; picking = 0 }) { Text(if (picking == 2) "Leave it out" else "Cancel", color = palette.ink, style = Type.strong) } },
            colors = DatePickerDefaults.colors(containerColor = palette.surface),
        ) { DatePicker(state, colors = DatePickerDefaults.colors(containerColor = palette.surface)) }
    }
}

private const val DAY_MS = 24 * 60 * MINUTE

/** @param nights the last two weeks, null where phone use is unknown, today last */
internal fun screenTile(nights: List<ScreenTime?>, onOpen: () -> Unit): Tile = nights.lastOrNull().let {
    Tile("Phone before bed", it?.let { s -> "${s.minutes} min" } ?: NONE, if (it != null) "In the last two hours" else "Not known for last night", onOpen)
}

internal fun screenAverage(nights: List<ScreenTime?>): String {
    val known = nights.filterNotNull()
    return if (known.size < 3) "An average appears after three nights." else "${known.map { it.minutes }.average().roundToInt()} min on average, over ${known.size} nights."
}

@Composable
internal fun ScreenTimeScreen(nights: List<ScreenTime?>, today: LocalDate, onBack: () -> Unit) {
    Screen(Field.night) {
        ColourField(Field.night, Field.nightInk) {
            PageBar("Phone before bed", Field.nightInk, onBack)
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 16.dp)) {
                val last = nights.lastOrNull()
                if (last == null) {
                    Text("Not known for last night.", Modifier.semantics { heading() }, style = Type.headline)
                    Text("It needs a recorded night and the app running in the two hours before it.", Modifier.padding(top = 10.dp), style = Type.lead)
                } else {
                    Text("${last.minutes} min", Modifier.semantics { heading() }, style = Type.hero)
                    Text("with your phone in the two hours before you fell asleep.", style = Type.lead)
                    if (last.minutes == 0) Text("You didn't use it in that time.", Modifier.padding(top = 8.dp))
                    else last.lastUseToSleepMin?.let { Text(if (it < 1) "You used it until you fell asleep." else "You put it down about ${duration(it * MINUTE)} before falling asleep.", Modifier.padding(top = 8.dp)) }
                }
                Text("Last two weeks", Modifier.padding(top = 28.dp).semantics { heading() }, style = Type.section)
                Text(screenAverage(nights), Modifier.padding(top = 4.dp))
                if (nights.any { it != null }) {
                    Bars(nights.map { it?.minutes }, 120.dp, "Phone use before each of the last 14 nights", Modifier.padding(top = 16.dp), Field.asleep, dim, at = { "Night to ${dayText(today.minusDays(nights.size - 1L - it))}" }, missing = "Not known") { "$it min" }
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp), Arrangement.SpaceBetween) {
                        Text(today.minusDays(nights.size - 1L).show("d MMM"), style = Type.small)
                        Text("Last night", style = Type.small)
                    }
                    Text("Dots are nights where it isn't known.", Modifier.padding(top = 6.dp), style = Type.small)
                }
                Text("The app notes when the phone is unlocked and when its screen goes off, never what you do on it. When you fell asleep is an estimate. A bad night after a lot of phone use doesn't show that the phone caused it.", Modifier.padding(top = 20.dp), style = Type.small)
            }
        }
    }
}
