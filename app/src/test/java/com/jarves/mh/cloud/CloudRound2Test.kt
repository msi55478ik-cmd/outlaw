package com.jarves.mh.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

/** v22-ag critic R2: stale artefacts (MUST), 404 pages, more key shapes, the Coffre's sibling vaults, big files. */
class CloudRound2Test {
    @get:Rule val tmp = TemporaryFolder()

    /** Answers by the first matching URL fragment; records every call. */
    private class ByUrl(val answers: List<Pair<String, Pair<Int, String>>>) : CloudTransport {
        val seen: MutableList<String> = Collections.synchronizedList(ArrayList())
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
            val line = "$method $url ${body?.toString(Charsets.UTF_8).orEmpty()}"
            seen += line
            val (c, b) = answers.firstOrNull { it.first in line }?.second ?: (200 to "{}")
            return CloudResponse(c) { b.byteInputStream() }
        }
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            seen += "PUT $url"
            return CloudResponse(200) { "{}".byteInputStream() }
        }
    }

    private fun project(): File = tmp.newFolder().apply { File(this, "build.gradle.kts").writeText("plugins {}") }

    @Test fun aFailedBuildNeverHandsBackAnOlderApk() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = ByUrl(listOf(
            "environments/envA " to (200 to """{"id":"envA","status":"idle"}"""),
            "\"background\":true" to (200 to """{"id":"i1","status":"completed","steps":[{"type":"model_output","content":[{"text":"Gradle failed: compile error"}]}]}"""),
            // The VM still holds build 1's APK where the build writes it; a fresh job folder has nothing.
            "workspace/project/app/build/outputs/apk/debug/app-debug.apk?alt=media" to (200 to "OLD-APK"),
            "alt=media" to (404 to """{"error":{"message":"Requested entity was not found.","code":"not_found"}}"""),
        ))
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "app/build/outputs/apk/debug/app-debug.apk"), tmp.newFolder("t"))
        assertFalse("an old APK came back as new: ${f.seen}", r.ok)
        assertEquals(null, r.artifact)
    }

    @Test fun eachJobUploadsIntoItsOwnFreshFolder() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = ByUrl(listOf(
            "\"background\":true" to (200 to """{"id":"i1","status":"completed"}"""),
            "alt=media" to (200 to "APK"),
        ))
        var n = 0
        val off = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {}, newJobId = { "j${++n}" })
        val dir = project()
        off.run("p1", CloudJob(CloudJobKind.GRADLE_APK, dir, "app/a.apk"), tmp.newFolder("t1"))
        off.run("p1", CloudJob(CloudJobKind.GRADLE_APK, dir, "app/a.apk"), tmp.newFolder("t2"))
        val puts = f.seen.filter { it.startsWith("PUT") }
        assertTrue(puts.toString(), puts[0].contains("files/workspace/jobs/j1/project/?extract=true"))
        assertTrue(puts.toString(), puts[1].contains("files/workspace/jobs/j2/project/?extract=true"))
        assertTrue(f.seen.any { "files/workspace/jobs/j2/out/a.apk?alt=media" in it })
        assertTrue(f.seen.first { "\"background\":true" in it }.contains("/workspace/jobs/j1/out/a.apk"))
    }

    @Test fun aFolderChangedAfterTheSummarySendsNothing() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = ByUrl(emptyList())
        val dir = project()
        val seen = CloudJobs.plan(dir)
        File(dir, "new.kt").writeText("written while the dialog was open")
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, dir, "a.apk"), tmp.newFolder("t"), approved = seen)
        assertEquals(CloudOffload.CHANGED, r.summary)
        assertEquals(2, r.plan!!.files)
        assertFalse(f.seen.any { it.startsWith("PUT") || "interactions" in it })
    }

    @Test fun aRunTheAppLostIsCancelledAtTheNextJob() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA"); addRunning("p1", "i7") }
        val f = ByUrl(listOf("\"background\":true" to (200 to """{"id":"i8","status":"completed"}""")))
        CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "a.apk"), tmp.newFolder("t"))
        assertTrue(f.seen.toString(), f.seen.first().contains("interactions/i7:cancel"))
        assertEquals(emptyList<String>(), store.running("p1"))
    }

    @Test fun makingTheVmIsABackgroundRunThatAnnulerStops() {
        val store = CloudEnvStore(File(tmp.root, "envs.json"))
        val f = ByUrl(listOf(
            "\"environment\":\"remote\"" to (200 to """{"id":"i0","status":"in_progress","environment_id":"envN"}"""),
            "interactions/i0" to (200 to """{"id":"i0","status":"in_progress"}"""),
        ))
        var polls = 0
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = { polls++ })
            .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "a.apk"), tmp.newFolder("t"), cancelled = { polls >= 2 })
        assertEquals(CloudOffload.CANCELLED, r.summary)
        assertTrue(f.seen.toString(), f.seen.first().contains("\"background\":true"))
        assertTrue(f.seen.any { it.contains("interactions/i0:cancel") })
        assertFalse(f.seen.any { it.startsWith("PUT") })
    }

    @Test fun anHtmlNotFoundPageNeverForgetsTheVm() {
        assertNotEquals(CloudError.EXPIRED, CloudErrors.classify(404, "<html><title>Error 404 (Not Found)!!1</title></html>", envCall = true, vmCall = true))
        assertEquals(CloudError.EXPIRED, CloudErrors.classify(404, """{"error":{"message":"Requested entity was not found.","code":"not_found"}}""", envCall = true, vmCall = true))
        assertNotEquals(CloudError.NOT_FOUND, CloudErrors.classify(404, "<html>Not Found</html>", envCall = true))
    }

    @Test fun previewGatingIsNotARefusedKey() {
        assertEquals(CloudError.NO_ACCESS, CloudErrors.classify(403, """{"error":{"message":"Antigravity preview access is not enabled for this project.","status":"PERMISSION_DENIED"}}""", envCall = false))
        assertEquals(CloudError.BAD_KEY, CloudErrors.classify(403, """{"error":{"message":"Permission denied: API key not valid.","status":"PERMISSION_DENIED"}}""", envCall = false))
    }

    private fun kept(name: String, text: String): Boolean {
        val d = project().apply { File(this, name).apply { parentFile!!.mkdirs() }.writeText(text) }
        val out = File(tmp.root, "o${System.nanoTime()}.tar")
        CloudJobs.tar(d, out)
        val names = org.apache.commons.compress.archivers.tar.TarArchiveInputStream(out.inputStream()).use { t -> generateSequence { t.nextEntry }.map { it.name }.toList() }
        return names.none { it == name || it.startsWith(name.substringBefore('/') + "/") }
    }

    @Test fun moreKeyShapesStayOnThePhone() {
        val cases = mapOf(
            "eleven.ts" to "const k = 'sk_0123456789abcdef0123456789abcdef0123456789abcdef'",
            "stripe.env.txt" to "sk_live_51HaBcDeFgHiJkLmNoPq",
            "groq.py" to "GROQ = 'gsk_abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOP'",
            "gitlab.yml" to "token: glpat-abcdefghijklmnopqrst",
            "npm.txt" to "npm_abcdefghijklmnopqrstuvwxyz0123456789",
            "grok.kt" to "xai-abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMN",
            "oauth.json" to "{\"access_token\":\"ya29.a0AfH6SMBabcdefghijklmnop\"}",
        )
        val leaked = cases.filterNot { (n, t) -> kept(n, t) }.keys
        assertTrue("leaked: $leaked", leaked.isEmpty())
    }

    @Test fun theAppsOtherVaultsAndAgentFoldersStay() {
        val leaked = listOf(
            "outlaw_provider_keys.xml", "outlaw_mcp_secrets.xml", "outlaw_secret_vault.xml",
            ".gemini/oauth_creds.json", ".claude/.credentials.json", ".codex/auth.json",
        ).filterNot { kept(it, "x") }
        assertTrue("leaked: $leaked", leaked.isEmpty())
    }

    @Test fun aKeyPastTheFirstMegabyteOfABigFileIsFound() {
        val big = "a".repeat(3 * 1024 * 1024 - 20) + " AIzaSyA1234567890abcdefghijklmnopqrstuv"
        assertTrue(kept("bundle.min.js", big))
        // A key cut across two read windows is still seen.
        val edge = "b".repeat(1024 * 1024 - 10) + "\nAIzaSyA1234567890abcdefghijklmnopqrstuv"
        assertTrue(kept("edge.js", edge))
    }

    @Test fun packingStopsWhenThePhoneWouldBeLeftWithoutSpace() {
        val e = org.junit.Assert.assertThrows(CloudException::class.java) {
            CloudJobs.pack(project(), File(tmp.root, "x.tar"), expectedBytes = Long.MAX_VALUE / 4)
        }
        assertEquals(CloudError.DISK, e.error)
    }

    @Test fun aDownloadThatWouldFillThePhoneIsRefusedBeforeWriting() {
        val f = object : CloudTransport {
            override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?) =
                CloudResponse(200, Long.MAX_VALUE / 4) { "x".byteInputStream() }
            override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean) = CloudResponse(200) { "{}".byteInputStream() }
        }
        val dest = File(tmp.root, "cloud/a.apk")
        val e = org.junit.Assert.assertThrows(CloudException::class.java) {
            AgyCloudClient({ "AIzaK" }, f).download("envA", "workspace/a.apk", dest, maxBytes = Long.MAX_VALUE)
        }
        assertEquals(CloudError.DISK, e.error)
        assertFalse(dest.exists())
    }

    @Test fun aSymlinkedCloudFolderIsRefused() {
        val root = project()
        val link = runCatching { java.nio.file.Files.createSymbolicLink(File(root, "cloud").toPath(), tmp.newFolder("elsewhere").toPath()) }
        org.junit.Assume.assumeTrue(link.isSuccess)
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { CloudPaths.localTarget(root, "workspace/a.apk", directory = false) }
    }
}
