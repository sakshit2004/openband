package com.openband.app

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONException
import org.json.JSONObject

/** A version of the app that can be installed. tools/publish-update.sh writes this as latest.json. */
data class Release(
    val versionCode: Long,
    val versionName: String,
    val notes: List<String>,
    val file: String,
    val size: Long,
    val sha256: String,
)

enum class UpdateProblem { OFFLINE, NOT_FOUND, SERVER, DAMAGED, NO_SPACE, BLOCKED, NOT_INSTALLED }

class UpdateException(val problem: UpdateProblem, cause: Throwable? = null) : Exception(problem.name, cause)

/**
 * Reads the `updates` branch of the app's repository. Only app files come in, and nothing about the person is sent.
 *
 * Early versions read a private repository with a GitHub key. [key] is one of those, if the person saved it: it is used
 * only while the open address doesn't answer, and [onKeyNotNeeded] is called once that does.
 *
 * Calls block, so make them on an IO dispatcher.
 */
class UpdateFeed(
    private val key: () -> String? = { null },
    private val base: String = "https://raw.githubusercontent.com/$REPOSITORY/updates/",
    private val keyBase: String = "https://api.github.com/repos/$REPOSITORY/contents/",
    private val onKeyNotNeeded: () -> Unit = {},
) {
    fun latest(): Release = request("latest.json") { body ->
        try {
            val json = JSONObject(body.readBytes().decodeToString())
            val notes = json.getJSONArray("notes")
            Release(
                versionCode = json.getLong("versionCode"),
                versionName = json.getString("versionName"),
                notes = List(notes.length(), notes::getString),
                file = json.getString("file"),
                size = json.getLong("size"),
                sha256 = json.getString("sha256"),
            )
        } catch (e: JSONException) {
            throw UpdateException(UpdateProblem.SERVER, e)
        }
    }

    /** Leaves nothing at [target] unless the whole file arrived unchanged. */
    fun download(release: Release, target: File, onProgress: (Float) -> Unit) {
        if (target.exists() && target.length() == release.size && sha256(target) == release.sha256) return
        val partial = File(target.path + ".part")
        try {
            // Room for the download and for Android's own copy of it.
            if (partial.absoluteFile.parentFile!!.usableSpace < release.size * 3) throw UpdateException(UpdateProblem.NO_SPACE)
            val digest = MessageDigest.getInstance("SHA-256")
            request(release.file) { body ->
                partial.outputStream().use { out ->
                    var done = 0L
                    body.forEachBlock { block, length ->
                        out.write(block, 0, length)
                        digest.update(block, 0, length)
                        done += length
                        onProgress((done.toFloat() / release.size).coerceAtMost(1f))
                    }
                }
            }
            if (digest.digest().hex() != release.sha256) throw UpdateException(UpdateProblem.DAMAGED)
            if (!partial.renameTo(target)) throw UpdateException(UpdateProblem.NO_SPACE)
        } finally {
            partial.delete()
        }
    }

    private fun <T> request(file: String, read: (InputStream) -> T): T {
        val key = key() ?: return request("$base$file", null, read)
        val found = try {
            request("$base$file", null, read)
        } catch (e: UpdateException) {
            if (e.problem != UpdateProblem.NOT_FOUND) throw e
            return request("$keyBase$file?ref=updates", key, read)
        }
        onKeyNotNeeded()
        return found
    }

    private fun <T> request(address: String, key: String?, read: (InputStream) -> T): T {
        val connection = URL(address).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.useCaches = false
            // The key must never follow a redirect to another address.
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "OpenBand")
            if (key != null) {
                connection.setRequestProperty("Accept", "application/vnd.github.raw+json")
                connection.setRequestProperty("Authorization", "Bearer $key")
            }
            when (connection.responseCode) {
                200 -> Unit
                // A refused key means the same as none: there is nothing this phone can read.
                401, 403, 404 -> throw UpdateException(UpdateProblem.NOT_FOUND)
                else -> throw UpdateException(UpdateProblem.SERVER)
            }
            return connection.inputStream.use { read(it) }
        } catch (e: IOException) {
            throw UpdateException(UpdateProblem.OFFLINE, e)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val REPOSITORY = "sakshit2004/openband"
        const val TIMEOUT_MS = 20_000
    }
}

private inline fun InputStream.forEachBlock(action: (ByteArray, Int) -> Unit) {
    val block = ByteArray(64 * 1024)
    while (true) {
        val length = read(block)
        if (length < 0) return
        action(block, length)
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { it.forEachBlock { block, length -> digest.update(block, 0, length) } }
    return digest.digest().hex()
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
