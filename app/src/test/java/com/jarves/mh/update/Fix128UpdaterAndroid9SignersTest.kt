package com.jarves.mh.update

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.Signature
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * FIX128 (RV-ARCHH SHOULD-5): on Android 9 (API 28) an update archive read with GET_SIGNING_CERTIFICATES can come back
 * with no signingInfo; the real [AppUpdater.signersOf] (the reader verifyApk uses) then asks again with GET_SIGNATURES
 * and the update is checked against those certificates instead of being refused as a signature mismatch. From API 30
 * there is no fallback. Runs under Robolectric sdk 28 with real PackageInfo / Signature objects and the real
 * [AppUpdater.apkRefusal]. New API: red on c0cf1dec by construction (removed from the redfix128 step).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [28])
class Fix128UpdaterAndroid9SignersTest {
    @Suppress("DEPRECATION")
    private fun withSignatures(vararg hex: String) = PackageInfo().apply { signatures = hex.map { Signature(it) }.toTypedArray() }

    @Test
    fun onAndroid9AnArchiveWithoutSigningInfoIsReadAgainWithGetSignatures() {
        val asked = mutableListOf<Int>()
        val archive = PackageInfo() // signingInfo null: what Android 9's archive parser can return
        assertNull(archive.signingInfo)
        val signers = AppUpdater.signersOf(28, archive) { flags -> asked += flags; withSignatures("0a0b0c") }
        @Suppress("DEPRECATION")
        assertEquals(listOf(PackageManager.GET_SIGNATURES), asked)
        assertEquals(listOf(Signature("0a0b0c")), signers)

        val same = AppUpdater.signersOf(28, PackageInfo()) { withSignatures("0a0b0c") }.map { it.toCharsString() }.toSet()
        assertNull(
            "same certificate on Android 9: the update is not refused",
            AppUpdater.apkRefusal("p", "p", 16, 16, 15, signers.map { it.toCharsString() }.toSet(), same),
        )
    }

    @Test
    fun fromApi30AnEmptySigningInfoStillRefusesTheUpdate() {
        var asked = false
        val signers = AppUpdater.signersOf(30, PackageInfo()) { asked = true; withSignatures("0a0b0c") }
        assertTrue("no fallback read from API 30", !asked)
        assertTrue(signers.isEmpty())
        assertEquals(
            com.jarves.mh.R.string.rt_update_signature_mismatch,
            AppUpdater.apkRefusal("p", "p", 16, 16, 15, emptySet(), setOf("x")),
        )
    }
}
