package com.openband.app

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import com.openband.app.model.*
import java.io.File
import java.io.InputStream
import java.lang.reflect.Proxy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import org.junit.Assert.assertEquals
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
class HistoryImportPickerTest {
    private val nothing = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ImportStore::class.java)) { _, m, _ -> error(m.name) } as ImportStore
    private var texts = emptyList<String>()
    private val store = object : ImportStore by nothing {
        override suspend fun importHistory(files: List<() -> InputStream>): ImportResult {
            texts = files.map { open -> open().use { it.readBytes().decodeToString() } }
            return ImportResult.NotAnExport
        }
    }
    private val scope = CoroutineScope(Dispatchers.Default)
    private val picker = HistoryImportPicker(RuntimeEnvironment.getApplication(), store, scope)
    private val activity = Robolectric.buildActivity(ComponentActivity::class.java).create().also { picker.attach(it.get()) }.start().resume().get()

    private fun import(vararg files: File): ImportResult? {
        val outcome = scope.async { picker.import() }
        var request: org.robolectric.shadows.ShadowActivity.IntentForResult? = null
        waitFor { request = request ?: shadowOf(activity).nextStartedActivityForResult; request != null }
        val answer = Intent().apply {
            files.forEach { f -> val item = ClipData.Item(Uri.fromFile(f)); clipData?.addItem(item) ?: run { clipData = ClipData("", emptyArray(), item) } }
        }
        shadowOf(activity).receiveResult(request!!.intent, if (files.isEmpty()) Activity.RESULT_CANCELED else Activity.RESULT_OK, answer)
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

    private fun file(text: String) = File.createTempFile("export", ".csv").apply { writeText(text); deleteOnExit() }

    @Test fun `hands over every picked file`() {
        assertEquals(ImportResult.NotAnExport, import(file("a"), file("b")))
        assertEquals(listOf("a", "b"), texts)
    }

    @Test fun `cancelling imports nothing`() = assertNull(import())

    @Test fun `a file that has gone fails instead of crashing`() =
        assertEquals(ImportResult.Failed, import(file("a").apply { delete() }))
}
