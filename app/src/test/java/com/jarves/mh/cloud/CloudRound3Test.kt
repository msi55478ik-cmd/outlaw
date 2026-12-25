package com.jarves.mh.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** v22-ag critic R3: two jobs on one project (S1), names with spaces/accents (S2), leftover tars (S3). */
class CloudRound3Test {
    @get:Rule val tmp = TemporaryFolder()

    /** Every POST gets a new interaction id that stays « in_progress » until cancelled; records every call. */
    private class Live : CloudTransport {
        val seen: MutableList<String> = Collections.synchronizedList(ArrayList())
        private val n = AtomicInteger()
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
            val line = "$method $url ${body?.toString(Charsets.UTF_8).orEmpty()}"
            seen += line
            val text = when {
                url.endsWith(":cancel") -> "{}"
                method == "POST" -> """{"id":"i${n.incrementAndGet()}","status":"in_progress","environment_id":"envA"}"""
                "/interactions/" in url -> """{"id":"${url.substringAfterLast('/')}","status":"in_progress"}"""
                else -> "{}"
            }
            return CloudResponse(200) { text.byteInputStream() }
        }
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            seen += "PUT $url"
            return CloudResponse(200) { "{}".byteInputStream() }
        }
    }

    private fun project(): File = tmp.newFolder().apply { File(this, "main.gd").writeText("extends Node") }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out: $what" }
            Thread.sleep(5)
        }
    }

    @Test fun aSecondJobNeverCancelsOrWipesAJobThatIsStillRunning() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Live()
        val client = AgyCloudClient({ "AIzaK" }, f)
        val stopA = AtomicBoolean(false)
        val dir = project()
        val a = Thread {
            CloudOffload(client, store, { 300_000L }, sleep = { Thread.sleep(2) })
                .run("p1", CloudJob(CloudJobKind.GODOT_WEB, dir, "build/web.zip"), tmp.newFolder("ta"), cancelled = stopA::get)
        }.apply { start() }
        waitFor("job A running") { f.seen.any { it.startsWith("POST") && "\"background\":true" in it && "Create the folder" !in it } }
        val stopB = AtomicBoolean(false)
        val b = Thread {
            CloudOffload(client, store, { 300_000L }, sleep = { Thread.sleep(2) })
                .run("p1", CloudJob(CloudJobKind.BLENDER_RENDER, dir, "renders/f.png"), tmp.newFolder("tb"), cancelled = stopB::get)
        }.apply { start() }
        waitFor("job B running") { f.seen.count { it.startsWith("POST") && it.contains("/interactions ") } >= 2 }
        assertFalse("job B cancelled job A: ${f.seen.filter { "cancel" in it }}", f.seen.any { it.contains("interactions/i1:cancel") })
        val promptB = f.seen.last { it.startsWith("POST") && it.contains("/interactions ") }
        val puts = f.seen.filter { it.startsWith("PUT") }
        assertEquals(2, puts.size)
        assertTrue(puts.toString(), puts[0] != puts[1])
        val idA = puts[0].substringAfter("workspace/jobs/").substringBefore('/')
        assertTrue("job B's prompt may wipe A's folder while A runs: $promptB", "`$idA` (still running)" in promptB)
        stopA.set(true); stopB.set(true)
        a.join(5_000); b.join(5_000)
        assertTrue(f.seen.any { it.contains("interactions/i1:cancel") }) // A's own Annuler still reaches Google
    }

    @Test fun anArtifactNameWithASpaceAndAnAccentComesBack() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val seen = Collections.synchronizedList(ArrayList<String>())
        val f = object : CloudTransport {
            override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
                seen += "$method $url ${body?.toString(Charsets.UTF_8).orEmpty()}"
                val (c, t) = when {
                    method == "POST" -> 200 to """{"id":"i1","status":"completed"}"""
                    url.endsWith("/out/Mon%20jeu%20%C3%A9t%C3%A9.apk?alt=media") -> 200 to "APK"
                    "alt=media" in url -> 404 to """{"error":{"code":"not_found"}}"""
                    else -> 200 to "{}"
                }
                return CloudResponse(c) { t.byteInputStream() }
            }
            override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean) = CloudResponse(200) { "{}".byteInputStream() }
        }
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GODOT_ANDROID, project(), "build/Mon jeu été.apk"), tmp.newFolder("t"))
        val prompt = seen.first { it.startsWith("POST") }
        assertTrue(prompt, "/project/build/Mon jeu été.apk" in prompt && "/out/Mon jeu été.apk" in prompt)
        assertTrue("download asked for: ${seen.filter { "alt=media" in it }}", r.ok)
    }

    @Test fun bothLeftoverTarShapesAreSweptAndNothingElse() {
        val d = tmp.newFolder("agy-cloud")
        val hourAgo = System.currentTimeMillis() - 3_600_000L // left by an earlier (killed) process
        val keep = listOf("envs.json", "notes.tar", "upload-notes.txt").map { File(d, it).apply { writeText("x"); setLastModified(hourAgo) } }
        val gone = listOf("upload-123.tar", "${CloudJobs.TAR_PREFIX}456.tar").map { File(d, it).apply { writeText("x"); setLastModified(hourAgo) } }
        CloudJobs.sweepLeftovers(d)
        assertTrue(keep.all { it.exists() })
        assertTrue(gone.none { it.exists() })
    }

    @Test fun kebabCaseClassNamesAreSentAndRealKeysAreNot() {
        assertFalse(CloudJobs.holdsKey(".sk-header-title-large-variant-primary { color: red }"))
        assertTrue(CloudJobs.holdsKey("OPENAI=sk-4f9a8b7c6d5e4f3a2b1c0d9e8f7a6b5c4d3e"))
        assertTrue(CloudJobs.holdsKey("k = 'sk-proj-abcdefghijklmnopqrstuvwx'"))
    }

    @Test fun aMovedEndpointNeverForgetsTheVm() {
        assertFalse(CloudErrors.classify(404, """{"error":{"message":"Method not found.","status":"UNIMPLEMENTED"}}""", envCall = true, vmCall = true) == CloudError.EXPIRED)
    }
}
