package com.openband.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import com.openband.app.model.*
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FileBackupsTest {
    private class FakeBackup(var exportFails: Boolean = false) : DataBackup {
        var restored: String? = null
        override suspend fun export(to: OutputStream) {
            to.write("good".toByteArray())
            if (exportFails) throw java.io.IOException("disk full")
        }
        override suspend fun inspect(open: () -> InputStream) =
            if (open().use { it.readBytes() }.decodeToString() == "good") BackupCheck.Good(BackupInfo(1, null, null))
            else BackupCheck.Bad(RestoreResult.NOT_A_BACKUP)
        override suspend fun restore(open: () -> InputStream): RestoreResult {
            restored = open().use { it.readBytes() }.decodeToString()
            return RestoreResult.RESTORED
        }
    }

    private val data = FakeBackup()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val backups = FileBackups(RuntimeEnvironment.getApplication(), data, scope) { it() }
    private val activity: ComponentActivity = Robolectric.buildActivity(ComponentActivity::class.java).create()
        .also { backups.attach(it.get()) }.start().resume().get()

    /** Starts [action], answers the file picker with [file], and returns the outcome. */
    private fun <T> withPick(file: File?, action: suspend () -> T): T {
        val outcome: Deferred<T> = scope.async { action() }
        var request: org.robolectric.shadows.ShadowActivity.IntentForResult? = null
        waitFor { request = request ?: shadowOf(activity).nextStartedActivityForResult; request != null }
        val answer = file?.let { Intent().setData(Uri.fromFile(it)) }
        shadowOf(activity).receiveResult(request!!.intent, if (file == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, answer)
        waitFor { outcome.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return outcome.getCompleted()
    }

    private fun waitFor(done: () -> Boolean) {
        repeat(200) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        error("Timed out")
    }

    private fun file(text: String = "") = File.createTempFile("backup", null).apply { writeText(text) }

    @Test fun `a saved file is written and remembered`() {
        val file = file()
        assertNull(backups.lastSavedMs.value)
        assertEquals(SaveResult.SAVED, withPick(file) { backups.save() })
        assertEquals("good", file.readText())
        assertNotNull(backups.lastSavedMs.value)
    }

    @Test fun `cancelling and failing don't count as saved`() {
        assertEquals(SaveResult.CANCELLED, withPick(null) { backups.save() })
        data.exportFails = true
        assertEquals(SaveResult.FAILED, withPick(file()) { backups.save() })
        assertNull(backups.lastSavedMs.value)
    }

    @Test fun `only a checked file is restored, and only once`() {
        assertEquals(BackupCheck.Bad(RestoreResult.NOT_A_BACKUP), withPick(file("photo")) { backups.choose() })
        assertEquals(RestoreResult.FAILED, kotlinx.coroutines.runBlocking { backups.restoreChosen() })
        assertNull(data.restored)
        withPick(file("good")) { backups.choose() }
        assertEquals(RestoreResult.RESTORED, kotlinx.coroutines.runBlocking { backups.restoreChosen() })
        assertEquals("good", data.restored)
        assertEquals(RestoreResult.FAILED, kotlinx.coroutines.runBlocking { backups.restoreChosen() })
    }
}
