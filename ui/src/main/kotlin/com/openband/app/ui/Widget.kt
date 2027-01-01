package com.openband.app.ui

import android.app.PendingIntent
import android.content.Context
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import com.openband.app.model.DailyMetrics
import com.openband.app.model.HeartSample
import com.openband.app.model.RecordingGap
import com.openband.app.model.SleepCorrection
import java.time.Instant
import java.time.ZoneId

/** What the home screen widget shows. null means not measured. */
data class WidgetValues(
    val recovery: Double?,
    val sleepMin: Int?,
    val strain: Double?,
    /** When these were read. Shown with its date, because Android keeps an old widget on screen when the app isn't running. */
    val updatedMs: Long,
    /** Recorded nights so far, and how many a recovery needs. */
    val nights: Int,
    val nightsNeeded: Int,
    /** Too much of the night is missing to call it a whole one. */
    val partOfNight: Boolean = false,
)

/**
 * The same rules as on the Today screen: only the figures of today, and the person's own sleep times win.
 *
 * @param today the scored day, null without one. Another day's figures are left out.
 * @param correction the person's own times for last night, if there are any
 * @param gaps since the evening before
 * @param samples since the evening before, to notice that only one part of the night was found
 * @param nights recorded nights so far, last night included
 */
fun widgetValues(today: DailyMetrics?, correction: SleepCorrection?, gaps: List<RecordingGap>, nights: Int, nightsNeeded: Int, now: Long, zone: ZoneId, samples: List<HeartSample> = emptyList()): WidgetValues {
    val date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = DayData(date, true, date.atStartOfDay(zone).toInstant().toEpochMilli(), now, today?.takeIf { it.date == date }, emptyList(), gaps, emptyList(), correction?.takeIf { it.date == date })
    val night = day.night
    return WidgetValues(
        day.recovery, night?.let { ((it.asleepMs ?: it.inBedMs) / MINUTE).toInt() }, day.metrics?.strain, now, nights, nightsNeeded,
        night != null && (isPartial(night, gaps) || correction == null && holesAround(night, gaps, samples).isNotEmpty()),
    )
}

/** For AppWidgetManager. Text keeps its size when the phone's font is large, because the place it has does not grow. @param open what a tap on it opens */
fun widgetViews(context: Context, values: WidgetValues, open: PendingIntent? = null, zone: ZoneId = ZoneId.systemDefault()): RemoteViews {
    val words = widgetWords(values, zone)
    return RemoteViews(
        mapOf(
            SizeF(130f, 80f) to smallWidget(context, words, short = true, open),
            SizeF(130f, 130f) to smallWidget(context, words, short = false, open),
            SizeF(220f, 86f) to wideWidget(context, words, open),
        ),
    )
}

internal data class WidgetWords(val recovery: String, /** While a recovery can't be scored yet. */ val soFar: String?, val sleep: String, val sleepLabel: String, val strain: String, val time: String)

internal fun widgetWords(v: WidgetValues, zone: ZoneId) = WidgetWords(
    whole(v.recovery),
    if (v.recovery == null && v.nights < v.nightsNeeded) progress(v.nights, v.nightsNeeded) else null,
    v.sleepMin?.let { duration(it * MINUTE) } ?: NONE, if (v.partOfNight) "Sleep, part" else "Sleep",
    decimal(v.strain),
    "${Instant.ofEpochMilli(v.updatedMs).atZone(zone).toLocalDate().show("d MMM")}, ${clock(v.updatedMs, zone)}",
)

internal fun wideWidget(context: Context, words: WidgetWords, open: PendingIntent?) = RemoteViews(context.packageName, R.layout.widget_wide).apply {
    setTextViewText(R.id.widget_recovery, words.recovery)
    setTextViewText(R.id.widget_sleep_label, words.sleepLabel)
    setTextViewText(R.id.widget_sleep, words.sleep)
    setTextViewText(R.id.widget_strain, words.strain)
    setTextViewText(R.id.widget_time, listOfNotNull(words.soFar, words.time).joinToString(". "))
    if (open != null) setOnClickPendingIntent(android.R.id.background, open)
}

/** @param short only the recovery, for a place that is one row high */
internal fun smallWidget(context: Context, words: WidgetWords, short: Boolean, open: PendingIntent?) = RemoteViews(context.packageName, R.layout.widget_small).apply {
    setTextViewText(R.id.widget_recovery, words.soFar ?: words.recovery)
    setTextViewText(R.id.widget_sleep, "${words.sleepLabel} ${words.sleep}")
    setTextViewText(R.id.widget_strain, "Strain ${words.strain}")
    listOf(R.id.widget_sleep, R.id.widget_strain).forEach { setViewVisibility(it, if (short) View.GONE else View.VISIBLE) }
    setTextViewText(R.id.widget_time, words.time)
    if (open != null) setOnClickPendingIntent(android.R.id.background, open)
}
