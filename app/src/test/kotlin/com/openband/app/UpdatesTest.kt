package com.openband.app

import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.Signature
import android.content.pm.SigningInfo
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdatesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val server = FakeGitHub()
    private val apk = ByteArray(300_000) { (it * 31).toByte() }
    private val installed = LinkedBlockingQueue<ByteArray>()
    private var now = 1_000_000_000L

    @After fun stop() = server.close()

    private fun publish(code: Long, sha: String = sha256(apk)) {
        server.files["latest.json"] =
            """{"versionCode":$code,"versionName":"0.$code","notes":["New."],"file":"a.apk","size":${apk.size},"sha256":"$sha"}""".toByteArray()
        server.files["a.apk"] = apk
    }

    private val prefs get() = app.getSharedPreferences("updates", android.content.Context.MODE_PRIVATE)

    private fun updates(code: Long = 4, published: Boolean = true) = Updates(
        app, CoroutineScope(Dispatchers.Default), code, "0.$code", { installed += it.readBytes() }, published, { now },
    ) { key, notNeeded -> UpdateFeed(key, server.address + "open/", server.address + "key/", notNeeded) }

    private fun Updates.until(condition: (Updates.State) -> Boolean) = runBlocking { withTimeout(10_000) { state.first(condition) } }

    @Test fun `finds, downloads and installs a newer version`() {
        publish(5)
        val updates = updates()
        updates.check()
        assertEquals("0.5", updates.until { it.release != null && it.step == UpdateStep.Resting }.release!!.versionName)
        updates.downloadAndInstall()
        updates.until { it.step == UpdateStep.Installing }
        assertArrayEquals(apk, installed.poll(10, TimeUnit.SECONDS))
        assertTrue(server.requests.none { "Authorization" in it })
    }

    @Test fun `the installed version or an older one is no update`() {
        for (code in 3L..4L) {
            publish(code)
            val updates = updates()
            updates.check()
            assertNull(updates.until { it.upToDate }.release)
        }
    }

    @Test fun `a damaged download is never installed`() {
        publish(5, sha = sha256(byteArrayOf(1)))
        val updates = updates()
        updates.check()
        updates.until { it.release != null && it.step == UpdateStep.Resting }
        updates.downloadAndInstall()
        assertEquals(UpdateProblem.DAMAGED, updates.until { it.problem != null }.problem)
        assertTrue(installed.isEmpty())
        assertFalse(File(app.cacheDir, "update.apk").exists())
    }

    @Test fun `each failure has its own reason`() {
        val updates = updates()
        updates.check()
        assertEquals(UpdateProblem.NOT_FOUND, updates.until { it.problem != null && it.step == UpdateStep.Resting }.problem)
        server.status = 302
        updates.check()
        updates.until { it.problem == UpdateProblem.SERVER && it.step == UpdateStep.Resting }
        server.close()
        updates.check()
        updates.until { it.problem == UpdateProblem.OFFLINE && it.step == UpdateStep.Resting }
    }

    @Test fun `background checks announce a version once and respect their pace`() {
        publish(4)
        val first = updates()
        first.check()
        first.until { it.upToDate }
        publish(5)

        val announced = mutableListOf<String>()
        fun later(updates: Updates) { updates.checkIfOlderThan(HOUR) { announced += it.versionName }; Thread.sleep(500) }
        later(updates())
        assertEquals("Checked just now", 0, announced.size)
        now += 2 * HOUR
        later(updates())
        assertEquals(listOf("0.5"), announced)
        now += 2 * HOUR
        later(updates())
        assertEquals(listOf("0.5"), announced)
    }

    @Test fun `an offer that was replaced meanwhile installs the newest version`() {
        publish(5)
        val updates = updates()
        updates.check()
        updates.until { it.release != null && it.step == UpdateStep.Resting }
        publish(6)
        server.files["b.apk"] = server.files.remove("a.apk")!!
        server.files["latest.json"] = server.files["latest.json"]!!.decodeToString().replace("a.apk", "b.apk").toByteArray()
        updates.downloadAndInstall()
        assertEquals("0.6", updates.until { it.step == UpdateStep.Installing || it.problem != null }.release!!.versionName)
        assertArrayEquals(apk, installed.poll(10, TimeUnit.SECONDS))
    }

    @Test fun `a tap wins over a quiet check`() {
        publish(5)
        val updates = updates()
        updates.check()
        updates.until { it.release != null && it.step == UpdateStep.Resting }
        now += HOUR
        updates.checkIfOlderThan(0) {}
        updates.downloadAndInstall()
        updates.until { it.step == UpdateStep.Installing }
        assertArrayEquals(apk, installed.poll(10, TimeUnit.SECONDS))
    }

    @Test fun `a saved key works while the repository is private, and goes once it is open`() {
        prefs.edit().putString("key", "secret").commit()
        publish(5)
        server.closed = true
        val updates = updates()
        updates.check()
        updates.until { it.release != null && it.step == UpdateStep.Resting }
        val (withKey, without) = server.requests.partition { "Authorization: Bearer secret" in it }
        assertTrue(withKey.single().startsWith("GET /key/latest.json?ref=updates"))
        assertTrue(without.single().startsWith("GET /open/latest.json "))
        assertEquals("secret", prefs.getString("key", null))

        server.closed = false
        server.requests.clear()
        updates.downloadAndInstall()
        updates.until { it.step == UpdateStep.Installing }
        assertTrue(server.requests.isNotEmpty() && server.requests.none { "Authorization" in it })
        assertNull(prefs.getString("key", null))
    }

    @Test fun `a refused key is kept, because it may be the only way in`() {
        prefs.edit().putString("key", "secret").commit()
        server.status = 401
        val updates = updates()
        updates.check()
        assertEquals(UpdateProblem.NOT_FOUND, updates.until { it.problem != null && it.step == UpdateStep.Resting }.problem)
        assertEquals("secret", prefs.getString("key", null))
    }

    @Test fun `an app built from the source never looks for updates`() {
        val updates = updates(published = false)
        updates.checkIfOlderThan(0) {}
        updates.open()
        assertTrue(updates.state.value.open)
        Thread.sleep(200)
        assertTrue(server.requests.isEmpty())
    }

    @Test fun `only an app signed with the published key counts as published`() {
        val signature = Signature(byteArrayOf(1, 2, 3))
        val signing = Shadow.newInstanceOf(SigningInfo::class.java)
        shadowOf(signing).setSignatures(arrayOf(signature))
        shadowOf(app.packageManager).getInternalMutablePackageInfo(app.packageName).signingInfo = signing
        assertTrue(isPublishedBuild(app, sha256(signature.toByteArray())))
        assertFalse(isPublishedBuild(app, sha256(byteArrayOf(4))))
        assertFalse("The real key is the default", isPublishedBuild(app))
    }

    @Test fun `Android's answers reach the page`() {
        val real = (app as OpenBandApplication).updates
        fun answer(status: Int, fill: Intent.() -> Unit = {}) =
            InstallReceiver().onReceive(app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, status).apply(fill))
        answer(PackageInstaller.STATUS_PENDING_USER_ACTION) { putExtra(Intent.EXTRA_INTENT, Intent("confirm")) }
        assertEquals("confirm", (real.state.value.step as UpdateStep.Asking).question.action)
        answer(PackageInstaller.STATUS_FAILURE_ABORTED)
        assertEquals(UpdateStep.Resting, real.state.value.step)
        assertNull(real.state.value.problem)
        answer(PackageInstaller.STATUS_FAILURE_BLOCKED)
        assertEquals(UpdateProblem.BLOCKED, real.state.value.problem)
    }

    private companion object {
        const val HOUR = 3_600_000L
    }
}

private fun sha256(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }

private class FakeGitHub : AutoCloseable {
    val files = mutableMapOf<String, ByteArray>()
    val requests = java.util.concurrent.CopyOnWriteArrayList<String>()
    @Volatile var status = 200
    /** Whether only requests with a key find anything. */
    @Volatile var closed = false
    private val socket = ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress())
    val address = "http://127.0.0.1:${socket.localPort}/"

    private val answering = thread(isDaemon = true) {
        while (true) answer(try { socket.accept() } catch (e: java.io.IOException) { break })
    }

    private fun answer(client: Socket) = client.use {
        val request = generateSequence(it.getInputStream().bufferedReader()::readLine).takeWhile(String::isNotEmpty).joinToString("\n")
        requests += request
        val body = files[request.substringAfter("GET /").substringAfter("/").substringBefore(" ").substringBefore("?")].takeIf { !closed || "Authorization" in request }
        val code = if (status != 200) status else if (body == null) 404 else 200
        val out = it.getOutputStream()
        out.write("HTTP/1.1 $code X\r\nConnection: close\r\nLocation: http://127.0.0.1:1/\r\nContent-Length: ${body?.size ?: 0}\r\n\r\n".toByteArray())
        if (body != null) out.write(body)
        out.flush()
    }

    /** Waits, because until accept has given up, a new connection can still get in and is then never answered. */
    override fun close() {
        socket.close()
        answering.join(5_000)
    }
}
