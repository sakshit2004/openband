package com.openband.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import com.openband.app.model.DailyMetrics
import com.openband.app.model.RecordingGap
import com.openband.app.model.SleepCorrection
import com.openband.app.model.SleepSession
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h840dp-xhdpi")
class WidgetTest {
    private val now = demoToday.time(18, 4)
    private val night = SleepSession(demoToday.minusDays(1).time(23, 30), demoToday.time(7, 0), confidence = 0.9)
    private val today = DailyMetrics(demoToday, recovery = 71.4, strain = 9.42, sleep = night, coverage = 0.9)
    private fun values(day: DailyMetrics?, correction: SleepCorrection? = null, gaps: List<RecordingGap> = emptyList(), nights: Int = 30) = widgetValues(day, correction, gaps, nights, 7, now, demoZone)
    private val hole = listOf(RecordingGap(demoToday.time(1, 0), demoToday.time(4, 0)))

    @Test fun `figures and their time`() {
        assertEquals(WidgetWords("71", null, "7h 30m", "Sleep", "9.4", "18 Mar, 18:04"), widgetWords(values(today), demoZone))
        assertEquals("Sleep, part", widgetWords(values(today, gaps = hole), demoZone).sleepLabel)
        assertEquals("3 of 7 nights", widgetWords(values(today.copy(recovery = null), nights = 3), demoZone).soFar)
    }

    @Test fun `nothing is invented or carried over`() {
        val none = WidgetValues(null, null, null, now, 30, 7)
        assertEquals(none, values(null))
        assertEquals("Yesterday's figures are not today's", none, values(today.copy(date = demoToday.minusDays(1))))
        assertEquals(WidgetWords(NONE, null, NONE, "Sleep", NONE, "18 Mar, 18:04"), widgetWords(none, demoZone))
    }

    @Test fun `corrected times win, and the old recovery goes`() {
        val fixed = values(today, SleepCorrection(demoToday, demoToday.time(0, 0), demoToday.time(8, 0)))
        assertEquals(480 to null, fixed.sleepMin to fixed.recovery)
    }

    @Test fun `every size fits, also with large text`() {
        val context = RuntimeEnvironment.getApplication()
        val full = widgetWords(values(today), demoZone)
        val part = widgetWords(values(today.copy(recovery = null), gaps = hole, nights = 3), demoZone)
        listOf(1f, 1.3f).forEach { scale ->
            RuntimeEnvironment.setFontScale(scale)
            val large = if (scale > 1) "-large" else ""
            draw(context, wideWidget(context, full, null), 320, 100, "widget-wide$large")
            draw(context, wideWidget(context, part, null), 220, 86, "widget-narrow$large")
            draw(context, smallWidget(context, full, false, null), 150, 150, "widget-small$large")
            draw(context, smallWidget(context, part, false, null), 130, 130, "widget-smallest$large")
            draw(context, smallWidget(context, part, true, null), 130, 80, "widget-short$large")
        }
    }

    @Test fun `it can be handed to the home screen`() {
        val views = widgetViews(RuntimeEnvironment.getApplication(), values(today), zone = demoZone).apply(RuntimeEnvironment.getApplication(), FrameLayout(RuntimeEnvironment.getApplication()))
        assertTrue(texts(views).any { it.text == "71" })
    }

    private fun draw(context: Context, views: RemoteViews, width: Int, height: Int, name: String) {
        val density = context.resources.displayMetrics.density
        val view = views.apply(context, FrameLayout(context))
        view.measure(View.MeasureSpec.makeMeasureSpec((width * density).toInt(), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec((height * density).toInt(), View.MeasureSpec.EXACTLY))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val picture = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        File("build/screens").mkdirs()
        File("build/screens/$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        texts(view).forEach { t ->
            val line = t.layout
            assertTrue("$name cuts off \"${t.text}\"", line.getLineEnd(0) == t.text.length && line.getEllipsisCount(0) == 0 && line.getLineWidth(0) <= t.width - t.paddingLeft - t.paddingRight + 1)
        }
        fun lowest(v: View, top: Int): Int = if (v is ViewGroup) (0 until v.childCount).maxOf { lowest(v.getChildAt(it), top + v.top) } else top + v.bottom
        assertTrue("$name is taller than its place: ${lowest(view, 0)} of ${view.height}", lowest(view, 0) <= view.height)
    }

    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> if (view.visibility == View.VISIBLE) listOf(view) else emptyList()
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }
}
