package com.opentune.data.ma

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/** Music Assistant answered and turned the credentials down: a wrong password, a used-up code or a bad token. */
class MaRefusedException(message: String) : IOException(message)

/** The address answered, but not as a Music Assistant server. */
class NotMusicAssistantException(message: String = "That isn't a Music Assistant server") : IOException(message)

/** What was typed can't be made into a server address. */
class BadAddressException : IOException("That doesn't look like a server address")

/** How someone is signing in, which changes what a refusal means. */
enum class SignInMethod { Password, Code, Token }

/**
 * Why connecting or signing in failed, in words for someone who has never seen a stack trace.
 * Shared by the phone's welcome screen and connect dialog.
 */
enum class SignInProblem {
    WrongCredentials, Unreachable, NoSecureConnection, NotMusicAssistant, BadAddress, Other;

    companion object {
        /** The most telling problem in [error]; with two addresses tried, a refusal or a wrong server beats "didn't answer". */
        fun of(error: Throwable): SignInProblem = leaves(error).map(::single).minByOrNull { RANK.indexOf(it) } ?: Other

        /** A plain sentence for [error], made while signing in with [method]. */
        fun explain(error: Throwable, method: SignInMethod): String = when (of(error)) {
            WrongCredentials -> when (method) {
                SignInMethod.Password -> "Wrong user name or password. Check both and try again."
                SignInMethod.Code -> "That join code didn't work. A code works once and expires, so ask for a new one."
                SignInMethod.Token -> "Music Assistant didn't accept that token. Copy it again from your profile in Music Assistant."
            }
            Unreachable -> "Can't reach that address. Check it's typed right and that this device is on the same network as the server (or its VPN)."
            NoSecureConnection -> "Can't make a secure connection to that address. If your server uses plain http, type http:// in front of it."
            NotMusicAssistant -> "That address answered, but it isn't a Music Assistant server. Check the address and the port (usually 8095)."
            BadAddress -> "That doesn't look like a server address. It's usually like http://192.168.1.10:8095."
            Other -> leaves(error).firstNotNullOfOrNull { e -> e.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() } }
                ?.take(200) ?: "Couldn't connect. Try again."
        }

        private val RANK = listOf(WrongCredentials, NotMusicAssistant, BadAddress, Other, NoSecureConnection, Unreachable)

        /** The failures themselves: what each address gave when several were tried, else the error itself. */
        private fun leaves(error: Throwable): List<Throwable> =
            error.suppressed.takeIf { it.isNotEmpty() }?.flatMap(::leaves) ?: listOf(error)

        private fun single(error: Throwable): SignInProblem {
            var e: Throwable? = error
            var depth = 0
            while (e != null && depth++ < 8) {
                when (e) {
                    is MaRefusedException -> return WrongCredentials
                    is NotMusicAssistantException -> return NotMusicAssistant
                    is BadAddressException -> return BadAddress
                    is SSLException -> return NoSecureConnection
                    is UnknownHostException, is SocketException, is InterruptedIOException -> return Unreachable
                }
                e = e.cause
            }
            return Other
        }
    }
}
