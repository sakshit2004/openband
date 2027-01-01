package com.openband.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.location.Location
import android.location.LocationManager
import com.openband.app.model.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class RoutesAndExportTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication
    private val day = LocalDate.of(2026, 1, 2)
    private fun at(hour: Int) = day.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Not an old day: the app itself runs beside the test and clears away old routes without a workout. */
    private fun today(hour: Int) = LocalDate.now().atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before fun startEmpty() = runBlocking { app.store.deleteEverything() }

    private fun points(from: Long, n: Int) = List(n) { RoutePoint(from + it * 2_000L, 51.0 + it * 1e-5, -114.0, 5.0, if (it % 2 == 0) 1040.5 else null) }

    @Test fun `a route comes back as it was, and only the asked part is deleted`() = runBlocking {
        val all = points(today(9), 200)
        app.routes.add(all)
        assertEquals(all, app.routes.route(today(9), today(10)).first())
        val (a, b) = today(9) + 90_000 to today(9) + 200_000
        app.routes.deleteRoute(a, b)
        assertEquals(all.filterNot { it.timeMs in a until b }, app.routes.route(today(9), today(10)).first())
        app.store.deleteEverything()
        assertTrue(app.routes.route(0, Long.MAX_VALUE).first().isEmpty())
    }

    @Test fun `a route without its workout goes after a day`() = runBlocking {
        app.routes.add(points(today(9), 60)); app.routes.add(points(today(12), 60))
        app.workoutLog.saveLoggedWorkout(LoggedWorkout(today(9), today(10), "Running"))
        app.routes.deleteLeftOver(app.workoutLog, today(13))
        assertEquals(120, app.routes.route(today(0), today(23)).first().size)
        app.routes.deleteLeftOver(app.workoutLog, today(13) + 86_400_000)
        assertEquals(points(today(9), 60), app.routes.route(today(0), today(23)).first())
    }

    @Test fun `positions are kept while it records, poor ones are not, and deleting everything drops them`() = runBlocking {
        fun fix(accuracy: Float) = Location(LocationManager.GPS_PROVIDER).apply { latitude = 51.0; longitude = -114.0; this.accuracy = accuracy }
        shadowOf(app.getSystemService(LocationManager::class.java)).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        val recorder = app.routeRecorder
        recorder.begin()
        recorder.keep(fix(5f)); recorder.keep(fix(500f)); recorder.keep(fix(6f))
        recorder.end()
        repeat(100) { if (app.routes.route(0, Long.MAX_VALUE).first().isEmpty()) Thread.sleep(20) }
        val kept = app.routes.route(0, Long.MAX_VALUE).first()
        assertEquals(listOf(5.0, 6.0), kept.map { it.accuracyM })
        assertNull(kept.first().altitudeM)
    }

    @Test fun `GPS runs only for a workout with the switch on, and stops with it`() = runBlocking {
        val shadow = shadowOf(app)
        val gps = app.getSystemService(LocationManager::class.java)
        shadowOf(gps).setProviderEnabled(LocationManager.GPS_PROVIDER, true)
        shadow.grantPermissions(android.Manifest.permission.ACCESS_FINE_LOCATION)
        fun started() = generateSequence { shadow.nextStartedService }.count { it.component?.className == RouteService::class.java.name }
        fun listeners() = shadowOf(gps).getLocationRequests(LocationManager.GPS_PROVIDER).size
        suspend fun settle() = repeat(10) { shadowOf(android.os.Looper.getMainLooper()).idle(); kotlinx.coroutines.delay(30) }

        app.routeRecorder.onVisible(true)
        val startMs = System.currentTimeMillis()
        for (end in listOf("finished", "discarded")) {
            app.routeRecorder.setOn(false)
            val id = app.workoutLog.saveLoggedWorkout(LoggedWorkout(startMs, null, "Running"))
            settle()
            assertEquals("The switch is off", 0, started())

            app.routeRecorder.setOn(true)
            settle()
            assertEquals(1, started())
            val service = org.robolectric.Robolectric.buildService(RouteService::class.java).create().startCommand(0, 1)
            assertEquals(1, listeners())
            assertTrue(app.routeRecorder.isRecording.value)

            generateSequence { shadow.nextStoppedService }.count()
            if (end == "finished") app.workoutLog.saveLoggedWorkout(LoggedWorkout(startMs, startMs + 1000, "Running", id = id)) else app.workoutLog.deleteLoggedWorkout(id)
            settle()
            assertTrue("A $end workout goes on recording", generateSequence { shadow.nextStoppedService }.any { it.component?.className == RouteService::class.java.name })
            service.destroy()
            assertEquals(0, listeners())
        }
        app.routeRecorder.setOn(false)
        app.workoutLog.saveLoggedWorkout(LoggedWorkout(System.currentTimeMillis(), null, "Running"))
        settle()
        assertEquals(0, started())
    }

    @Test fun `tables hold what is stored, with empty cells for what wasn't measured`() = runBlocking {
        app.store.saveDaily(DailyMetrics(day, recovery = 61.25, sleep = SleepSession(at(0), at(7), listOf(StageSpan(at(0), at(7), SleepStage.ASLEEP)), 0.8), coverage = 0.9))
        app.store.addJournalEntry(JournalEntry(at(8), JournalKind.NOTE, 1.0, "=1+1, \"quoted\""))
        app.store.addSamples(listOf(HeartSample(at(8), 60), HeartSample(at(8) + 1000, 63), HeartSample(at(8) + 86_400_000, 99)))
        app.band.measurements.addMeasurements(listOf(Measurement(at(8), MeasurementKind.WEIGHT_KG, 70.5, "person")))
        val bytes = ByteArrayOutputStream().also { app.export.writeTables(day, day, it) }.toByteArray()
        val files = ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes().decodeToString().trim().split("\r\n").drop(1) } }
        assertEquals(listOf("2026-01-02,61.25,,,,2026-01-02 00:00:00,2026-01-02 07:00:00,420,,,,0.9"), files["days.csv"])
        assertEquals(listOf("2026-01-02 08:00:00,note,1,\"'=1+1, \"\"quoted\"\"\""), files["journal.csv"])
        assertEquals(listOf("2026-01-02 08:00:00,61.5,60,63"), files["heart_rate_by_minute.csv"])
        assertEquals(listOf("2026-01-02 08:00:00,weight_kg,70.5,kg,person"), files["measurements.csv"])
        assertEquals(9, files.size)
    }

    @Test fun `the dashboard's data has nulls for what wasn't measured, and nothing private`() = runBlocking {
        app.store.saveDaily(DailyMetrics(day, recovery = 61.5, coverage = 0.5))
        app.store.addJournalEntry(JournalEntry(at(9), JournalKind.NOTE, 1.0, "</script> \"quoted\""))
        app.medicines.answerDose(app.medicines.saveMedicine(Medicine("Secret", addedMs = 1)), day, java.time.LocalTime.NOON, true)
        app.cycle.saveCycleDay(CycleDay(day, symptoms = setOf("Secret")))
        app.foods.saveFood(FoodEntry(at(10), "Oats", FoodNumbers(kcal = 4321.0)))
        (app.band.store as ChatStore).addChat(ChatRow(at(11), "Secret"))
        app.routes.add(listOf(RoutePoint(at(12), 51.0447, -114.0719, 5.0)))
        val cycle = "Cycle start time,Cycle end time,Cycle timezone"
        val imported = (app.band.store as ImportStore).importHistory(listOf({ "$cycle,Recovery score %,Day Strain,Sleep onset,Wake onset,Asleep duration (min)\n2025-12-30 23:30:00,2025-12-31 23:10:00,UTCZ,33,10.5,2025-12-30 23:30:00,2025-12-31 07:00:00,400\n".byteInputStream() }))
        assertTrue("$imported", imported is ImportResult.Imported)
        val data = app.export.dashboardData(day.minusDays(5), day)
        assertEquals(1, data.getJSONArray("days").length())
        assertEquals(listOf("2025-12-31", 33.0, 400), data.getJSONArray("imported").getJSONObject(0).run { listOf(getString("date"), getDouble("recovery"), getInt("asleepMin")) })
        listOf("4321", "51.04", "114.07").forEach { assertFalse(it, it in data.toString()) }
        val file = File("build/screens").apply { mkdirs() }.resolve("dashboard.html")
        file.outputStream().use { app.export.writeDashboard(day.minusDays(5), day, it) }
        assertFalse(DataExport.DASHBOARD_DATA in file.readText())
        assertFalse("</script> " in file.readText())
        val row = data.getJSONArray("days").getJSONObject(0)
        assertEquals(61.5, row.getDouble("recovery"), 0.0)
        assertTrue(row.has("strain") && row.isNull("strain"))
        assertEquals("$day" + "T09:00:00", data.getJSONArray("journal").getJSONObject(0).getString("time"))
        assertFalse("Secret" in data.toString())
    }

    /** Only the drawing: the simulated phone can't write a PDF. */
    @Test fun `the summary fits on its page`(): Unit = runBlocking {
        for (back in 0L..29L) {
            val ago = back * 86_400_000
            app.store.saveDaily(DailyMetrics(day.minusDays(back), 55.0 + back, 8.0 + back % 5, 52.0 + back % 4, 60.0 + back, SleepSession(at(0) - ago, at(7) - ago, listOf(StageSpan(at(0) - ago, at(7) - ago, SleepStage.ASLEEP)), 0.8), 80.0, 1.2, 0.9, breathsPerMin = 14.0))
        }
        app.band.measurements.addMeasurements(listOf(MeasurementKind.WEIGHT_KG to 71.5, MeasurementKind.BLOOD_PRESSURE_UPPER to 121.0, MeasurementKind.BLOOD_PRESSURE_LOWER to 78.0, MeasurementKind.GLUCOSE to 5.2).map { (kind, v) -> Measurement(at(8), kind, v, "health_connect") })
        val lines = app.export.summary(day.minusDays(29), day)
        assertEquals("30 of 30 days were at least half recorded.", lines[1].label)
        assertTrue(lines.map { "${it.label}: ${it.value}" }.toString(), lines.any { it.label == "Resting heart rate" && it.value == "53 bpm on average, 52 bpm to 55 bpm, 30 days" })
        assertTrue(lines.any { it.label == "Blood pressure, upper" && it.value == "121 mmHg, one entry" })
        val bitmap = Bitmap.createBitmap(FileExport.A4_WIDTH * 2, FileExport.A4_HEIGHT * 2, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        app.export.draw(Canvas(bitmap).apply { scale(2f, 2f) }, lines)
        File("build/screens").apply { mkdirs() }.resolve("summary.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
