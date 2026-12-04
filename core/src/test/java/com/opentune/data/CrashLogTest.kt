package com.opentune.data

import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class CrashLogTest {
    @Test fun unreachableServerIsNotACrash() {
        assertTrue(CrashLog.isNetworkFailure(java.net.ConnectException("failed to connect")))
        assertTrue(CrashLog.isNetworkFailure(RuntimeException("wrapped", java.net.SocketTimeoutException("timeout"))))
        assertFalse(CrashLog.isNetworkFailure(IllegalStateException("a real bug")))
    }
}
