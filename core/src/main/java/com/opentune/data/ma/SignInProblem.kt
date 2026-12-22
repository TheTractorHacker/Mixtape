package com.opentune.data.ma

import java.io.IOException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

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
    WrongCredentials, Unreachable, UntrustedCertificate, PlainServer, NoSecureConnection, NotMusicAssistant, BadAddress, Other;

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
            // Never suggests http here: the server's identity failed to check out, and someone may be in the middle.
            UntrustedCertificate -> "Couldn't verify that server's certificate, so nothing was sent. Someone may be intercepting the connection. " +
                "Don't sign in on this network unless you know why."
            PlainServer -> "That address doesn't use https. If it's your server at home, type http:// in front of it."
            NoSecureConnection -> "Can't make a secure connection to that address. Check the address and port, then try again."
            NotMusicAssistant -> "That address answered, but it isn't a Music Assistant server. Check the address and the port (usually 8095)."
            BadAddress -> "That doesn't look like a server address. It's usually like http://192.168.1.10:8095."
            Other -> leaves(error).firstNotNullOfOrNull { e -> e.message?.lineSequence()?.firstOrNull()?.takeIf { it.isNotBlank() } }
                ?.take(200) ?: "Couldn't connect. Try again."
        }

        private val RANK = listOf(UntrustedCertificate, WrongCredentials, NotMusicAssistant, BadAddress, Other, PlainServer, NoSecureConnection, Unreachable)

        /** The failures themselves: what each address gave when several were tried, else the error itself. */
        private fun leaves(error: Throwable): List<Throwable> =
            error.suppressed.takeIf { it.isNotEmpty() }?.flatMap(::leaves) ?: listOf(error)

        /** Why https failed: a certificate that doesn't check out, a server that only speaks http, or something else. */
        private fun secure(error: SSLException): SignInProblem {
            val chain = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
            if (chain.any { it is SSLPeerUnverifiedException || it is CertificateException || it is CertPathValidatorException }) return UntrustedCertificate
            // What the TLS libraries say when the other end answered in plain text.
            val plain = listOf("unable to parse tls packet header", "unrecognized ssl message", "plaintext connection", "wrong_version_number", "wrong version number")
            return if (chain.any { e -> plain.any { e.message.orEmpty().lowercase().contains(it) } }) PlainServer else NoSecureConnection
        }

        private fun single(error: Throwable): SignInProblem {
            var e: Throwable? = error
            var depth = 0
            while (e != null && depth++ < 8) {
                when (e) {
                    is MaRefusedException -> return WrongCredentials
                    is NotMusicAssistantException -> return NotMusicAssistant
                    is BadAddressException -> return BadAddress
                    is SSLException -> return secure(e)
                    is UnknownHostException, is SocketException, is InterruptedIOException -> return Unreachable
                }
                e = e.cause
            }
            return Other
        }
    }
}
