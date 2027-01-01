package com.openband.app

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.openband.app.model.HistoryImports
import com.openband.app.model.ImportResult
import com.openband.app.model.ImportStore
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext

/** Imports the files the person picks. Works in [scope], so folding the phone doesn't cut it off. */
class HistoryImportPicker(
    private val context: Context,
    private val store: ImportStore,
    private val scope: CoroutineScope,
) : HistoryImports {
    private var open: ActivityResultLauncher<Array<String>>? = null
    private var picked: CompletableDeferred<List<Uri>>? = null

    /** Call from onCreate of the activity. */
    fun attach(activity: ComponentActivity) {
        open = activity.registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked?.complete(it) }
    }

    override suspend fun import(): ImportResult? = scope.async {
        picked?.complete(emptyList())
        val answer = CompletableDeferred<List<Uri>>().also { picked = it }
        // Any type, because file apps guess it from the name and often get it wrong.
        withContext(Dispatchers.Main) { open?.launch(arrayOf("*/*")) ?: answer.complete(emptyList()) }
        val files = answer.await().ifEmpty { return@async null }
        try {
            withContext(Dispatchers.IO) {
                store.importHistory(files.map { file -> { context.contentResolver.openInputStream(file) ?: throw IOException("No file to read") } })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e("OpenBand", "Could not import the files", e)
            ImportResult.Failed
        }
    }.await()
}
