package com.jarves.mh.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.BuildConfig
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A9 (2.1 security audit, SHOULD): an update download is bounded — never more than the manifest's declared size (plus a
 * small margin; an absolute ceiling when none is declared) is written, a body that runs past it stops the download, and
 * a file that fails its checks (checksum OR APK verification) leaves no .part behind.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class A9UpdateDownloadBoundsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    class Fake(url: URL, private val body: ByteArray) : HttpURLConnection(url) {
        override fun getResponseCode(): Int = 200
        override fun getInputStream(): InputStream = ByteArrayInputStream(body)
        override fun getContentLengthLong(): Long = -1L
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy(): Boolean = false
    }

    private val dir get() = File(context.filesDir, "updates")
    private val part get() = File(dir, "outlaw-${BuildConfig.APP_VARIANT}.apk.part")
    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun info(sha: String, size: Long) = AppUpdateInfo(
        versionCode = BuildConfig.VERSION_CODE.toLong() + 1, versionName = "x", apkUrl = "https://outlaw.example/o.apk", sha256 = sha, sizeBytes = size, notes = "",
    )

    @Before fun clean() { dir.deleteRecursively() }

    @Test fun aBodyLongerThanDeclared_isCutAndLeavesNoPart() {
        val huge = ByteArray(6 * 1024 * 1024)
        val u = AppUpdater(context, "https://outlaw.example/app/update.json", open = { url -> Fake(url, huge) }, retryPauseMillis = 0)
        var max = 0L
        try { u.download(info(sha(ByteArray(4096)), 4096)) { d, _ -> if (d > max) max = d }; fail("an oversized body was accepted") } catch (_: Exception) {}
        assertTrue("wrote $max bytes for a 4096-byte update", max <= 4096 + 1024 * 1024)
        assertFalse(".part kept", part.exists())
    }

    @Test fun aFileThatIsNotAnApk_leavesNoPart() {
        val bytes = ByteArray(4096) { 7 }
        val u = AppUpdater(context, "https://outlaw.example/app/update.json", open = { url -> Fake(url, bytes) }, retryPauseMillis = 0)
        try { u.download(info(sha(bytes), bytes.size.toLong())) { _, _ -> }; fail("not an APK, yet accepted") } catch (_: Exception) {}
        assertFalse(".part kept after the APK check failed", part.exists())
    }
}
