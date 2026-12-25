package com.jarves.mh.mission

import java.io.File
import java.nio.file.Files
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Lane N acceptance: MissionIndex rebuild-from-transcripts, debounce (fake clock) and corrupt-file tests. */
class MissionIndexTest {
    private lateinit var root: File
    private lateinit var chats: File
    private var now = 1_000_000L
    private val scheduler = FakeScheduler { now }
    private val projects = mutableListOf(TranscriptSource.ProjectRef("p1", "Build"), TranscriptSource.ProjectRef("p2", "Site"))
    private val corrupt = mutableListOf<File>()

    @Before fun setUp() {
        root = Files.createTempDirectory("mission-index").toFile()
        chats = File(root, "chats").apply { mkdirs() }
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun source() = FileTranscriptSource(chats, { projects.toList() }, { f, _ -> corrupt += f })
    private fun index(file: File = File(root, "missions.json")) = MissionIndex(file, source(), { now }, scheduler)

    private fun writeChats(project: String, vararg chat: Pair<String, String>) {
        val dir = File(chats, project).apply { mkdirs() }
        File(dir, "index.json").writeText(JSONArray().apply {
            chat.forEachIndexed { i, (id, title) ->
                put(JSONObject().put("id", id).put("title", title).put("createdAtMillis", 100L + i).put("updatedAtMillis", 200L + i))
            }
        }.toString())
    }

    private fun msg(fromUser: Boolean, text: String, at: String = "2026-10-15T10:00:00Z", extra: (JSONObject) -> Unit = {}) =
        JSONObject().put("id", java.util.UUID.randomUUID().toString()).put("fromUser", fromUser).put("text", text).put("createdAt", at).also(extra)

    private fun writeTranscript(project: String, chat: String, vararg m: JSONObject) {
        File(File(chats, project), "$chat.json").writeText(JSONArray().apply { m.forEach { put(it) } }.toString())
    }

    @Test fun rebuildsFromRealTranscriptsWhenTheIndexIsMissing() {
        writeChats("p1", "c1" to "Corrige le build", "c2" to "Ajoute un test")
        writeTranscript("p1", "c1", msg(true, "Corrige le build"), msg(false, "Le build passe.") {
            it.put("verify", JSONObject().put("command", "./gradlew test").put("exit", 0).put("timedOut", false))
        })
        writeTranscript("p1", "c2", msg(true, "Ajoute un test"))
        writeChats("p2", "c3" to "Page d'accueil")
        writeTranscript("p2", "c3", msg(true, "Fais la page"), msg(false, "Fait.\nDétails…", at = "2026-10-15T11:00:00Z"))

        val idx = index()
        assertEquals(MissionIndex.LoadResult.RebuiltMissing, idx.load())
        val byId = idx.missions.value.associateBy { it.id }
        assertEquals(3, byId.size)
        assertEquals(MissionState.Done(VerifiedState.Verified), byId.getValue("c1").state)
        // Last word is the person's and nothing is live: the turn was interrupted (« Reprendre »).
        assertEquals(MissionState.Failed(FailKind.Interrupted), byId.getValue("c2").state)
        assertEquals("Fait.", byId.getValue("c3").preview)
        assertEquals("p2", byId.getValue("c3").projectId)
        // Newest first.
        assertEquals("c3", idx.missions.value.first().id)
    }

    @Test fun aCorruptIndexFileIsRebuiltNotFatal() {
        writeChats("p1", "c1" to "Corrige le build")
        writeTranscript("p1", "c1", msg(true, "go"), msg(false, "ok"))
        val file = File(root, "missions.json").apply { writeText("{\"missions\": [ {\"id\": tronqué") }
        val idx = index(file)
        assertEquals(MissionIndex.LoadResult.RebuiltCorrupt, idx.load())
        assertEquals(listOf("c1"), idx.missions.value.map { it.id })
        scheduler.runDue()
        // The rebuilt index replaced the damaged file and reads back.
        val again = index(file)
        assertEquals(MissionIndex.LoadResult.Loaded, again.load())
        assertEquals(listOf("c1"), again.missions.value.map { it.id })
    }

    @Test fun corruptTranscriptsAreSkippedAndTheRestStillLoads() {
        writeChats("p1", "good" to "Bon", "bad" to "Cassé", "gone" to "Absent")
        writeTranscript("p1", "good", msg(true, "go"), msg(false, "ok"))
        File(File(chats, "p1"), "bad.json").writeText("[{\"id\":\"x\",\"fromUser\":tr")
        File(chats, "p2").mkdirs(); File(File(chats, "p2"), "index.json").writeText("not json at all")
        val idx = index()
        idx.load()
        val ids = idx.missions.value.map { it.id }.toSet()
        assertEquals(setOf("good", "bad", "gone"), ids)
        assertEquals(MissionState.Draft, idx.get("bad")!!.state)
        assertTrue(corrupt.any { it.name == "bad.json" })
        assertTrue(corrupt.any { it.parentFile?.name == "p2" })
    }

    @Test fun liveStatesOnDiskBecomeInterruptedAfterProcessDeath() {
        writeChats("p1", "c1" to "Build")
        writeTranscript("p1", "c1", msg(true, "go"))
        val file = File(root, "missions.json")
        val first = index(file); first.load()
        first.setState("c1", MissionState.Parked("ask-1"))
        first.flushNow()
        val second = index(file)
        assertEquals(MissionIndex.LoadResult.Loaded, second.load())
        assertEquals(MissionState.Failed(FailKind.Interrupted), second.get("c1")!!.state)
    }

    @Test fun writesAreDebouncedToOnePer500msOnAFakeClock() {
        writeChats("p1", "c1" to "Build")
        writeTranscript("p1", "c1", msg(true, "go"))
        val idx = index()
        idx.load()
        scheduler.runDue()
        val base = idx.writeCount
        val writeTimes = mutableListOf<Long>()
        // 2 s of streaming: a transcript save every 20 ms.
        repeat(100) { i ->
            idx.transcriptChanged("p1", "c1")
            idx.setState("c1", MissionState.Running(step = 1 + i / 10, stepCount = 10, verb = "Lance les tests…"))
            val before = idx.writeCount
            scheduler.runDue()
            if (idx.writeCount > before) writeTimes += now
            now += 20
        }
        now += 600; scheduler.runDue()
        val writes = idx.writeCount - base
        assertTrue("expected ≤ 1 write / 500 ms, got $writes in 2.6 s", writes in 4..6)
        writeTimes.zipWithNext().forEach { (a, b) -> assertTrue("writes ${b - a} ms apart", b - a >= 500) }
        // The trailing write carries the last state.
        val reread = index(); reread.load()
        assertEquals(MissionState.Failed(FailKind.Interrupted), reread.get("c1")!!.state)
    }

    @Test fun transcriptChangesAreReadInTheThrottledPass() {
        writeChats("p1", "c1" to "Build")
        writeTranscript("p1", "c1", msg(true, "go"))
        val idx = index(); idx.load(); scheduler.runDue()
        writeTranscript("p1", "c1", msg(true, "go"), msg(false, "Tout est vert."))
        idx.transcriptChanged("p1", "c1")
        assertEquals(MissionState.Failed(FailKind.Interrupted), idx.get("c1")!!.state)
        now += 500; scheduler.runDue()
        assertEquals(MissionState.Done(), idx.get("c1")!!.state)
        assertEquals("Tout est vert.", idx.get("c1")!!.preview)
        // A brand-new chat created by the 0.4 code path appears on its first save.
        writeChats("p1", "c1" to "Build", "c9" to "Nouvelle")
        writeTranscript("p1", "c9", msg(true, "salut"))
        idx.transcriptChanged("p1", "c9"); now += 500; scheduler.runDue()
        assertNotNull(idx.get("c9"))
    }

    @Test fun queueMarksMissionsQueuedAndReleasesThem() {
        writeChats("p1", "a" to "A", "b" to "B", "c" to "C")
        listOf("a", "b", "c").forEach { writeTranscript("p1", it, msg(true, "x"), msg(false, "y")) }
        val idx = index(); idx.load()
        idx.setState("a", MissionState.Running(2, 5, "Écrit"))
        idx.applyQueue(listOf(QueuedRef("p1", "c"), QueuedRef("p1", "a"), QueuedRef("p1", "b")))
        assertEquals(MissionState.Queued(0), idx.get("c")!!.state)
        assertEquals(MissionState.Queued(2), idx.get("b")!!.state)
        assertTrue(idx.get("a")!!.state is MissionState.Running)
        idx.applyQueue(listOf(QueuedRef("p1", "b")))
        assertEquals(MissionState.Queued(0), idx.get("b")!!.state)
        assertEquals(MissionState.Done(), idx.get("c")!!.state)
    }

    @Test fun summaryJsonRoundTripsEveryState() {
        val states = listOf(
            MissionState.Draft, MissionState.Queued(3), MissionState.Running(3, 5, "Lance les tests…"), MissionState.Running(),
            MissionState.Parked("ask"), MissionState.Stopped, MissionState.Done(VerifiedState.NotVerified), MissionState.Done(),
            MissionState.Failed(FailKind.Offline), MissionState.Blocked("not_eligible"),
        )
        states.forEach { s ->
            val m = MissionSummary("id", "p", "t", state = s, engine = "agy", bytesUsed = 12, leftovers = 2)
            assertEquals(m, MissionSummary.fromJson(JSONObject(m.toJson().toString())))
        }
        assertEquals(MissionState.Stopped, MissionState.fromJson(JSONObject().put("k", "???")))
    }
}

/** Deterministic scheduler: blocks run when [runDue] finds their due time reached on the fake clock. */
class FakeScheduler(private val clock: () -> Long) : WriteScheduler {
    private val pending = mutableListOf<Pair<Long, () -> Unit>>()
    override fun schedule(delayMs: Long, block: () -> Unit) { pending += (clock() + delayMs) to block }
    fun runDue() {
        while (true) {
            val due = pending.filter { it.first <= clock() }.minByOrNull { it.first } ?: return
            pending.remove(due)
            due.second()
        }
    }
}
