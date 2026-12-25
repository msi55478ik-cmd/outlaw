package com.jarves.mh.outlaw.godot

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 2.2 « jeux Android »: one template out of a remote zip by HTTP ranges, « Jouer »'s asset map, signing the game APK. */
class GodotExportPartsTest {
    private val tmp: File = Files.createTempDirectory("gdexp").toFile()

    private class RangeDl(val body: ByteArray) : GodotDownloader {
        var ranged = 0L
        override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) { error("not used") }
        override suspend fun length(url: String) = body.size.toLong()
        override suspend fun range(url: String, from: Long, toInclusive: Long): ByteArray {
            ranged += toInclusive - from + 1
            return body.copyOfRange(from.toInt(), toInclusive.toInt() + 1)
        }
    }

    private fun crcOf(b: ByteArray) = CRC32().apply { update(b) }.value

    private val big = ByteArray(3_000_000) { (it % 251).toByte() }
    private val small = "4.7.2.stable".toByteArray()
    private val tpz: ByteArray = ByteArrayOutputStream().also { bo ->
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("templates/android_debug.apk")); z.write(ByteArray(2_000_000).also { kotlin.random.Random(1).nextBytes(it) }); z.closeEntry()
            z.putNextEntry(ZipEntry("templates/version.txt")); z.write(small); z.closeEntry()
            val stored = ZipEntry("templates/web_nothreads_release.zip").apply { method = ZipEntry.STORED; size = big.size.toLong(); compressedSize = big.size.toLong(); crc = crcOf(big) }
            z.putNextEntry(stored); z.write(big); z.closeEntry()
        }
    }.toByteArray()

    @Test fun extractsOnlyTheWantedEntriesWithTheirCrc() = runBlocking<Unit> {
        val dl = RangeDl(tpz)
        val v = File(tmp, "version.txt"); val w = File(tmp, "web.zip")
        var last = 0f
        RangeZip.extract(dl, "https://x.invalid/t.tpz", mapOf(
            "templates/version.txt" to (v to crcOf(small)),
            "templates/web_nothreads_release.zip" to (w to crcOf(big)),
        )) { last = it }
        assertTrue(v.readBytes().contentEquals(small))
        assertTrue(w.readBytes().contentEquals(big))
        assertEquals(1f, last, 0.001f)
        assertTrue("the 2 MB entry we did not ask for was not read", dl.ranged < tpz.size - 1_500_000)
    }

    @Test fun aPinnedCrcThatDoesNotMatchRefuses() = runBlocking<Unit> {
        val v = File(tmp, "v.txt")
        val r = runCatching { RangeZip.extract(RangeDl(tpz), "u", mapOf("templates/version.txt" to (v to 0x1234L))) }
        assertEquals("checksum", r.exceptionOrNull()?.message)
        assertFalse(v.exists())
    }

    @Test fun aMissingEntryRefuses() = runBlocking<Unit> {
        val r = runCatching { RangeZip.extract(RangeDl(tpz), "u", mapOf("templates/ios.zip" to (File(tmp, "i") to 1L))) }
        assertTrue(r.isFailure)
    }

    @Test fun thePinnedTemplatesMatchWhatWasMeasured() {
        assertEquals(0x795d38e9L, GodotDist.Template.WEB.crc)
        assertEquals(0xda68e8d4L, GodotDist.Template.ANDROID.crc)
        assertTrue(GodotDist.ZIP_SHA512.length == 128 && GodotDist.ZIP_URL.startsWith("https://") && GodotDist.TPZ_URL.startsWith("https://"))
    }

    @Test fun playServesOnlyTheExportFolder() {
        val d = File(tmp, "proj/" + GodotWebAssets.EXPORT_DIR).apply { mkdirs() }
        listOf("index.html", "index.js", "index.wasm", "index.pck", ".secret").forEach { File(d, it).writeText(it) }
        File(d, "sub").mkdirs(); File(d, "sub/x.js").writeText("x")
        val h = "https://${GodotWebAssets.HOST}"
        assertTrue(GodotWebAssets.isGodotExport(File(d, "index.html")))
        assertEquals(File(d, "index.wasm"), GodotWebAssets.resolve(d, "$h/index.wasm"))
        assertEquals(File(d, "index.html"), GodotWebAssets.resolve(d, "$h/"))
        assertNull(GodotWebAssets.resolve(d, "$h/../web/index.html"))
        assertNull(GodotWebAssets.resolve(d, "$h/%2e%2e/x"))
        assertNull(GodotWebAssets.resolve(d, "$h/.secret"))
        assertNull(GodotWebAssets.resolve(d, "$h/sub/x.js"))
        assertNull(GodotWebAssets.resolve(d, "https://evil.example/index.wasm"))
        assertNull(GodotWebAssets.resolve(d, "http://${GodotWebAssets.HOST}/index.wasm"))
        assertEquals("application/wasm", GodotWebAssets.mime("index.wasm"))
        assertFalse(GodotWebAssets.isGodotExport(File(tmp, "other.html")))
        // Same files in any other folder are not treated as a game (critic r1 SHOULD-2).
        val elsewhere = File(tmp, "downloads").apply { mkdirs() }
        listOf("index.html", "index.js", "index.wasm", "index.pck").forEach { File(elsewhere, it).writeText(it) }
        assertFalse(GodotWebAssets.isGodotExport(File(elsewhere, "index.html")))
    }

    @Test fun aSymlinkInTheExportFolderIsNotFollowed() {
        val d = File(tmp, "p/" + GodotWebAssets.EXPORT_DIR).apply { mkdirs() }
        val secret = File(tmp, "secret.txt").apply { writeText("app private") }
        java.nio.file.Files.createSymbolicLink(File(d, "leak.txt").toPath(), secret.toPath())
        java.nio.file.Files.createSymbolicLink(File(d, "index.pck").toPath(), secret.toPath())
        assertNull("critic r1 MUST-5", GodotWebAssets.resolve(d, "https://${GodotWebAssets.HOST}/leak.txt"))
        assertNull(GodotWebAssets.resolve(d, "https://${GodotWebAssets.HOST}/index.pck"))
    }

    @Test fun aFailedOrCancelledTemplateDownloadLeavesNoPartFile() = runBlocking<Unit> {
        val dl = object : GodotDownloader {
            var calls = 0
            override suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit) { error("not used") }
            override suspend fun length(url: String) = tpz.size.toLong()
            override suspend fun range(url: String, from: Long, toInclusive: Long): ByteArray {
                if (toInclusive - from > 1_000 && ++calls > 1) throw java.io.IOException("network gone")
                return tpz.copyOfRange(from.toInt(), toInclusive.toInt() + 1)
            }
        }
        val w = File(tmp, "w.zip")
        val r = runCatching { RangeZip.extract(dl, "u", mapOf("templates/web_nothreads_release.zip" to (w to crcOf(big)))) }
        assertTrue(r.isFailure)
        assertFalse(File(tmp, "w.zip.part").exists())
        assertFalse(w.exists())
    }

    private fun testKey(): Pair<PrivateKey, X509Certificate> {
        val ks = File(tmp, "k.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val p = ProcessBuilder(keytool, "-genkeypair", "-keystore", ks.path, "-storetype", "PKCS12", "-storepass", "pass123",
            "-keypass", "pass123", "-alias", "k", "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=Outlaw Test", "-validity", "2")
            .redirectErrorStream(true).start()
        p.inputStream.readBytes(); assertEquals(0, p.waitFor())
        val store = KeyStore.getInstance("PKCS12").apply { ks.inputStream().use { load(it, "pass123".toCharArray()) } }
        return store.getKey("k", "pass123".toCharArray()) as PrivateKey to store.getCertificate("k") as X509Certificate
    }

    @Test fun theUnsignedApkIsSignedV2V3AndVerifies() = runBlocking<Unit> {
        val unsigned = File(tmp, "u.apk").apply { writeBytes(GodotExportPartsTest::class.java.getResourceAsStream("/godot/tiny-unsigned.apk")!!.readBytes()) }
        val out = File(tmp, "game.apk")
        val key = testKey()
        val sha = ApksigGameSigner { key }.sign(unsigned, out).getOrThrow()
        assertEquals(64, sha.length)
        val v = com.android.apksig.ApkVerifier.Builder(out).setMinCheckedPlatformVersion(24).build().verify()
        assertTrue(v.errors.toString(), v.isVerified)
        assertTrue(v.isVerifiedUsingV2Scheme && v.isVerifiedUsingV3Scheme)
        assertFalse(File(tmp, "game.apk.part").exists())
    }

    @Test fun signingAnythingElseFailsCleanly() = runBlocking<Unit> {
        val junk = File(tmp, "junk.apk").apply { writeText("not a zip") }
        val r = ApksigGameSigner { testKey() }.sign(junk, File(tmp, "o.apk"))
        assertTrue(r.isFailure)
        assertFalse(File(tmp, "o.apk").exists())
    }
}
