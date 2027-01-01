package com.openband.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.openband.app.model.HealthValue
import com.openband.app.model.HomeWidget
import com.openband.app.model.MetricsEngine
import com.openband.app.model.Place
import com.openband.app.model.SampleStore
import com.openband.app.model.SleepCorrectionStore
import com.openband.app.ui.WidgetValues
import com.openband.app.ui.widgetValues
import com.openband.app.ui.widgetViews
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Recovery, sleep and strain on the home screen. */
class PhoneWidget(
    private val context: Context,
    private val store: SampleStore,
    private val corrections: SleepCorrectionStore,
    private val engine: MetricsEngine,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : HomeWidget {
    private val manager: AppWidgetManager? = context.getSystemService(AppWidgetManager::class.java)
    private val provider = ComponentName(context, WidgetProvider::class.java)

    override val canOffer get() = manager?.isRequestPinAppWidgetSupported == true

    override fun offer() { manager?.requestPinAppWidget(provider, null, null) }

    /** Writes it again after every new score or corrected night, and when a new day begins. */
    suspend fun keepUpToDate() {
        while (true) {
            val zone = ZoneId.systemDefault()
            val today = today(zone)
            val nextDay = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            withTimeoutOrNull((nextDay - nowMs()).coerceAtLeast(1_000).milliseconds) {
                combine(store.daily(today, today), corrections.sleepCorrections(today, today)) { _, _ -> }.collect { update() }
            }
        }
    }

    private val writing = Mutex()

    /** One at a time, so that older values read by one never land on top of newer ones written by another. */
    suspend fun update() = writing.withLock { write() }

    private suspend fun write() {
        val manager = manager ?: return
        val ids = manager.getAppWidgetIds(provider)
        if (ids.isEmpty()) return
        val open = PendingIntent.getActivity(context, 0, PhoneReminders.openAt(context, Place.TODAY), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.updateAppWidget(ids, widgetViews(context, values(), open))
    }

    suspend fun values(): WidgetValues {
        val zone = ZoneId.systemDefault()
        val now = nowMs()
        val today = today(zone)
        val rows = store.daily(today.minusDays(HISTORY_DAYS), today).first()
        val counted = engine.usualRanges(rows)[HealthValue.HRV]
        val evening = today.minusDays(1).atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
        return widgetValues(
            rows.find { it.date == today }, corrections.sleepCorrections(today, today).first().firstOrNull(),
            store.gaps(evening, now), counted?.nights ?: 0, counted?.nightsNeeded ?: 0, now, zone,
            samples = store.samples(evening, now),
        )
    }

    private fun today(zone: ZoneId): LocalDate = Instant.ofEpochMilli(nowMs()).atZone(zone).toLocalDate()

    private companion object {
        const val HISTORY_DAYS = 60L
    }
}

/** Android calls this when a widget is added, and every half hour, also while the phone sleeps through midnight. */
class WidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val app = context.applicationContext as OpenBandApplication
        // null when it is not called by a broadcast.
        val pending = goAsync()
        app.scope.launch {
            try {
                // Android allows a broadcast only a few seconds.
                withTimeoutOrNull(LONGEST_MS) {
                    app.widget.update()
                    app.updateScores()
                    app.widget.update()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("OpenBand", "Could not update the widget", e)
            } finally {
                pending?.finish()
            }
        }
    }

    private companion object {
        const val LONGEST_MS = 8_000L
    }
}
