package com.opentune.data.ma

import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sign-in failures in plain words. */
class SignInProblemTest {
    @Test fun eachFailureHasItsKind() {
        assertEquals(SignInProblem.WrongCredentials, SignInProblem.of(MaRefusedException("no")))
        assertEquals(SignInProblem.NotMusicAssistant, SignInProblem.of(NotMusicAssistantException()))
        assertEquals(SignInProblem.BadAddress, SignInProblem.of(BadAddressException()))
        assertEquals(SignInProblem.Unreachable, SignInProblem.of(UnknownHostException("music.home")))
        assertEquals(SignInProblem.Unreachable, SignInProblem.of(ConnectException("Failed to connect")))
        assertEquals(SignInProblem.Unreachable, SignInProblem.of(SocketTimeoutException("timeout")))
        assertEquals(SignInProblem.NoSecureConnection, SignInProblem.of(SSLHandshakeException("bad header")))
        assertEquals(SignInProblem.Other, SignInProblem.of(IOException("The two addresses are different servers")))
    }

    @Test fun aWrappedCauseIsFound() {
        assertEquals(SignInProblem.Unreachable, SignInProblem.of(IOException("wrapped", ConnectException("refused"))))
    }

    @Test fun withTwoAddressesTheMostTellingFailureWins() {
        val both = IOException("a: x\nb: y").apply {
            addSuppressed(ConnectException("away address unreachable"))
            addSuppressed(MaRefusedException("Music Assistant refused the token"))
        }
        assertEquals(SignInProblem.WrongCredentials, SignInProblem.of(both))
    }

    @Test fun aRefusalReadsByHowYouSignedIn() {
        val no = MaRefusedException("Music Assistant refused the token")
        assertTrue(SignInProblem.explain(no, SignInMethod.Password).startsWith("Wrong user name or password"))
        assertTrue("code" in SignInProblem.explain(no, SignInMethod.Code))
        assertTrue("token" in SignInProblem.explain(no, SignInMethod.Token))
    }

    @Test fun messagesAreForPeople() {
        val unreachable = SignInProblem.explain(ConnectException("Failed to connect to /10.1.2.3:8095"), SignInMethod.Password)
        assertTrue(unreachable.startsWith("Can't reach that address"))
        // No raw exception text in the common cases.
        assertFalse("10.1.2.3" in unreachable)
        assertTrue("isn't a Music Assistant server" in SignInProblem.explain(NotMusicAssistantException(), SignInMethod.Password))
        assertFalse("http://" in SignInProblem.explain(SSLHandshakeException("x"), SignInMethod.Password))
        assertTrue("http://" in SignInProblem.explain(javax.net.ssl.SSLException("Unrecognized SSL message, plaintext connection?"), SignInMethod.Password))
        // Anything else keeps its own (already plain) first line.
        assertEquals("The two addresses are different servers", SignInProblem.explain(IOException("The two addresses are different servers\nmore"), SignInMethod.Token))
        assertEquals("Couldn't connect. Try again.", SignInProblem.explain(IOException(), SignInMethod.Token))
    }

    @Test fun aBadCertificateNeverSuggestsHttp() {
        val bad = SSLHandshakeException("chain validation failed").apply { initCause(java.security.cert.CertificateException("untrusted")) }
        assertEquals(SignInProblem.UntrustedCertificate, SignInProblem.of(bad))
        org.junit.Assert.assertFalse(SignInProblem.explain(bad, SignInMethod.Password).contains("http://"))
        assertEquals(SignInProblem.PlainServer, SignInProblem.of(javax.net.ssl.SSLException("Unable to parse TLS packet header")))
    }
}
