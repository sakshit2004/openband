package com.openband.app.band

import android.Manifest
import android.app.Application
import android.app.job.JobScheduler
import android.bluetooth.BluetoothDevice
import android.content.Intent
import com.openband.app.model.BandState
import com.openband.app.model.BlockReason
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

@RunWith(RobolectricTestRunner::class)
class RecordingServiceTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val band = Band.run { forget(); get(app) }
    private val jobs get() = app.getSystemService(JobScheduler::class.java).allPendingJobs

    @Before fun setUp() {
        band.stop()
        band.settings.band = SavedBand("C0:00:00:00:00:01", BluetoothDevice.ADDRESS_TYPE_RANDOM, "Test")
        band.mutableState.value = BandState.Idle
        while (shadowOf(app).nextStartedService != null) Unit
        shadowOf(app).grantPermissions(Manifest.permission.BLUETOOTH_CONNECT)
    }

    @Test fun `does nothing before setup`() {
        band.settings.band = null
        band.start()
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(!band.isRecordingOn)
    }

    @Test fun `start runs the service and the watchdog, stop ends both`() {
        band.start()
        assertNotNull(shadowOf(app).nextStartedService)
        assertEquals(1, jobs.size)
        band.stop()
        assertEquals(0, jobs.size)
    }

    @Test fun `says when permission is missing`() {
        shadowOf(app).denyPermissions(Manifest.permission.BLUETOOTH_CONNECT)
        band.start()
        assertEquals(BandState.Blocked(BlockReason.PERMISSION_MISSING), band.state.value)
        assertNull(shadowOf(app).nextStartedService)
    }

    @Test fun `resumes after a phone restart, only if recording was on`() {
        val restarted = Intent(Intent.ACTION_BOOT_COMPLETED)
        RestartReceiver().onReceive(app, restarted)
        assertNull(shadowOf(app).nextStartedService)
        band.settings.recording = true
        RestartReceiver().onReceive(app, restarted)
        assertNotNull(shadowOf(app).nextStartedService)
    }

    @Test fun `a service that is shutting down can't overwrite its successor`() {
        val old = Any()
        val new = Any()
        band.takeOverState(old)
        assertTrue(band.setState(old, BandState.Connecting("Test")))
        band.takeOverState(new)
        assertFalse(band.setState(old, BandState.Idle))
        assertEquals(BandState.Connecting("Test"), band.state.value)
        assertTrue(band.setState(new, BandState.Idle))
    }

    @Test fun `the service shows its notification and goes idle when destroyed`() {
        band.settings.recording = true
        val service = Robolectric.buildService(RecordingService::class.java).create().startCommand(0, 1)
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        runBlocking {
            withTimeout(5_000) { band.state.first { it != BandState.Idle } }
            service.destroy()
            withTimeout(5_000) { band.state.first { it == BandState.Idle } }
        }
    }
}
