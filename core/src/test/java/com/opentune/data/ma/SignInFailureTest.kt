package com.opentune.data.ma

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Signing in against stand-ins on this machine: each way it can fail is told apart. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SignInFailureTest {
    /** Answers `/info` with [info] and every `/api` command with [api] (status line, body). */
    private class Fake(private val info: String, private val api: (String) -> Pair<String, String>) {
        val bodies: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}"

        init {
            thread(isDaemon = true) { while (!server.isClosed) runCatching { server.accept().use(::answer) } }
        }

        private fun answer(socket: Socket) {
            val input = socket.getInputStream().buffered()
            fun line() = generateSequence { input.read().takeIf { it >= 0 && it != '\n'.code } }
                .map { it.toChar() }.joinToString("").trimEnd('\r')
            val path = line().split(' ').getOrNull(1) ?: return
            val headers = generateSequence { line().takeIf { it.isNotEmpty() } }
                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            val body = ByteArray(headers["content-length"]?.toInt() ?: 0).also { b -> b.indices.forEach { b[it] = input.read().toByte() } }.decodeToString()
            val (status, text) = if (path == "/api") { bodies += body; api(body) } else "200 OK" to info
            socket.getOutputStream().write("HTTP/1.1 $status\r\nContent-Length: ${text.length}\r\nConnection: close\r\n\r\n$text".toByteArray())
        }

        fun stop() = server.close()
    }

    private val fakes = mutableListOf<Fake>()
    private fun fake(info: String = MA, api: (String) -> Pair<String, String>) = Fake(info, api).also { fakes += it }

    @After fun stop() { MusicAssistant.disconnect(); fakes.forEach { it.stop() } }

    private fun problem(r: Result<*>) = SignInProblem.of(r.exceptionOrNull()!!)

    @Test fun aWrongPasswordIsSaidSo() = runBlocking {
        val unauthorized = fake { "401 Unauthorized" to "{}" }
        assertEquals(SignInProblem.WrongCredentials, problem(MusicAssistant.signIn(unauthorized.url, "mum", "wrong")))
        val turnedDown = fake { "200 OK" to """{"success":false,"error":"Invalid username or password"}""" }
        assertEquals(SignInProblem.WrongCredentials, problem(MusicAssistant.signIn(turnedDown.url, "mum", "wrong")))
        assertNull(MusicAssistant.server.value)
    }

    @Test fun aUsedCodeIsSaidSo() = runBlocking {
        val server = fake { "200 OK" to """{"success":false}""" }
        val r = MusicAssistant.signInWithCode(server.url, "ABC123")
        assertEquals(SignInProblem.WrongCredentials, problem(r))
        assertTrue("code" in SignInProblem.explain(r.exceptionOrNull()!!, SignInMethod.Code))
    }

    @Test fun somethingElseAtTheAddressIsNotMusicAssistant() = runBlocking {
        val router = fake(info = "<html>Router login</html>") { "200 OK" to "{}" }
        assertEquals(SignInProblem.NotMusicAssistant, problem(MusicAssistant.signIn(router.url, "mum", "secret")))
        // The password never went to it.
        assertTrue(router.bodies.isEmpty())
        val otherJson = fake(info = """{"hello":"world"}""") { "200 OK" to "{}" }
        assertEquals(SignInProblem.NotMusicAssistant, problem(MusicAssistant.connect(otherJson.url, "token")))
    }

    @Test fun nothingListeningIsUnreachable() = runBlocking {
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        assertEquals(SignInProblem.Unreachable, problem(MusicAssistant.signIn("http://127.0.0.1:$port", "mum", "secret")))
    }

    @Test fun aBadAddressIsSaidSo() = runBlocking {
        assertEquals(SignInProblem.BadAddress, problem(MusicAssistant.signIn("   ", "mum", "secret")))
        assertEquals(SignInProblem.BadAddress, problem(MusicAssistant.connect("", "token")))
    }

    @Test fun aGoodPasswordConnectsAndTheAddressIsRemembered() = runBlocking {
        val server = fake { body ->
            when {
                "auth/login" in body -> "200 OK" to """{"success":true,"access_token":"short"}"""
                "auth/token/create" in body -> "200 OK" to "\"long\""
                else -> "200 OK" to "[]"
            }
        }
        val s = MusicAssistant.signIn(server.url, "mum", "right").getOrThrow()
        assertEquals("long", s.token)
        assertEquals(server.url, MusicAssistant.lastAddress())
    }

    private companion object {
        const val MA = """{"server_id":"home","schema_version":28}"""
    }
}
