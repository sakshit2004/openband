package com.openband.app.band

import android.app.KeyguardManager
import android.content.Intent
import android.os.Looper
import android.os.PowerManager
import com.openband.app.model.Measurement
import com.openband.app.model.MeasurementKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PhoneUseTest {
    private val app = RuntimeEnvironment.getApplication()
    private val keyguard = shadowOf(app.getSystemService(KeyguardManager::class.java))
    private var clock = 0L

    private fun send(action: String) {
        clock += 1_000
        app.sendBroadcast(Intent(action))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun record(steps: () -> Unit): List<Measurement> {
        val seen = mutableListOf<Measurement>()
        runTest(UnconfinedTestDispatcher()) {
            val job = launch { phoneUse(app) { clock }.collect(seen::add) }
            steps()
            job.cancel()
        }
        return seen
    }

    @Test fun `a notification on a locked phone is not use, unlocking is`() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(false)
        keyguard.setKeyguardLocked(true)
        val seen = record {
            send(Intent.ACTION_SCREEN_ON)
            send(Intent.ACTION_SCREEN_OFF)
            send(Intent.ACTION_SCREEN_ON)
            send(Intent.ACTION_USER_PRESENT)
            send(Intent.ACTION_SCREEN_OFF)
        }
        assertEquals(listOf(0L to 0.0, 4_000L to 1.0, 5_000L to 0.0), seen.map { it.timeMs to it.value })
        assertEquals(setOf(MeasurementKind.PHONE_IN_USE to "phone"), seen.map { it.kind to it.source }.toSet())
    }

    @Test fun `works without a lock screen, and starts with the current state`() {
        shadowOf(app.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        keyguard.setKeyguardLocked(false)
        val seen = record {
            send(Intent.ACTION_SCREEN_OFF)
            send(Intent.ACTION_SCREEN_ON)
            send(Intent.ACTION_USER_PRESENT)
        }
        assertEquals(listOf(0L to 1.0, 1_000L to 0.0, 2_000L to 1.0), seen.map { it.timeMs to it.value })
    }
}
