package com.opentune.data

import java.io.IOException
import okhttp3.Request
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class HttpAllowlistTest {
    @Test fun otherHostsAreRefusedBeforeAnyConnection() {
        for (url in listOf("https://www.youtube.com/", "http://10.0.0.99:8095/", "https://api.spotify.com/v1")) {
            try {
                Http.client.newCall(Request.Builder().url(url).build()).execute().close()
                fail("$url was not blocked")
            } catch (e: IOException) {
                assertTrue(e.message, e.message!!.startsWith("Blocked:"))
            }
        }
    }
}

class HttpRedirectTest {
    /** One-shot HTTP server on a socket: answers a single request with [reply] and returns its request headers. */
    private fun serve(reply: (port: Int) -> String): Pair<java.net.ServerSocket, java.util.concurrent.Future<String>> {
        val socket = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val seen = java.util.concurrent.Executors.newSingleThreadExecutor().submit<String> {
            socket.accept().use { c ->
                val head = StringBuilder()
                val input = c.getInputStream().bufferedReader()
                while (true) { val line = input.readLine() ?: break; if (line.isEmpty()) break; head.appendLine(line) }
                c.getOutputStream().write(reply(socket.localPort).toByteArray()); c.getOutputStream().flush()
                head.toString()
            }
        }
        return socket to seen
    }

    @org.junit.Test fun credentialsAreDroppedWhenARedirectChangesOrigin() {
        val (target, targetSeen) = serve { "HTTP/1.1 200 OK\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }
        val (front, _) = serve { "HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:${target.localPort}/x\r\nContent-Length: 0\r\nConnection: close\r\n\r\n" }
        try {
            // Same host, different ports: an allowed host, but a different origin.
            Http.allowedHosts = { setOf("127.0.0.1") }
            Http.client.newCall(Request.Builder().url("http://127.0.0.1:${front.localPort}/").header("Authorization", "Bearer secret").build()).execute().close()
            val head = targetSeen.get(5, java.util.concurrent.TimeUnit.SECONDS)
            org.junit.Assert.assertTrue(head, !head.contains("Authorization", ignoreCase = true))
        } finally { front.close(); target.close() }
    }
}

class HttpLanTest {
    @org.junit.Test fun onlyPrivateAddressLiteralsCountAsLocal() {
        for (ok in listOf("10.0.0.4", "192.168.1.20", "172.16.5.5", "172.31.0.1", "[fd12::1]", "fc00::5"))
            org.junit.Assert.assertTrue(ok, Http.isPrivateAddress(ok))
        for (no in listOf("8.8.8.8", "172.32.0.1", "172.15.0.1", "example.com", "evil.10.0.0.4", "192.169.0.1", "127.0.0.1", "[::1]", "169.254.169.254", "fe80::1", "fcm.example.com", "fd.evil.com", "fe80.example.com", "10.0.0.300"))
            org.junit.Assert.assertFalse(no, Http.isPrivateAddress(no))
    }

    @org.junit.Test fun aLanMarkedRequestMayReachAPrivateAddressButNotTheInternet() {
        Http.allowedHosts = { emptySet() }
        val blocked = runCatching { Http.client.newCall(Request.Builder().url("http://8.8.8.8/").header(Http.LAN_HEADER, "1").build()).execute().close() }.exceptionOrNull()
        org.junit.Assert.assertTrue(blocked?.message, blocked?.message?.startsWith("Blocked:") == true)
        // Loopback is the phone itself, never a speaker.
        val loop = runCatching { Http.client.newCall(Request.Builder().url("http://127.0.0.1:1/").header(Http.LAN_HEADER, "1").build()).execute().close() }.exceptionOrNull()
        org.junit.Assert.assertTrue(loop?.message, loop?.message?.startsWith("Blocked:") == true)
        // A private address is let through the check (and then simply fails to connect here).
        val lan = runCatching { Http.client.newBuilder().connectTimeout(1, java.util.concurrent.TimeUnit.SECONDS).build().newCall(Request.Builder().url("http://10.255.255.1:1/").header(Http.LAN_HEADER, "1").build()).execute().close() }.exceptionOrNull()
        org.junit.Assert.assertFalse(lan?.message, lan?.message?.startsWith("Blocked:") == true)
    }
}

class HttpRequestHostTest {
    @org.junit.Test fun aRequestMayNameOneListedOutsideHostAndNoOther() {
        Http.allowedHosts = { emptySet() }
        fun blocked(url: String, allow: String?): Boolean {
            val b = Request.Builder().url(url).apply { if (allow != null) header(Http.ALLOW_HEADER, allow) }.build()
            val e = runCatching { Http.client.newBuilder().connectTimeout(1, java.util.concurrent.TimeUnit.SECONDS).build().newCall(b).execute().close() }.exceptionOrNull()
            return e?.message?.startsWith("Blocked:") == true
        }
        // No header: refused. A host not on the list: refused even when named. (The listed host going through isn't
        // tried here: that would be a real connection to the outside from the test run.)
        org.junit.Assert.assertTrue(blocked("https://amp.shazam.com/x", null))
        org.junit.Assert.assertTrue(blocked("https://evil.example/x", "evil.example"))
        org.junit.Assert.assertTrue(blocked("https://api.spotify.com/x", "amp.shazam.com"))
    }
}
