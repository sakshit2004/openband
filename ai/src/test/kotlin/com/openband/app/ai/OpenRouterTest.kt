package com.openband.app.ai

import com.openband.app.model.AssistantProblem
import com.openband.app.model.KeyCheck
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.*
import kotlinx.coroutines.runBlocking

class OpenRouterTest {
    private class Keys(override var key: String? = null) : KeyStore
    private var status = 200
    private var answer = ""
    private var got = ""
    private var auth = ""
    private val server = ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))
    private val serving = thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { c ->
                    val input = c.getInputStream().buffered()
                    fun line() = buildString { while (true) { val b = input.read(); if (b < 0 || b == 10) break; if (b != 13) append(b.toChar()) } }
                    var length = 0
                    while (true) { val l = line(); if (l.isEmpty()) break
                        if (l.startsWith("Authorization:")) auth = l.substringAfter(": ")
                        if (l.startsWith("Content-Length:")) length = l.substringAfter(": ").toInt() }
                    got = ByteArray(length) { input.read().toByte() }.decodeToString()
                    c.getOutputStream().write("HTTP/1.1 $status X\r\nContent-Length: ${answer.length}\r\nConnection: close\r\n\r\n$answer".encodeToByteArray())
                }
            } catch (e: IOException) { }
        }

    /** A thread still waiting to accept can take one last connection, so wait until it is gone. */
    private fun close() { server.close(); serving.join() }
    private val base = "http://127.0.0.1:${server.localPort}/"
    @AfterTest fun stop() = close()

    @Test fun `a key is stored only once accepted`() = runBlocking {
        val keys = Keys(); val r = OpenRouter(keys, "m", base)
        answer = "{}"; status = 401
        assertEquals(KeyCheck.REFUSED, r.enable("bad")); assertNull(keys.key); assertFalse(r.enabled.value)
        status = 200
        assertEquals(KeyCheck.ACCEPTED, r.enable(" sk-test\n")); assertEquals("sk-test", keys.key); assertTrue(r.enabled.value)
        r.disable(); assertNull(keys.key); assertFalse(r.enabled.value)
    }

    @Test fun `asks only providers that keep nothing`() = runBlocking {
        answer = """{"choices":[{"message":{"content":"hi"}}]}"""
        assertEquals("hi", OpenRouter(Keys("k"), "m", base).generate("s", "u"))
        assertEquals("Bearer k", auth); assertContains(got, "\"zdr\":true"); assertContains(got, "\"data_collection\":\"deny\""); assertContains(got, "max_price")
        status = 404
        assertFailsWith<ModelException> { OpenRouter(Keys("k"), "m", base).generate("s", "u") }
        assertFalse("max_price" in got, "the second try takes any price"); assertContains(got, "\"zdr\":true")
    }

    @Test fun `a recording goes only to those that keep nothing`() = runBlocking {
        answer = """{"text":"hi there","usage":{"seconds":1}}"""
        assertEquals("hi there", OpenRouter(Keys("k"), "m", base).transcribe(byteArrayOf(1, 2, 3)))
        assertContains(got, "\"data\":\"AQID\""); assertContains(got, "\"zdr\":true"); assertContains(got, "voxtral")
        status = 502; assertFailsWith<ModelException> { OpenRouter(Keys("k"), "m", base).transcribe(byteArrayOf(1)) }; assertContains(got, "nemotron")
    }

    @Test fun `problems are told apart`() = runBlocking {
        val r = OpenRouter(Keys("k"), "m", base)
        suspend fun problem() = assertFailsWith<ModelException> { r.generate("s", "u") }.problem
        for ((code, p) in mapOf(401 to AssistantProblem.KEY_REFUSED, 402 to AssistantProblem.NO_CREDIT, 404 to AssistantProblem.NO_PRIVATE_PROVIDER, 429 to AssistantProblem.BUSY, 500 to AssistantProblem.FAILED)) {
            status = code; answer = "{}"; assertEquals(p, problem(), "$code")
        }
        status = 200; answer = """{"error":{"code":502}}"""; assertEquals(AssistantProblem.FAILED, problem())
        answer = "<html>"; assertEquals(AssistantProblem.FAILED, problem())
        close(); assertEquals(AssistantProblem.OFFLINE, problem())
    }
}
