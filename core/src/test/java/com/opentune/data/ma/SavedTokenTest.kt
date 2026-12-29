package com.opentune.data.ma

import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which servers a token is sent to, against two stand-ins on this machine. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class SavedTokenTest {
    private class Fake(var id: String, private val accepts: Boolean = true) {
        /** The Authorization header of every command received. */
        val sent: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val url = "http://127.0.0.1:${server.localPort}"

        init {
            thread(isDaemon = true) {
                while (!server.isClosed) runCatching { server.accept().use(::answer) }
            }
        }

        private fun answer(socket: Socket) {
            val input = socket.getInputStream().buffered()
            fun line() = generateSequence { input.read().takeIf { it >= 0 && it != '\n'.code } }
                .map { it.toChar() }.joinToString("").trimEnd('\r')
            val path = line().split(' ').getOrNull(1) ?: return
            val headers = generateSequence { line().takeIf { it.isNotEmpty() } }
                .associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
            repeat(headers["content-length"]?.toInt() ?: 0) { input.read() }
            val api = path == "/api"
            if (api) sent += headers["authorization"].orEmpty()
            val body = if (api) "[]" else """{"server_id":"$id","schema_version":28}"""
            val status = if (api && !accepts) "401 Unauthorized" else "200 OK"
            socket.getOutputStream().write(
                "HTTP/1.1 $status\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
            )
        }

        fun stop() = server.close()
    }

    private val fakes = mutableListOf<Fake>()
    private fun fake(id: String, accepts: Boolean = true) = Fake(id, accepts).also { fakes += it }

    @After fun stop() { MusicAssistant.disconnect(); fakes.forEach { it.stop() } }

    @Test fun theSavedTokenGoesOnlyToTheSavedServer() = runBlocking {
        MusicAssistant.disconnect()
        val home = fake("home")
        MusicAssistant.connect(home.url, "secret").getOrThrow()
        val other = fake("other")
        assertTrue(MusicAssistant.connect(other.url, "secret").isFailure)
        assertTrue(other.sent.isEmpty())
        // The same server at a new address gets it.
        val moved = fake("home")
        assertEquals(moved.url, MusicAssistant.connect(moved.url, "secret").getOrThrow().url)
        // A token typed in for another server is used as before.
        MusicAssistant.connect(other.url, "its-own").getOrThrow()
        assertEquals(listOf("Bearer its-own"), other.sent.toList())
    }

    @Test fun anotherMachineAtThePlainHttpAddressGetsNoToken() = runBlocking {
        MusicAssistant.disconnect()
        val home = fake("home")
        MusicAssistant.connect(home.url, "secret").getOrThrow()
        home.sent.clear()
        // The phone joins another network, where the same address is someone else.
        home.id = "stranger"
        MusicAssistant.reselectSoon()
        assertTrue(runCatching { MusicAssistant.command("players/all") }.isFailure)
        assertTrue(runCatching { SendspinSession(home.url, "secret", "id", "name", NoListener).connect() }.isFailure)
        assertTrue(home.sent.isEmpty())
        // A socket asks again even straight after a check passed.
        home.id = "home"
        MusicAssistant.command("players/all")
        home.sent.clear()
        home.id = "stranger"
        assertTrue(runCatching { MusicAssistant.requireSameServer(home.url, fresh = true) }.isFailure)
        // The earlier pass is forgotten with it: an ordinary command sends nothing either.
        assertTrue(runCatching { MusicAssistant.command("players/all") }.isFailure)
        assertTrue(home.sent.isEmpty())
        // Home again.
        home.id = "home"
        MusicAssistant.command("players/all")
        assertEquals(listOf("Bearer secret"), home.sent.toList())
    }

    private object NoListener : SendspinSession.Listener {
        override fun onStreamStart(codec: String, sampleRate: Int, channels: Int, bitDepth: Int) = Unit
        override fun onStreamEnd() = Unit
        override fun onStreamClear() = Unit
        override fun onAudio(pcm: ByteArray) = Unit
        override fun onClosed(reason: String) = Unit
    }

    @Test fun aSecondAddressForAnotherServerGetsNoToken() = runBlocking {
        MusicAssistant.disconnect()
        val first = fake("home", accepts = false)
        val second = fake("other")
        assertTrue(MusicAssistant.connect(first.url, "secret", second.url).isFailure)
        assertTrue(second.sent.isEmpty())
    }
}
