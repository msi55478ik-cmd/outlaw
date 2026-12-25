package com.jarves.mh.outlaw.devtools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** « Montre le bug » + one-tap redacted bug report, with real bitmaps (Robolectric native graphics). */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class BugReportTest {
    private val tmp: File = Files.createTempDirectory("h7bug").toFile()

    @After fun tearDown() { tmp.deleteRecursively() }

    /** A noisy full-HD "screenshot": random-ish shapes so JPEG cannot cheat. */
    private fun noisy(w: Int = 1080, h: Int = 2340): Bitmap {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint()
        var seed = 7L
        for (i in 0 until 4_000) {
            seed = seed * 6364136223846793005L + 1442695040888963407L
            p.color = Color.rgb((seed ushr 16).toInt() and 255, (seed ushr 24).toInt() and 255, (seed ushr 32).toInt() and 255)
            val x = ((seed ushr 40).toInt() and 0xffff) % w
            val y = ((seed ushr 20).toInt() and 0xffff) % h
            c.drawRect(x.toFloat(), y.toFloat(), (x + 40).toFloat(), (y + 25).toFloat(), p)
        }
        return b
    }

    @Test fun screenshotsFitIn80kB() {
        val bytes = ImageBudget.jpeg(noisy())
        assertNotNull(bytes)
        assertTrue("${bytes!!.size}", bytes.size <= 80 * 1024)
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertTrue(decoded.width <= 1600 && decoded.height <= 1600)
    }

    @Test fun attachmentsBecomeImagePathsAndRedactedLogExcerpts() = runBlocking {
        val shot = File(tmp, "screen.png").apply { outputStream().use { noisy().compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val log = File(tmp, "crash.log").apply {
            writeText((1..3_000).joinToString("\n") { "I/App: tick $it" } + "\nE/App: FATAL EXCEPTION: main\nE/App: java.lang.IllegalStateException: key sk-proj-ABCDEFGHIJKLMNOP1234 rejected for dev@acme.io\n" + (1..10).joinToString("\n") { "I/App: after $it" })
        }
        val zip = File(tmp, "x.zip").apply { writeBytes(byteArrayOf(0x50, 0x4b, 3, 4, 0, 0)) }
        val prepared = BugAttachments(File(tmp, "att")).prepare("Le bouton Payer ne marche pas", listOf(shot, log, zip))
        val msg = prepared.message
        assertEquals(1, msg.imagePaths.size)
        val img = File(msg.imagePaths.single())
        assertTrue(img.length() in 1..(80 * 1024))
        assertTrue(msg.text.startsWith("Le bouton Payer ne marche pas"))
        assertTrue(msg.text, msg.text.contains("[journal joint : crash.log"))
        assertTrue(msg.text.contains("FATAL EXCEPTION"))
        assertFalse(msg.text.contains("sk-proj-ABCDEFGHIJKLMNOP1234"))
        assertFalse(msg.text.contains("dev@acme.io"))
        assertTrue(msg.text.length < 9_500)
        assertTrue(prepared.notes.single().startsWith("x.zip"))
    }

    @Test fun oneTapReportIsRedactedAndShareable() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val reporter = BugReporter(context)
        val report = reporter.create(
            note = "Crash après la connexion GitHub, token ghp_abcdefghijklmnopqrstuvwxyz0123456789",
            doctor = listOf(Doctor.Result("dns-linux", "DNS dans Linux", Doctor.Status.FAIL, "resolv.conf vide", "Réécrire le DNS")),
            recentEvents = "Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxIn0.abc\nrun failed",
            extraSecrets = listOf("my-very-own-secret-value"),
        )
        assertTrue(report.file.isFile)
        assertEquals(BugReporter.DIR, report.file.parentFile!!.name)
        val text = report.file.readText()
        assertTrue(text.contains("FAIL DNS dans Linux: resolv.conf vide"))
        assertTrue(text.contains("run failed"))
        assertFalse(text.contains("ghp_abcdefghijklmnopqrstuvwxyz0123456789"))
        assertFalse(text.contains("eyJhbGciOiJIUzI1NiJ9"))
        val intent = reporter.shareIntent(report)
        assertEquals(android.content.Intent.ACTION_SEND, intent.action)
    }

    @Test fun redactionCoversKeysMailsAndRegisteredSecrets() {
        val r = BugRedaction.redact("url https://api.x.com/v1?key=AIzaSyA1234567890abcdefghij&x=1 mail a.b@c.fr secret=hunter2hunter2 custom ZZZ-my-own-value-123", listOf("ZZZ-my-own-value-123"))
        assertFalse(r, r.contains("AIzaSy"))
        assertFalse(r.contains("a.b@c.fr"))
        assertFalse(r.contains("hunter2hunter2"))
        assertFalse(r.contains("ZZZ-my-own-value-123"))
        val excerpt = BugAttachments.logExcerpt((1..5_000).joinToString("\n") { "line $it" } + "\nCaused by: java.io.IOException: boom", 4_000)
        assertTrue(excerpt.contains("Caused by: java.io.IOException: boom"))
        assertTrue(excerpt.length <= 4_400)
    }
}
