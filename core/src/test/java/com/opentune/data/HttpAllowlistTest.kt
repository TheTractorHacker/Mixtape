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
