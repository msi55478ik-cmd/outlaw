package com.jarves.mh.ui.firstrun

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Round 2 (critic CRITIC_ONB_R1 M2): the Ubuntu error shows one plain sentence per cause, never the runtime's raw words.
 * These are the raw messages the install can end on (java.io / OkHttp / the runtime's own sentences).
 */
class FirstRunV3ErrorsTest {
    private val mb = 1_048_576L
    private val en = StartupErrorTexts(
        noSpaceFormat = "Not enough free storage: %1\$d MB needed, %2\$d MB free. Free up some space, then try again.",
        corruptFormats = listOf("The %1\$s package failed its integrity check", "%1\$s could not be verified"),
        network = setOf("The connection dropped during the download. Tap Retry: it picks up where it stopped."),
        friendly = setOf("Android interrupted Linux setup. Outlaw will repair it when you try again."),
    )
    private val fr = StartupErrorTexts(
        noSpaceFormat = "Pas assez de stockage libre\u00A0: il faut %1\$d Mo, il en reste %2\$d Mo. Libère de la place, puis réessaie.",
    )

    private fun kind(raw: String?, offline: Boolean = false, texts: StartupErrorTexts = en) = StartupErrors.classify(raw, offline, texts).kind

    @Test fun offlineWinsWhateverTheText() {
        assertEquals(StartupErrorKind.OFFLINE, kind("java.net.UnknownHostException: Unable to resolve host", offline = true))
        assertEquals(StartupErrorKind.OFFLINE, kind(null, offline = true))
    }

    @Test fun noSpaceCarriesTheMeasuredSizesWhenTheRuntimeWroteThem() {
        val info = StartupErrors.classify("Not enough free storage: 410 MB needed, 120 MB free. Free up some space, then try again.", false, en)
        assertEquals(StartupErrorInfo(StartupErrorKind.NO_SPACE, 410 * mb, 120 * mb), info)
        val infoFr = StartupErrors.classify("Pas assez de stockage libre\u00A0: il faut 1200 Mo, il en reste 35 Mo. Libère de la place, puis réessaie.", false, fr)
        assertEquals(StartupErrorInfo(StartupErrorKind.NO_SPACE, 1200 * mb, 35 * mb), infoFr)
    }

    @Test fun rawNoSpaceIsNoSpaceWithoutSizes() {
        assertEquals(StartupErrorInfo(StartupErrorKind.NO_SPACE), StartupErrors.classify("java.io.IOException: write failed: ENOSPC (No space left on device)", false, en))
    }

    @Test fun droppedOrSlowConnectionIsNetwork() {
        listOf(
            "Read timed out",
            "java.net.SocketException: Connection reset",
            "javax.net.ssl.SSLException: Read error: ssl=0x7b: I/O error during system call, Connection reset by peer",
            "java.net.SocketTimeoutException: timeout",
            "unexpected end of stream on https://cdimage.ubuntu.com/...",
            "connect failed: ENETUNREACH (Network is unreachable)",
            "The connection dropped during the download. Tap Retry: it picks up where it stopped.",
        ).forEach { assertEquals(it, StartupErrorKind.NETWORK, kind(it)) }
    }

    @Test fun anAnsweringButFailingOrRefusingServerIsServer() {
        listOf("Server returned HTTP 503", "HTTP 404 Not Found", "Failed to connect to cdimage.ubuntu.com/91.189.88.1:443", "Connection refused").forEach {
            assertEquals(it, StartupErrorKind.SERVER, kind(it))
        }
    }

    @Test fun aDamagedDownloadIsCorrupt() {
        listOf(
            "SHA-256 mismatch for ubuntu-base-24.04-arm64.tar.gz",
            "java.util.zip.ZipException: Not in GZIP format",
            "Unexpected end of ZLIB input stream",
            "The ubuntu package failed its integrity check",
            "ubuntu-base could not be verified",
        ).forEach { assertEquals(it, StartupErrorKind.CORRUPT, kind(it)) }
    }

    @Test fun aSentenceAlreadyWrittenForPeopleIsShownAsIs() {
        assertEquals(StartupErrorKind.FRIENDLY, kind("Android interrupted Linux setup. Outlaw will repair it when you try again."))
    }

    @Test fun anythingElseIsOther() {
        listOf("java.lang.NullPointerException", "proot: not found", "", "   ").forEach { assertEquals(it, StartupErrorKind.OTHER, kind(it)) }
        assertEquals(StartupErrorKind.OTHER, kind(null))
    }

    /** R2-S2: a refused certificate is a phone clock or a Wi-Fi login page, not a dropped connection; retrying would loop. */
    @Test fun aRefusedCertificateIsCertificateNotNetwork() {
        listOf(
            "javax.net.ssl.SSLHandshakeException: Chain validation failed",
            "javax.net.ssl.SSLHandshakeException: java.security.cert.CertPathValidatorException: Trust anchor for certification path not found.",
            "java.security.cert.CertificateExpiredException: Certificate expired at Sat Oct 24 2026",
            "javax.net.ssl.SSLPeerUnverifiedException: Hostname cdimage.ubuntu.com not verified",
        ).forEach { assertEquals(it, StartupErrorKind.CERTIFICATE, kind(it)) }
    }

    /** R2-S2: a timeout or socket error that is not about the connection itself must not promise « ça reprend ». */
    @Test fun aBareTimeoutOrSocketWordIsNotNetwork() {
        listOf("proot: timeout waiting for child", "dpkg: socket file left behind", "Task timeout exceeded").forEach {
            assertEquals(it, StartupErrorKind.OTHER, kind(it))
        }
    }

    /** R2-S2: the runtime's own people sentences (incomplete setup, wrong CPU) are already plain; show them as they are. */
    @Test fun moreRuntimeSentencesAreFriendly() {
        val t = en.copy(friendly = setOf("Core runtime setup is incomplete. Reopen Outlaw to repair it."))
        assertEquals(StartupErrorKind.FRIENDLY, kind("Core runtime setup is incomplete. Reopen Outlaw to repair it.", texts = t))
    }
}
