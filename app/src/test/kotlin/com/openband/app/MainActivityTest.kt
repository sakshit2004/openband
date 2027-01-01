package com.openband.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import com.openband.app.band.SetupResult
import com.openband.app.model.ChatMessage
import com.openband.app.model.DailyMetrics
import com.openband.app.model.DraftState
import com.openband.app.model.HeartSample
import com.openband.app.model.JournalEntry
import com.openband.app.model.JournalKind
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import com.openband.app.model.SleepCorrection
import com.openband.app.model.StrengthStore
import com.openband.app.model.StrengthSet
import com.openband.app.model.LoggedWorkout
import com.openband.app.model.UserProfile
import com.openband.app.model.VoiceProblem
import com.openband.app.model.VoiceState
import java.io.File
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer

/** The whole app wired together on a simulated phone. Pictures go to build/screens. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h840dp-xhdpi")
class MainActivityTest {
    private val app get() = RuntimeEnvironment.getApplication() as OpenBandApplication

    /** An endless animation takes minutes to simulate. */
    @Before fun turnAnimationsOff() {
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    /** The band, and with it the stored data, outlives the simulated phone of an earlier test. */
    @Before fun startEmpty() = runBlocking { app.store.deleteEverything() }

    private fun settle() = repeat(20) {
        shadowOf(Looper.getMainLooper()).idleFor(100, TimeUnit.MILLISECONDS)
        Thread.sleep(25)
    }

    private fun picture(activity: ComponentActivity, name: String) {
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File("build/screens").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun `a fresh install opens and asks for Bluetooth permission on start`() {
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        settle()
        picture(activity, "first-open")
        activity.javaClass.getDeclaredMethod("beginRecording").apply { isAccessible = true }.invoke(activity)
        val asked = shadowOf(activity).lastRequestedPermission
        assertNotNull(asked)
        assertTrue("android.permission.BLUETOOTH_CONNECT" in asked.requestedPermissions)
    }

    /** What an update does on a phone that already holds nights scored by the older version. */
    @Test fun `new sleep rules rescore past nights and keep everything recorded`() = runBlocking {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()
        fun rate(from: Long, to: Long, bpm: Int) = (from until to step 5_000).mapIndexed { i, t -> HeartSample(t, bpm + i / 60 % 3) }
        val nights = listOf(today.minusDays(40), today.minusDays(2), today.minusDays(1))
        // Every evening is calm enough to pass for sleep, so only the phone tells them apart. Much closer to
        // the sleeping rate, the rules would take it for falling asleep with the screen on.
        val samples = nights.flatMap {
            val before = it.minusDays(1)
            rate(at(before, 20), at(before, 23), 67) + rate(at(before, 23), at(it, 7), 55) + rate(at(it, 7), at(it, 10), 85)
        }
        app.band.store.addSamples(samples)
        // Seen before the last night began, so it counts for that night and not for the one before.
        val phone = listOf(0.0 to at(today.minusDays(2), 19), 1.0 to at(today.minusDays(2), 21), 0.0 to at(today.minusDays(2), 23))
            .map { (value, time) -> Measurement(time, MeasurementKind.PHONE_IN_USE, value, "phone") }
        app.band.measurements.addMeasurements(phone)
        app.band.store.addJournalEntry(JournalEntry(at(nights[1], 9), JournalKind.entries.first(), 1.0))
        nights.forEach { app.band.store.saveDaily(DailyMetrics(it, strain = 21.0, coverage = 0.01)) }
        val scores = app.getSharedPreferences("scores", Context.MODE_PRIVATE)
        scores.edit().putInt("engine_version", 1).commit()

        app.updateScores()

        val from = at(today.minusDays(60), 0)
        val until = at(today.plusDays(1), 0)
        assertEquals(samples, app.band.store.samples(from, until))
        assertEquals(phone, app.band.measurements.measurements(MeasurementKind.PHONE_IN_USE, from, until).first())
        assertEquals(1, app.band.store.journal(from, until).first().size)
        assertEquals(app.engine.version, scores.getInt("engine_version", 0))
        val days = app.band.store.daily(today.minusDays(60), today).first().associateBy { it.date }
        for (night in nights) {
            val day = days.getValue(night)
            assertTrue("$night still has its old score", day.coverage > 0.1)
            val wake = checkNotNull(day.sleep) { "$night lost its sleep" }.endMs
            assertEquals(at(night, 7).toDouble(), wake.toDouble(), 20 * 60_000.0)
        }
        assertEquals(at(today.minusDays(2), 23).toDouble(), days.getValue(nights[2]).sleep!!.startMs.toDouble(), 20 * 60_000.0)
    }

    @Test fun `correcting a night rescores it, and taking that back restores what was found`() = runBlocking {
        val night = LocalDate.now().minusDays(1)
        fun at(date: LocalDate, hour: Int) = date.atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun rate(from: Long, to: Long, bpm: Int) = (from until to step 5_000).mapIndexed { i, t -> HeartSample(t, bpm + i / 60 % 3) }
        val before = night.minusDays(1)
        app.band.store.addSamples(
            rate(at(before, 20), at(before, 23), 85) + rate(at(before, 23), at(night, 7), 55) + rate(at(night, 7), at(night, 10), 85),
        )
        app.updateScores()
        val rows = app.store.daily(night, night).map { it.singleOrNull() }
        val automatic = checkNotNull(rows.first())
        assertNotNull(automatic.sleep)
        fun DailyMetrics?.isCorrected() = this?.sleep?.let { it.startMs == at(night, 1) && it.endMs == at(night, 6) } == true

        app.corrections.saveSleepCorrection(SleepCorrection(night, at(night, 1), at(night, 6)))
        withTimeout(10_000) { rows.first { it.isCorrected() } }
        // As after an update with new rules.
        app.band.store.saveDaily(DailyMetrics(night, coverage = 0.01))
        app.getSharedPreferences("scores", Context.MODE_PRIVATE).edit().putInt("engine_version", 1).commit()
        app.updateScores()
        assertTrue(rows.first().isCorrected())

        app.corrections.deleteSleepCorrection(night)
        withTimeout(10_000) { rows.first { it == automatic } }
        Unit
    }

    @Test fun `the assistant saves to the real journal without a key, and takes it back`() = runBlocking {
        val journal = app.store.journal(0, Long.MAX_VALUE)
        suspend fun reply(to: String): ChatMessage {
            val before = app.assistant.messages(1).first().lastOrNull()?.id ?: 0
            app.assistant.send(to)
            return withTimeout(10_000) { app.assistant.messages(1).first { it.lastOrNull()?.run { id > before && reply != null } == true }.last() }
                .also { withTimeout(10_000) { app.assistant.answering.first { !it } } }
        }
        assertEquals(DraftState.ASKING, reply("feeling tired").drafts)
        val offer = reply("2")
        assertEquals(DraftState.OFFERED, offer.drafts)
        assertTrue("Saved without being asked to", journal.first().isEmpty())
        assertTrue(app.assistant.save(offer.id))
        assertEquals(JournalKind.ENERGY to 2.0, journal.first().single().let { it.kind to it.value })
        assertTrue(app.assistant.undo(offer.id))
        assertTrue(journal.first().isEmpty())
        assertEquals("The whole chat is kept", listOf("feeling tired", "2"), app.assistant.messages(99).first().mapNotNull { it.said })
        app.store.deleteEverything()
        assertTrue(app.assistant.messages(99).first().isEmpty())
    }

    @Test fun `without a speech recognizer or permission, voice says so`() {
        app.voice.start()
        assertEquals(VoiceProblem.NO_PERMISSION, (app.voice.state.value as VoiceState.Problem).why)
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(false)
        app.voice.start()
        settle()
        assertEquals(VoiceProblem.NOT_AVAILABLE, (app.voice.state.value as VoiceState.Problem).why)
        app.voice.cancel()
    }

    @Test fun `what the phone's recognizer hears becomes text`() {
        shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        app.voice.start()
        // The simulated phone doesn't say which languages it has, so the app goes ahead after a moment.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(4))
        val recognizer = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        fun words(text: String) = Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text)) }
        recognizer.triggerOnReadyForSpeech(Bundle())
        recognizer.triggerOnPartialResults(words("slept at one"))
        assertEquals("slept at one", (app.voice.state.value as VoiceState.Listening).text)
        val said = CoroutineScope(Dispatchers.Main.immediate).async { app.voice.finish() }
        recognizer.triggerOnResults(words("slept at one, tired"))
        settle()
        assertEquals("slept at one, tired", runBlocking { said.await() })
    }

    @Test fun `a dismissed strength workout keeps its sets for when it comes back`() = runBlocking {
        val gym = LoggedWorkout(1_000_000, 2_000_000, "Strength")
        val id = app.workoutLog.saveLoggedWorkout(gym)
        val strength = app.band.store as StrengthStore
        strength.saveSet(StrengthSet(id, "Row", 10, 40.0, 1_500_000))
        app.workoutLog.saveLoggedWorkout(gym.copy(id = id, dismissed = true))
        app.workoutLog.saveLoggedWorkout(gym.copy(id = id))
        assertEquals("Row", strength.setsOf(id).first().single().exercise)
        app.workoutLog.deleteLoggedWorkout(id)
        assertTrue(strength.setsOf(id).first().isEmpty())
    }

    @Test fun `a recording ends up as a score, and deleting removes it`() = runBlocking {
        val now = System.currentTimeMillis()
        app.band.store.saveProfile(UserProfile(birthYear = 1990))
        app.band.store.addSamples((0 until 600).map { HeartSample(now - 600_000 + it * 1000L, 70) })
        app.updateScores()
        val days = { runBlocking { app.store.daily(LocalDate.now().minusDays(1), LocalDate.now()).first() } }
        assertTrue(days().isNotEmpty())
        assertTrue(days().last().coverage > 0)
        assertNull("One short recording is no night", days().last().recovery)
        app.store.deleteEverything()
        app.updateScores()
        assertEquals(emptyList<Any>(), days())
    }

    private fun draw(name: String, content: @Composable () -> Unit) {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().setContent { content() }
        settle()
        picture(controller.get(), name)
        // The searching animation never ends, so an open screen would slow down everything after it.
        controller.pause().stop().destroy()
    }

    @Test fun drawSetup() {
        draw("find") { FindBandScreen(emptyList(), null, null, {}, {}, {}, {}) }
        draw("found") { FindBandScreen(listOf("Band A"), null, null, {}, {}, {}, {}) }
        draw("pairing") { FindBandScreen(listOf("Band A"), null, SetupResult.PairingNeeded, {}, {}, {}, {}) }
        draw("unpaired") { FindBandScreen(listOf("Band A"), null, SetupResult.ReadyHeartRateOnly, {}, {}, {}, {}) }
        draw("battery") { BatteryScreen(false, true, {}, {}, {}) }
    }

    @Test fun drawUpdates() {
        val release = Release(5, "0.4.0", listOf("An example of what is new."), "a.apk", 22_800_000, "")
        fun page(name: String, state: Updates.State, canInstall: Boolean = true) =
            draw(name) { UpdateScreen(state, "0.3.0", canInstall, {}, {}, {}, {}) }
        page("update-own-build", Updates.State(published = false))
        page("update-ready", Updates.State(true, release))
        page("update-allow", Updates.State(true, release), canInstall = false)
        page("update-downloading", Updates.State(true, release, UpdateStep.Downloading(0.4f)))
        page("update-not-found", Updates.State(true, problem = UpdateProblem.NOT_FOUND))
        page("update-latest", Updates.State(true, upToDate = true))
    }
}
