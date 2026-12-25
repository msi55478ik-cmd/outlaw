package com.jarves.mh.cloud

import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * v22-ag R1 M3: what leaves the phone for Google's VM. One case per secret pattern, the key-shaped content scan, and
 * the summary the card shows before any upload ([CloudJobs.plan] must count exactly what [CloudJobs.tar] packs).
 */
class CloudSecretFilterTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sent(dir: File): Set<String> {
        val out = File(tmp.root, "o-${System.nanoTime()}.tar")
        CloudJobs.tar(dir, out)
        return TarArchiveInputStream(out.inputStream()).use { t -> generateSequence { t.nextEntry }.map { it.name }.toSet() }
    }

    private fun dirWith(vararg files: Pair<String, String>): File = tmp.newFolder().apply {
        File(this, "main.kt").writeText("fun main() {}")
        files.forEach { (n, t) -> File(this, n).apply { parentFile!!.mkdirs() }.writeText(t) }
    }

    private fun assertKept(name: String, text: String = "x") {
        val d = dirWith(name to text)
        val names = sent(d)
        assertTrue("$name must stay on the phone, sent: $names", names.none { it == name || it.startsWith(name.substringBefore('/') + "/") })
        assertTrue("main.kt still goes", "main.kt" in names)
        val plan = CloudJobs.plan(d)
        assertTrue("$name listed as kept back: ${plan.excluded}", plan.excluded.any { it == name || it == name.substringBefore('/') + "/" })
    }

    @Test fun envFiles() { assertKept(".env"); assertKept(".env.local"); assertKept(".env.production"); assertKept("prod.env") }
    @Test fun keystores() { assertKept("release.jks"); assertKept("debug.keystore"); assertKept("upload.p12") }
    @Test fun localProperties() = assertKept("local.properties", "sdk.dir=/x")
    @Test fun sshKeys() { assertKept("id_rsa"); assertKept("id_ed25519.pub"); assertKept("id_ecdsa") }
    @Test fun pemAndKeys() { assertKept("cert.pem"); assertKept("server.key") }
    @Test fun gitFolderIsNeverSent() {
        val d = dirWith(".git/config" to "[remote]\n url = https://user:ghp_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa@github.com/x")
        assertTrue(sent(d).none { it.startsWith(".git") })
    }
    @Test fun credentialFolders() { assertKept(".ssh/config"); assertKept(".aws/credentials"); assertKept(".gnupg/pubring.kbx") }
    @Test fun tokenFiles() { assertKept(".netrc"); assertKept(".npmrc"); assertKept(".git-credentials"); assertKept("service-account-dev.json", "{}") }
    @Test fun theCoffreAndAppDataStay() {
        assertKept("pocket_secrets.xml", "<map/>")
        assertKept("shared_prefs/pocket_secrets.xml", "<map/>")
        assertKept("databases/app.db", "x")
    }

    @Test fun anyFileHoldingAKeyStaysWhateverItsName() {
        assertKept("config.js", "const KEY = \"AIzaSyA1234567890abcdefghijklmnopqrstuv\";")
        assertKept("notes.md", "openai: sk-proj-abcdefghijklmnopqrstuvwxyz0123")
        assertKept("ci.yml", "token: ghp_abcdefghijklmnopqrstuvwxyz0123456789")
        assertKept("deploy.sh", "export AWS=AKIAABCDEFGHIJKLMNOP")
        assertKept("hf.txt", "hf_abcdefghijklmnopqrstuvwxyzABCDEF")
        assertKept("slack.json", "{\"t\":\"xoxb-1234567890-abcdef\"}")
        assertKept("key.txt", "-----BEGIN OPENSSH PRIVATE KEY-----\nabc")
        assertKept("svc.json", "{\"type\":\"service_account\",\"private_key\": \"x\"}")
    }

    @Test fun ordinaryCodeIsNotMistakenForAKey() {
        val d = dirWith("api.kt" to "val apiKey = vault.get(\"gemini\") // never hard-code a key", "README.md" to "Set GEMINI_API_KEY in the Coffre.")
        val names = sent(d)
        assertTrue("api.kt" in names && "README.md" in names)
        assertTrue(CloudJobs.plan(d).excluded.isEmpty())
    }

    @Test fun gradlePropertiesGoWithoutKeyLines() {
        val d = dirWith("gradle.properties" to "org.gradle.jvmargs=-Xmx2g\nGEMINI=AIzaSyA1234567890abcdefghijklmnopqrstuv\nandroid.useAndroidX=true")
        val out = File(tmp.root, "g.tar")
        CloudJobs.tar(d, out)
        val text = TarArchiveInputStream(out.inputStream()).use { t ->
            generateSequence { t.nextEntry }.first { it.name == "gradle.properties" }.let { t.readBytes().toString(Charsets.UTF_8) }
        }
        assertEquals("org.gradle.jvmargs=-Xmx2g\nandroid.useAndroidX=true", text)
    }

    @Test fun symlinksAreNeitherSentNorFollowed() {
        val d = dirWith()
        val link = runCatching { java.nio.file.Files.createSymbolicLink(File(d, "etc").toPath(), File("/etc").toPath()) }
        org.junit.Assume.assumeTrue(link.isSuccess)
        assertFalse(sent(d).any { it.startsWith("etc") })
    }

    @Test fun theSummaryCountsExactlyWhatIsSent() {
        val d = dirWith("src/a.kt" to "aaaa", "src/b.kt" to "bb", ".env" to "A=1", "build/out.apk" to "zz", "id_rsa" to "k")
        val plan = CloudJobs.plan(d)
        val names = sent(d)
        assertEquals(names.size, plan.files)
        assertEquals(listOf(".env", "id_rsa"), plan.excluded)
        assertEquals(("fun main() {}".length + 4 + 2).toLong(), plan.bytes)
        assertFalse(plan.tooBig)
    }

    @Test fun theSummarySaysWhenTheProjectIsTooBigAndListsAtMostTwelve() {
        val d = dirWith(*(1..15).map { "s$it.pem" to "k" }.toTypedArray())
        val plan = CloudJobs.plan(d, maxBytes = 5)
        assertTrue(plan.tooBig)
        assertEquals(CloudJobs.MAX_LISTED, plan.excluded.size)
        assertEquals(3, plan.moreExcluded)
    }
}
