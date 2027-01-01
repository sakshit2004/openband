package com.openband.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.openband.app.model.DayCalories
import com.openband.app.model.Measurement
import com.openband.app.model.UserProfile
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * The weight that was valid on [date], so that a new entry doesn't change earlier days. Days before the first entry
 * use that one, and only without any entry does the profile count.
 *
 * @param entries oldest first
 */
internal fun weightOn(date: LocalDate, entries: List<Measurement>, profile: UserProfile?, zone: ZoneId): Double? =
    (entries.lastOrNull { it.day(zone) <= date } ?: entries.firstOrNull())?.value ?: profile?.weightKg

/** What calories still need from the person, in words, such as "your birth year and weight". null when nothing is missing. */
internal fun caloriesNeed(profile: UserProfile?, weightKg: Double?): String? {
    if (profile == null) return null
    val missing = listOfNotNull("birth year".takeIf { profile.birthYear == null }, "sex".takeIf { profile.sex == null }, "weight".takeIf { weightKg == null })
    return when (missing.size) {
        0 -> null
        1 -> "your ${missing[0]}"
        else -> "your ${missing.dropLast(1).joinToString()} and ${missing.last()}"
    }
}

internal fun kcal(value: Double): String = count(value.roundToInt())

/** Too little was recorded to call it the calories of the day. @param wholeMs the day so far */
internal fun isLowEnd(calories: DayCalories, wholeMs: Long): Boolean = calories.measuredMs * 2 < wholeMs

internal fun caloriesTile(today: DayCalories?, wholeMs: Long, need: String?, onOpen: () -> Unit): Tile =
    Tile("Calories", today?.let { (if (isLowEnd(it, wholeMs)) "At least " else "") + kcal(it.totalKcal) } ?: NONE, if (today != null) "So far today, roughly" else need?.let { "Needs $it" } ?: "Not enough measured yet", onOpen)

/** @param need see [caloriesNeed] */
@Composable
internal fun CaloriesScreen(day: DayData?, calories: DayCalories?, need: String?, today: LocalDate, onProfile: () -> Unit, onDate: (LocalDate) -> Unit, onBack: () -> Unit) {
    val palette = LocalPalette.current
    Screen(palette.surface) {
        ColourField(Field.effort, minHeight = if (day == null) 220.dp else 0.dp) {
            PageBar("Calories", Field.ink, onBack)
            if (day == null) return@ColourField
            DayStepper(if (day.isToday) "So far today" else day.date.show("EEE d MMM"), Field.ink, day.date < today, { onDate(day.date.minusDays(1)) }, { onDate(day.date.plusDays(1)) })
            Column(Modifier.padding(start = Gutter, end = Gutter, top = 12.dp, bottom = 24.dp)) {
                when {
                    calories != null -> {
                        if (isLowEnd(calories, day.endMs - day.startMs)) Text("At least", style = Type.card)
                        Text(kcal(calories.totalKcal), Modifier.semantics { heading() }, style = Type.hero)
                        Text("kcal burned, roughly", style = Type.lead)
                    }
                    need != null -> {
                        Text("Calories need $need.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("What a body burns at rest depends mostly on these.", Modifier.padding(top = 10.dp), style = Type.lead)
                        Pill("Add it", Field.ink, Color.White, onProfile, Modifier.padding(top = 16.dp))
                    }
                    else -> {
                        Text("Not enough was measured.", Modifier.semantics { heading() }, style = Type.headline)
                        Text("Calories come from your heart rate, so they need the band on and connected.", Modifier.padding(top = 10.dp), style = Type.lead)
                    }
                }
            }
        }
        if (day == null || calories == null) return@Screen
        Column(Modifier.padding(horizontal = Gutter)) {
            Row(Modifier.fillMaxWidth().padding(top = 24.dp), Arrangement.spacedBy(12.dp)) {
                Figure("At rest", kcal(calories.restingKcal), if (day.isToday) "kcal until now" else "kcal", Modifier.weight(1f))
                Figure("From activity", kcal(calories.activeKcal), "kcal", Modifier.weight(1f))
            }
            val missing = day.endMs - day.startMs - calories.measuredMs
            if (missing >= 15 * MINUTE) Text("${duration(missing)} of this day was not recorded, so activity in that time is missing.", Modifier.padding(top = 20.dp))
            SectionTitle("How it works", Modifier.padding(top = 28.dp))
            Text("At rest is what a body like yours needs just to keep going, from general formulas. For one person it is often 10% off.", Modifier.padding(top = 8.dp))
            Text("Activity comes from your heart rate and counts only clear effort. Easy walking adds little, while heat or being ill can add some.", Modifier.padding(top = 8.dp))
            Text("The energy shown for a workout uses another formula and includes the part at rest, so the two don't add up.", Modifier.padding(top = 8.dp))
            Text("A new weight counts from its day on. Earlier days keep theirs.", Modifier.padding(top = 12.dp), style = Type.small, color = palette.muted)
        }
    }
}
