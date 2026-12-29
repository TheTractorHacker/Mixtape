package com.opentune.data.ma

import com.opentune.data.DebugLog as Log
import com.opentune.data.Http
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * This device as a Music Assistant player, over the Sendspin protocol through
 * the server's authenticated `/sendspin` proxy (the same port as the API).
 *
 * Music Assistant has no command that returns a track's URL: a stream exists
 * only once a track is queued on a player. So the app registers itself as a
 * player here, asks Music Assistant to play a track on it, and receives the
 * audio as PCM over the socket. Only the unencrypted base protocol is used,
 * which the server accepts through its authenticated proxy.
 *
 * One session, one socket. [Listener] gets the messages the playback code
 * needs: a stream starting, ending, and the audio itself.
 */
class SendspinSession(
    private val base: String,
    private val token: String,
    val clientId: String,
    val name: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onStreamStart(codec: String, sampleRate: Int, channels: Int, bitDepth: Int)
        fun onStreamEnd()
        /** The server dropped what it had sent and not yet played (a seek): buffered audio goes, the stream stays open. */
        fun onStreamClear()
        fun onAudio(pcm: ByteArray)
        fun onClosed(reason: String)
    }

    private var socket: WebSocket? = null
    @Volatile var closed = false
        private set

    /** Opens the socket and says hello. Returns once Music Assistant has answered with its own hello. */
    fun connect() {
        val ready = CountDownLatch(1)
        var failure: Throwable? = null
        MusicAssistant.requireSameServer(base, fresh = true)
        val request = Request.Builder().url("$base/sendspin").build()
        socket = Http.client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(buildJsonObject { put("type", "auth"); put("token", token); put("client_id", clientId) }.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val msg = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val payload = msg["payload"] as? JsonObject
                when (msg["type"].str()) {
                    "auth_ok" -> sendHello(webSocket)
                    "server/hello" -> { sendState(webSocket); ready.countDown() }
                    "stream/start" -> payload?.get("player")?.let { p ->
                        val o = p.jsonObject
                        listener.onStreamStart(o["codec"].str().orEmpty(), o["sample_rate"].int() ?: 44100, o["channels"].int() ?: 2, o["bit_depth"].int() ?: 16)
                    }
                    "stream/end" -> listener.onStreamEnd()
                    "stream/clear" -> listener.onStreamClear()
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // [0] type (0x04 audio), [1..8] server timestamp (µs), [9..] audio.
                if (bytes.size > 9 && bytes[0] == 0x04.toByte()) listener.onAudio(bytes.substring(9).toByteArray())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed = true; listener.onClosed("closed $code"); ready.countDown() }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                failure = t; closed = true; Log.w(TAG, "socket failed: ${t.javaClass.simpleName}"); listener.onClosed("failed"); ready.countDown()
            }
        })
        if (!ready.await(CONNECT_SECONDS, TimeUnit.SECONDS) || closed) {
            close()
            throw IOException("Couldn't register with Music Assistant" + (failure?.message?.let { ": $it" } ?: ""))
        }
    }

    fun close() {
        closed = true
        runCatching { socket?.send(buildJsonObject { put("type", "client/goodbye"); put("payload", buildJsonObject { put("reason", "shutdown") }) }.toString()) }
        runCatching { socket?.close(1000, null) }
        socket = null
    }

    private fun sendHello(ws: WebSocket) {
        val hello = buildJsonObject {
            put("type", "client/hello")
            put("payload", buildJsonObject {
                put("client_id", clientId)
                put("name", name)
                put("version", 1)
                put("supported_roles", JsonArray(listOf("player@v1", "controller@v1", "metadata@v1").map(::JsonPrimitive)))
                put("player@v1_support", buildJsonObject {
                    put("supported_formats", JsonArray(listOf(buildJsonObject {
                        put("codec", "pcm"); put("channels", 2); put("sample_rate", 44100); put("bit_depth", 16)
                    })))
                    put("buffer_capacity", BUFFER_BYTES)
                    put("supported_commands", JsonArray(listOf("volume", "mute").map(::JsonPrimitive)))
                })
            })
        }
        ws.send(hello.toString())
    }

    private fun sendState(ws: WebSocket) {
        ws.send(buildJsonObject {
            put("type", "client/state")
            put("payload", buildJsonObject {
                put("available", true)
                put("player", buildJsonObject {
                    put("volume", 100); put("muted", false)
                    put("output_delay_ms", 0); put("required_lead_time_ms", 0); put("min_buffer_ms", 0)
                })
            })
        }.toString())
    }

    private fun kotlinx.serialization.json.JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun kotlinx.serialization.json.JsonElement?.int(): Int? = (this as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private companion object {
        const val TAG = "Sendspin"
        const val CONNECT_SECONDS = 15L
        const val BUFFER_BYTES = 2_000_000
    }
}
