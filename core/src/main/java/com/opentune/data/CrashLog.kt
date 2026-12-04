package com.opentune.data

import android.content.Context
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter

/**
 * The last crash, kept on the phone so "Export diagnostics" can include it:
 * a crash otherwise leaves nothing to read once the app is open again. Only
 * the exception and its stack are written, the same as logcat would show.
 */
object CrashLog {
    private var file: File? = null

    /** Called with the crash text before the app dies; the app uses it to show the crash on screen. */
    @Volatile var onCrash: ((String) -> Unit)? = null

    fun install(context: Context) {
        val f = File(context.filesDir, "last-crash.txt")
        file = f
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // The server being out of reach (phone off the VPN, server down) is an error to show, never a reason to close.
            if (isNetworkFailure(error) && (thread.name != "main" || inCoroutine())) {
                runCatching { android.util.Log.w("Mixtape", "Ignored a network failure that nothing handled", error) }
                return@setDefaultUncaughtExceptionHandler
            }
            runCatching {
                val trace = StringWriter().also { error.printStackTrace(PrintWriter(it)) }.toString()
                f.writeText("${java.util.Date()} on ${thread.name}\n${trace.take(MAX_CHARS)}")
            }
            runCatching { onCrash?.invoke(f.readText()) }
            previous?.uncaughtException(thread, error)
        }
    }

    internal fun isNetworkFailure(error: Throwable): Boolean {
        var e: Throwable? = error
        var depth = 0
        while (e != null && depth++ < 8) {
            if (e is java.io.IOException || e is java.nio.channels.UnresolvedAddressException) return true
            e = e.cause
        }
        return false
    }

    /** True when the exception was handed over by a coroutine (the app's thread is fine) and not thrown from the looper itself. */
    private fun inCoroutine() = Thread.currentThread().stackTrace.any { it.className.startsWith("kotlinx.coroutines") }

    /** The last crash written, or null when there's been none. */
    fun last(): String? = file?.takeIf { it.exists() }?.let { runCatching { it.readText() }.getOrNull() }

    private const val MAX_CHARS = 20_000
}
