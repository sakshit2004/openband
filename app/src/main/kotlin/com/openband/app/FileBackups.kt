package com.openband.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import com.openband.app.model.BackupCheck
import com.openband.app.model.Backups
import com.openband.app.model.DataBackup
import com.openband.app.model.RestoreResult
import com.openband.app.model.SaveResult
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 * Saves and restores backups through Android's file picker, so the app needs no access to other files.
 *
 * Belongs to the app rather than a screen, and works in [scope]: folding or turning the phone while a file is being
 * written must not cut it off.
 */
class FileBackups(
    private val context: Context,
    private val backup: DataBackup,
    private val scope: CoroutineScope,
    /** Runs a restore while nothing else reads or writes the data. */
    private val alone: suspend (suspend () -> RestoreResult) -> RestoreResult,
) : Backups {
    private val prefs = context.getSharedPreferences("backup", Context.MODE_PRIVATE)
    override val lastSavedMs = MutableStateFlow(prefs.getLong("last_saved_ms", 0).takeIf { it > 0 })

    private var create: ActivityResultLauncher<String>? = null
    private var open: ActivityResultLauncher<Array<String>>? = null
    private var picked: CompletableDeferred<Uri?>? = null
    private var chosen: Uri? = null

    /** Call from onCreate of the activity that shows the backup screen. */
    fun attach(activity: ComponentActivity) {
        create = activity.registerForActivityResult(ActivityResultContracts.CreateDocument(FILE_TYPE)) { picked?.complete(it) }
        open = activity.registerForActivityResult(ActivityResultContracts.OpenDocument()) { picked?.complete(it) }
    }

    override suspend fun save(): SaveResult = scope.async {
        val file = pick { create?.launch("openband-${LocalDate.now()}.backup") } ?: return@async SaveResult.CANCELLED
        try {
            withContext(Dispatchers.IO) {
                val out = context.contentResolver.openOutputStream(file, "wt") ?: throw IOException("No file to write to")
                out.use { backup.export(it) }
                // Read back, because a backup that can't be restored is worse than none.
                val check = backup.inspect { read(file) }
                if (check !is BackupCheck.Good) throw IOException("The saved file is not readable: $check")
            }
            val now = System.currentTimeMillis()
            prefs.edit().putLong("last_saved_ms", now).apply()
            lastSavedMs.value = now
            SaveResult.SAVED
        } catch (e: Exception) {
            Log.e(TAG, "Could not save the backup", e)
            // Half a file could be mistaken for a backup later.
            runCatching { DocumentsContract.deleteDocument(context.contentResolver, file) }
            SaveResult.FAILED
        }
    }.await()

    override suspend fun choose(): BackupCheck? = scope.async {
        chosen = null
        // Any type, because file apps guess it from the name and often get it wrong.
        val file = pick { open?.launch(arrayOf("*/*")) } ?: return@async null
        val check = try {
            withContext(Dispatchers.IO) { backup.inspect { read(file) } }
        } catch (e: Exception) {
            Log.e(TAG, "Could not read the backup", e)
            BackupCheck.Bad(RestoreResult.FAILED)
        }
        if (check is BackupCheck.Good) chosen = file
        check
    }.await()

    override suspend fun restoreChosen(): RestoreResult = scope.async {
        val file = chosen ?: return@async RestoreResult.FAILED
        chosen = null
        try {
            alone { withContext(Dispatchers.IO) { backup.restore { read(file) } } }
        } catch (e: Exception) {
            Log.e(TAG, "Could not restore the backup", e)
            RestoreResult.FAILED
        }
    }.await()

    private fun read(file: Uri): InputStream =
        context.contentResolver.openInputStream(file) ?: throw IOException("No file to read")

    private suspend fun pick(show: () -> Unit): Uri? {
        picked?.complete(null)
        val result = CompletableDeferred<Uri?>()
        picked = result
        withContext(Dispatchers.Main) { show() }
        return result.await()
    }

    private companion object {
        const val TAG = "OpenBand"
        const val FILE_TYPE = "application/octet-stream"
    }
}
