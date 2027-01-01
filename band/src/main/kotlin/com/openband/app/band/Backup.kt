package com.openband.app.band

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteFullException
import com.openband.app.model.BackupCheck
import com.openband.app.model.BackupInfo
import com.openband.app.model.DataBackup
import com.openband.app.model.RestoreResult
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val MAGIC = "OPENBAND".toByteArray()
private const val FORMAT = 1
private const val NONE = Long.MIN_VALUE

private object Nowhere : OutputStream() {
    override fun write(b: Int) = Unit
    override fun write(b: ByteArray, off: Int, len: Int) = Unit
}

/**
 * Backup files. The layout is "OPENBAND", the format number, and then compressed: the database version, when it was
 * made, the times of the first and last sample, the size of the database, and the database. The compression adds a
 * checksum, which finds damage and missing pieces.
 */
internal class Backup(
    private val context: Context,
    private val store: SqliteStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : DataBackup {
    private class Problem(val why: RestoreResult) : Exception()
    private class Header(val version: Int, val info: BackupInfo, val size: Long)

    private val oneAtATime = Mutex()
    private val database get() = context.getDatabasePath(DATABASE_FILE)

    override suspend fun export(to: OutputStream) = oneAtATime.withLock {
        withContext(io) {
            val copy = File(database.path + EXPORT_SUFFIX)
            try {
                deleteCopy(copy)
                if (copy.parentFile!!.usableSpace < database.length()) throw IOException("Not enough space for a copy")
                store.copyTo(copy)
                write(copy, to)
            } catch (e: SQLiteException) {
                throw IOException("Could not copy the database", e)
            } finally {
                deleteCopy(copy)
            }
        }
    }

    private suspend fun write(copy: File, to: OutputStream) {
        val (first, last) = SQLiteDatabase.openDatabase(copy.path, null, SQLiteDatabase.OPEN_READONLY) {}.use { db ->
            db.rawQuery("SELECT min(time_ms), max(time_ms) FROM heart_samples", null).use {
                it.moveToFirst()
                if (it.isNull(0)) NONE to NONE else it.getLong(0) to it.getLong(1)
            }
        }
        to.write(MAGIC)
        DataOutputStream(to).writeInt(FORMAT)
        val zip = object : GZIPOutputStream(to, 1 shl 16) {
            init {
                def.setLevel(Deflater.BEST_SPEED)
            }
        }
        val out = DataOutputStream(zip)
        out.writeInt(DATABASE_VERSION)
        out.writeLong(now())
        out.writeLong(first)
        out.writeLong(last)
        out.writeLong(copy.length())
        copy.inputStream().use { copy(it, out, copy.length()) }
        out.flush()
        zip.finish()
        to.flush()
    }

    override suspend fun inspect(open: () -> InputStream): BackupCheck = withContext(io) {
        try {
            BackupCheck.Good(read(open, Nowhere).info)
        } catch (e: Problem) {
            BackupCheck.Bad(e.why)
        }
    }

    override suspend fun restore(open: () -> InputStream): RestoreResult = oneAtATime.withLock {
        withContext(io) {
            val prepared = File(database.path + RESTORE_SUFFIX)
            try {
                deleteCopy(prepared)
                prepared.parentFile!!.mkdirs()
                val header = FileOutputStream(prepared).use { file ->
                    read(open, file) {
                        if (prepared.usableSpace < it.size) throw Problem(RestoreResult.NOT_ENOUGH_SPACE)
                    }.also { file.fd.sync() }
                }
                prepare(prepared, header.version)
                if (store.replaceWith(prepared)) RestoreResult.RESTORED else RestoreResult.FAILED
            } catch (e: Problem) {
                e.why
            } catch (e: SQLiteFullException) {
                RestoreResult.NOT_ENOUGH_SPACE
            } catch (e: SQLiteException) {
                RestoreResult.DAMAGED
            } catch (e: IOException) {
                RestoreResult.FAILED
            } finally {
                deleteCopy(prepared)
            }
        }
    }

    /** Checks the restored file and upgrades it if it is from an older version of the app. */
    private fun prepare(file: File, version: Int) {
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE) {}.use { db ->
            fun text(sql: String) = db.rawQuery(sql, null).use { if (it.moveToFirst()) it.getString(0) else "" }
            if (db.version != version || text("PRAGMA quick_check") != "ok") throw Problem(RestoreResult.DAMAGED)
            // The app makes none of these. They could change the data by themselves later.
            if (text("SELECT count(*) FROM sqlite_master WHERE type IN ('trigger', 'view')") != "0") {
                throw Problem(RestoreResult.DAMAGED)
            }
            db.beginTransaction()
            try {
                upgrade(db, version)
                db.version = DATABASE_VERSION
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            TABLES.forEach { text("SELECT count(*) FROM $it") }
        }
    }

    /** Reads the whole file, copying the database to [to]. [before] runs once the header is known. */
    private suspend fun read(open: () -> InputStream, to: OutputStream, before: (Header) -> Unit = {}): Header {
        val source = try {
            open()
        } catch (e: Exception) {
            throw Problem(RestoreResult.FAILED)
        }
        return source.use {
            try {
                val magic = ByteArray(MAGIC.size)
                val plain = DataInputStream(source)
                try {
                    plain.readFully(magic)
                } catch (e: EOFException) {
                    throw Problem(RestoreResult.NOT_A_BACKUP)
                }
                if (!magic.contentEquals(MAGIC)) throw Problem(RestoreResult.NOT_A_BACKUP)
                if (plain.readInt() > FORMAT) throw Problem(RestoreResult.FROM_NEWER_APP)

                val data = DataInputStream(GZIPInputStream(source, 1 shl 16))
                val version = data.readInt()
                val created = data.readLong()
                val first = data.readLong().takeIf { it != NONE }
                val last = data.readLong().takeIf { it != NONE }
                val header = Header(version, BackupInfo(created, first, last), data.readLong())
                if (version > DATABASE_VERSION) throw Problem(RestoreResult.FROM_NEWER_APP)
                if (version < 1 || header.size < 0) throw Problem(RestoreResult.DAMAGED)
                before(header)
                copy(data, to, header.size)
                // Reading past the end is what makes the checksum be compared.
                if (data.read() != -1) throw Problem(RestoreResult.DAMAGED)
                header
            } catch (e: EOFException) {
                throw Problem(RestoreResult.DAMAGED)
            } catch (e: ZipException) {
                throw Problem(RestoreResult.DAMAGED)
            } catch (e: IOException) {
                throw Problem(RestoreResult.FAILED)
            }
        }
    }

    private suspend fun copy(from: InputStream, to: OutputStream, size: Long) {
        val buffer = ByteArray(1 shl 16)
        var left = size
        while (left > 0) {
            coroutineContext.ensureActive()
            val count = from.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (count < 0) throw EOFException()
            to.write(buffer, 0, count)
            left -= count
        }
    }

    private fun deleteCopy(file: File) {
        for (part in listOf("", "-journal", "-wal", "-shm")) File(file.path + part).delete()
    }
}
