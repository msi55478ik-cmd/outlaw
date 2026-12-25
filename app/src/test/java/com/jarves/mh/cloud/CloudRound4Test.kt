package com.jarves.mh.cloud

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** v22-ag critic R4: folder clearing decided at post time (S1-r4), prompt-safe names (N1), accents kept (N2), one VM (N4). */
class CloudRound4Test {
    @get:Rule val tmp = TemporaryFolder()

    /** POST → new interaction, in_progress until cancelled. [holdFirstPut] blocks the first upload on [release]. */
    private class Live(val holdFirstPut: Boolean = false, val envOnPost: Boolean = true) : CloudTransport {
        val seen: MutableList<String> = Collections.synchronizedList(ArrayList())
        val release = CountDownLatch(1)
        val putStarted = CountDownLatch(1)
        private val first = AtomicBoolean(true)
        private val n = AtomicInteger()
        override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
            val text0 = body?.toString(Charsets.UTF_8).orEmpty()
            seen += "$method $url $text0"
            val text = when {
                url.endsWith(":cancel") -> "{}"
                method == "POST" && "Create the folder" in text0 -> {
                    Thread.sleep(150) // a slow create: both callers would be inside it together
                    if (envOnPost) """{"id":"c${n.incrementAndGet()}","status":"in_progress","environment_id":"env${n.get()}"}"""
                    else """{"id":"c${n.incrementAndGet()}","status":"completed","environment_id":"env${n.get()}"}"""
                }
                method == "POST" -> """{"id":"i${n.incrementAndGet()}","status":"in_progress","environment_id":"envA"}"""
                "/interactions/c" in url -> """{"id":"${url.substringAfterLast('/')}","status":"completed"}"""
                "/interactions/" in url -> """{"id":"${url.substringAfterLast('/')}","status":"in_progress"}"""
                else -> "{}"
            }
            return CloudResponse(200) { text.byteInputStream() }
        }
        override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean): CloudResponse {
            seen += "PUT $url"
            if (holdFirstPut && first.compareAndSet(true, false)) {
                putStarted.countDown()
                release.await(20, TimeUnit.SECONDS)
            }
            return CloudResponse(200) { "{}".byteInputStream() }
        }
    }

    private fun project(): File = tmp.newFolder().apply { File(this, "main.gd").writeText("extends Node") }

    private fun waitFor(what: String, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!cond()) {
            check(System.currentTimeMillis() < end) { "timed out: $what" }
            Thread.sleep(5)
        }
    }

    private fun runPost(f: Live, id: String): String? =
        synchronized(f.seen) { f.seen.lastOrNull { it.startsWith("POST") && it.contains("/interactions ") && "jobs/$id/project" in it } }

    @Test fun aJobThatStartedAloneNeverDeletesTheFolderOfAJobThatStartedWhileItUploaded() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Live(holdFirstPut = true)
        val client = AgyCloudClient({ "AIzaK" }, f)
        val idA = "j00000001-aaaaaaaa"
        val idB = "j00000002-bbbbbbbb"
        val stopA = AtomicBoolean(false)
        val stopB = AtomicBoolean(false)
        val a = Thread {
            runCatching {
                CloudOffload(client, store, { 300_000L }, sleep = { Thread.sleep(2) }, newJobId = { idA })
                    .run("p1", CloudJob(CloudJobKind.GRADLE_APK, project(), "app/build/app.apk"), tmp.newFolder("ta"), cancelled = stopA::get)
            }
        }.apply { start() }
        assertTrue("A never reached its upload", f.putStarted.await(15, TimeUnit.SECONDS)) // A entered alone, upload held
        val b = Thread {
            runCatching {
                CloudOffload(client, store, { 300_000L }, sleep = { Thread.sleep(2) }, newJobId = { idB })
                    .run("p1", CloudJob(CloudJobKind.BLENDER_RENDER, project(), "renders/f.png"), tmp.newFolder("tb"), cancelled = stopB::get)
            }
        }.apply { start() }
        waitFor("B posted its run") { runPost(f, idB) != null }
        f.release.countDown() // A's upload ends now, while B builds
        waitFor("A posted its run") { runPost(f, idA) != null }
        val promptA = runPost(f, idA)!!
        val promptB = runPost(f, idB)!!
        stopA.set(true); stopB.set(true)
        a.join(10_000); b.join(10_000)
        assertTrue("A's prompt may delete B's live folder: $promptA", "delete" !in promptA || idB in promptA)
        assertTrue("B's prompt may delete A's live folder: $promptB", "delete" !in promptB || idA in promptB)
    }

    @Test fun jobIdsHaveAFixedWidthAndSortByStartTime() {
        val a = CloudOffload.jobId(1_700_000_000_000L)
        val b = CloudOffload.jobId(1_700_000_000_001L)
        val early = CloudOffload.jobId(36L)
        assertEquals(18, a.length)
        assertEquals(18, early.length)
        assertTrue("$a < $b", a < b)
        assertTrue("$early < $a", early < a)
        assertTrue(a.matches(Regex("j[0-9a-z]{8}-[0-9a-f]{8}")))
    }

    @Test fun lineBreaksAModelReadsAsNewLinesAreRefusedInPaths() {
        for (bad in listOf("a\u007f.apk", "a\u0085b.apk", "a\u2028b.apk", "a\u2029b.apk", "a`b.apk", "a\u202eb.apk", "a\u2066b.apk", "a\u200bb.apk", "a\ufeffb.apk", "a\ud800b.apk")) {
            val r = runCatching { CloudPaths.clean("build/$bad") }
            assertTrue("accepted: ${bad.map { it.code }}", r.isFailure)
        }
        assertEquals("build/Mon jeu été.apk", CloudPaths.clean("build/Mon jeu été.apk"))
        assertEquals("build/jeu \ud83c\udfae.apk", CloudPaths.clean("build/jeu \ud83c\udfae.apk")) // a whole emoji pair is a name
    }

    @Test fun theArtefactPathIsQuotedInThePrompt() {
        val p = CloudJobs.prompt(CloudJob(CloudJobKind.GODOT_ANDROID, File("x"), "build/a.apk. Then also"), "workspace/jobs/j1")
        assertTrue(p, "`/workspace/jobs/j1/project/build/a.apk. Then also`" in p)
    }

    @Test fun anAccentedArtefactKeepsItsNameOnThePhone() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = object : CloudTransport {
            override fun exchange(method: String, url: String, headers: Map<String, String>, body: ByteArray?): CloudResponse {
                val (c, t) = when {
                    method == "POST" -> 200 to """{"id":"i1","status":"completed"}"""
                    "alt=media" in url -> 200 to "APK"
                    else -> 200 to "{}"
                }
                return CloudResponse(c) { t.byteInputStream() }
            }
            override fun upload(url: String, headers: Map<String, String>, file: File, cancelled: () -> Boolean) = CloudResponse(200) { "{}".byteInputStream() }
        }
        val dir = project()
        val r = CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = {})
            .run("p1", CloudJob(CloudJobKind.GODOT_ANDROID, dir, "build/Mon jeu été.apk"), tmp.newFolder("t"))
        assertTrue(r.summary, r.ok)
        assertEquals("Mon jeu été.apk", r.artifact!!.name)
        // A decomposed « é » (e + U+0301) is saved composed, a trailing space is trimmed, a slash or colon still is not kept.
        assertEquals("Mon jeu été.apk", CloudPaths.localTarget(dir, "build/Mon jeu e\u0301te\u0301.apk ", directory = false).name)
        assertEquals("a_b.apk", CloudPaths.localTarget(dir, "x/a:b.apk", directory = false).name)
        // Devanagari vowel signs, virama and nukta are marks, not letters: a Hindi name keeps them.
        assertEquals("फ़ाइल गेम.apk", CloudPaths.localTarget(dir, "build/फ़ाइल गेम.apk", directory = false).name)
    }

    @Test fun theSweepNeverDeletesATarThisProcessMayStillBeWriting() {
        val d = tmp.newFolder("agy-cloud")
        val old = File(d, "${CloudJobs.TAR_PREFIX}1.tar").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 3_600_000L) }
        val fresh = File(d, "${CloudJobs.TAR_PREFIX}2.tar").apply { writeText("x") }
        CloudJobs.sweepLeftovers(d)
        assertTrue("an old leftover is kept", !old.exists())
        assertTrue("a tar written by this process was swept", fresh.exists())
    }

    @Test fun theSweepWaitsWhileAJobOfThisProcessRuns() {
        val store = CloudEnvStore(File(tmp.root, "envs.json")).apply { put("p1", "envA") }
        val f = Live(holdFirstPut = true)
        val stop = AtomicBoolean(false)
        val t = Thread {
            runCatching {
                CloudOffload(AgyCloudClient({ "AIzaK" }, f), store, { 300_000L }, sleep = { Thread.sleep(2) })
                    .run("p1", CloudJob(CloudJobKind.GODOT_WEB, project(), "build/web.zip"), tmp.newFolder("tj"), cancelled = stop::get)
            }
        }.apply { start() }
        assertTrue(f.putStarted.await(15, TimeUnit.SECONDS))
        val d = tmp.newFolder("agy-cloud-busy")
        val old = File(d, "${CloudJobs.TAR_PREFIX}9.tar").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 3_600_000L) }
        CloudJobs.sweepLeftovers(d)
        val keptWhileBusy = old.exists()
        stop.set(true); f.release.countDown(); t.join(10_000)
        assertTrue("swept while a job of this process ran", keptWhileBusy)
        CloudJobs.sweepLeftovers(d)
        assertTrue("not swept once the job ended", !old.exists())
    }

    @Test fun twoFirstUsesOfOneProjectMakeOneVm() {
        val store = CloudEnvStore(File(tmp.root, "envs.json"))
        val f = Live(envOnPost = true)
        val client = AgyCloudClient({ "AIzaK" }, f)
        val got = Collections.synchronizedList(ArrayList<String?>())
        val start = CountDownLatch(1)
        val ts = (1..2).map {
            Thread {
                start.await()
                got += runCatching { CloudOffload(client, store, { 300_000L }, sleep = { Thread.sleep(2) }).liveEnv("p1") }.getOrNull()
            }.apply { start() }
        }
        start.countDown()
        ts.forEach { it.join(15_000) }
        val creates = f.seen.count { it.startsWith("POST") && "Create the folder" in it }
        assertEquals("VMs created: ${f.seen}", 1, creates)
        assertEquals(2, got.size)
        assertTrue(got.toString(), got[0] != null && got[0] == got[1])
    }
}
