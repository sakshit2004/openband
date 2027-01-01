package com.openband.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.openband.app.model.DailyMetrics
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PhoneWidgetTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val manager get() = app.getSystemService(AppWidgetManager::class.java)
    private val today: LocalDate = LocalDate.now()
    private fun at(hour: Int) = today.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun start() = runBlocking { app.store.deleteEverything() }

    private fun texts(id: Int): List<String> {
        fun all(view: View): List<String> = when (view) {
            is TextView -> listOf(view.text.toString())
            is ViewGroup -> (0 until view.childCount).flatMap { all(view.getChildAt(it)) }
            else -> emptyList()
        }
        return all(shadowOf(manager).getViewFor(id))
    }

    /** The updates come from the running app, not from this test. */
    private fun waitFor(id: Int, text: String) {
        repeat(100) { if (texts(id).any { text in it }) return; Thread.sleep(50) }
        throw AssertionError("\"$text\" is not in ${texts(id)}")
    }

    private fun save(recovery: Double) = runBlocking {
        app.store.saveDaily(DailyMetrics(today, coverage = 1.0, recovery = recovery, strain = 7.3, sleep = SleepSession(at(0), at(8), confidence = 1.0)))
    }

    @Test fun `it follows new scores and corrected nights by itself`() {
        assertTrue(manager.installedProviders.isEmpty() || ComponentName(app, WidgetProvider::class.java) in manager.installedProviders.map { it.provider })
        save(64.0)
        val id = shadowOf(manager).createWidget(WidgetProvider::class.java, com.openband.app.ui.R.layout.widget_wide)
        waitFor(id, "64")
        save(71.0)
        waitFor(id, "71")
        runBlocking { app.corrections.saveSleepCorrection(SleepCorrection(today, at(1), at(6))) }
        waitFor(id, "5h 00m")
        assertTrue("The recovery of the old times is still there: ${texts(id)}", "71" !in texts(id))
    }

    @Test fun `after midnight nothing of the day before is left`() = runBlocking {
        save(64.0)
        val widget = PhoneWidget(app, app.store, app.corrections, app.engine) { at(0) + 24 * 3_600_000L + 60_000 }
        val values = widget.values()
        assertNull(values.recovery)
        assertNull(values.sleepMin)
        assertNull(values.strain)
        assertEquals(64.0, app.store.daily(today, today).first().single().recovery)
    }
}
