package com.jarves.mh.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.BuildConfig
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * ARCH-8 (+ ARCH-9): the only road every user takes to FINAL is pinned. Real [AppUpdater] check/download over a local
 * fake connection (no network): older/equal manifest ignored, http refused, a manifest without a full sha256 not offered,
 * 416 on a resumed .part = complete, a 200 answer to a Range restarts at byte 0, a checksum mismatch deletes the .part,
 * a file that is not an APK is refused, and the package/version/signer rule refuses each wrong case.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ArchHAppUpdaterTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val opened = mutableListOf<FakeConnection>()

    class FakeConnection(url: URL, private val code: Int, private val body: ByteArray) : HttpURLConnection(url) {
        override fun getResponseCode(): Int = code
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun getContentLengthLong(): Long = body.size.toLong()
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
        val range: String? get() = getRequestProperty("Range")
    }

    private fun updater(answer: (URL) -> Pair<Int, ByteArray>, manifest: String = "https://outlaw.example/app/update.json") =
        AppUpdater(context, manifest, open = { url -> answer(url).let { (c, b) -> FakeConnection(url, c, b).also { opened += it } } }, retryPauseMillis = 0)

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private val apkBytes = ByteArray(4096) { (it % 251).toByte() }
    private val dir get() = File(context.filesDir, "updates")
    private val part get() = File(dir, "outlaw-${BuildConfig.APP_VARIANT}.apk.part")
    private val target get() = File(dir, "outlaw-${BuildConfig.APP_VARIANT}.apk")
    private fun msg(id: Int) = AppStrings.get(context, id)

    private fun manifest(vc: Long, url: String = "https://outlaw.example/files/o.apk", sha: String = sha(apkBytes)) =
        """{"versionCode":$vc,"versionName":"x","artifacts":{"${BuildConfig.APP_VARIANT}":{"url":"$url","sha256":"$sha","sizeBytes":${apkBytes.size}}}}""".toByteArray()

    @Before
    fun clean() {
        dir.deleteRecursively()
    }

    @Test
    fun checkOffersOnlyANewerHttpsUpdateWithAFullSha256() {
        val vc = BuildConfig.VERSION_CODE.toLong()
        assertNull(updater({ 200 to manifest(vc) }).check())
        assertNull(updater({ 200 to manifest(vc - 1) }).check())
        assertNull(updater({ 200 to manifest(vc + 1, url = "http://outlaw.example/o.apk") }).check())
        assertNull("ARCH-9: no checksum, no update", updater({ 200 to manifest(vc + 1, sha = "") }).check())
        assertNull(updater({ 200 to manifest(vc + 1, sha = "abc") }).check())
        assertNull(updater({ 500 to ByteArray(0) }).check())
        val before = opened.size
        assertNull(updater({ 200 to manifest(vc + 1) }, manifest = "http://outlaw.example/app/update.json").check())
        assertEquals("an http manifest is never fetched", before, opened.size)
        val info = updater({ 200 to manifest(vc + 1) }).check()
        assertNotNull(info)
        assertEquals(vc + 1, info!!.versionCode)
        assertEquals(sha(apkBytes), info.sha256)
    }

    private fun info(sha: String = sha(apkBytes)) =
        AppUpdateInfo(BuildConfig.VERSION_CODE + 1L, "x", "https://outlaw.example/files/o.apk", sha, apkBytes.size.toLong(), "")

    private fun downloadExpectingError(u: AppUpdater, i: AppUpdateInfo): String {
        try {
            u.download(i) { _, _ -> }
        } catch (e: IllegalStateException) {
            return e.message.orEmpty()
        }
        fail("download must refuse a file that is not a real signed APK")
        return ""
    }

    @Test
    fun resumeRulesChecksumAndApkRefusal() {
        val i = info()
        // A complete .part of this very version: the server answers 416 to the Range, the checksum decides.
        dir.mkdirs()
        part.writeBytes(apkBytes)
        File(dir, "${part.name}.version").writeText("${i.versionCode}:${i.sha256}")
        assertEquals(msg(R.string.rt_update_invalid_apk), downloadExpectingError(updater({ 416 to ByteArray(0) }), i))
        assertEquals("bytes=${apkBytes.size}-", opened.last().range)
        // A9 (2.1): a complete download that is not a valid APK is deleted, never kept for a next attempt.
        assertFalse("an invalid APK leaves no .part", part.exists())
        assertFalse(target.exists())
        // A stale partial whose server ignores the Range (200): the file restarts at byte 0, never appended.
        part.writeBytes(byteArrayOf(9, 9, 9))
        assertEquals(msg(R.string.rt_update_invalid_apk), downloadExpectingError(updater({ 200 to apkBytes }), i))
        assertEquals("bytes=3-", opened.last().range)
        // Restarted at byte 0, never appended: an appended file would fail the checksum (a different error); the APK
        // refusal proves its bytes were exactly the server's. A9: the invalid file is then deleted.
        assertFalse(part.exists())
        // A checksum mismatch deletes the .part.
        part.delete()
        val bad = info(sha = sha(byteArrayOf(1)))
        assertEquals(msg(R.string.rt_update_checksum_failed), downloadExpectingError(updater({ 200 to apkBytes }), bad))
        assertFalse(part.exists())
        assertFalse(target.exists())
        // An HTTP error is a download failure, not an install.
        assertTrue(downloadExpectingError(updater({ 404 to ByteArray(0) }), i).isNotBlank())
        assertFalse(target.exists())
    }

    @Test
    fun packageVersionAndSignerRule() {
        val signers = setOf("aa")
        fun refusal(pkg: String? = "p", v: Long = 15, expected: Long = 15, current: Long = 14, a: Set<String> = signers, b: Set<String> = signers) =
            AppUpdater.apkRefusal(pkg, "p", v, expected, current, a, b)
        assertNull(refusal())
        assertEquals(R.string.rt_update_package_mismatch, refusal(pkg = "q"))
        assertEquals(R.string.rt_update_package_mismatch, refusal(pkg = null))
        assertEquals(R.string.rt_update_version_mismatch, refusal(v = 16))
        assertEquals(R.string.rt_update_version_mismatch, refusal(v = 14, expected = 14))
        assertEquals(R.string.rt_update_signature_mismatch, refusal(a = setOf("bb")))
        assertEquals(R.string.rt_update_signature_mismatch, refusal(a = emptySet(), b = emptySet()))
        assertEquals(R.string.rt_update_signature_mismatch, refusal(a = setOf("aa", "bb")))
    }
}
