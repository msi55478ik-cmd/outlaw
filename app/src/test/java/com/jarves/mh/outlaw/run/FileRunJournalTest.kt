package com.jarves.mh.outlaw.run

import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.RiskLevel
import com.jarves.mh.model.RuntimeEvent
import com.jarves.mh.model.StopReason
import com.jarves.mh.model.ToolRequest
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.OpaqueBlock
import com.jarves.mh.outlaw.core.RunEnd
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.UsageTotals
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ToolDialect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** H6a: the run journal on disk — round trips, a torn last line after a kill, the safe defaults. */
class FileRunJournalTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun spec(id: String = "r1") = RunSpec(
        runId = id, engine = EngineId.OUTLAW, projectId = "p", chatId = "c", prompt = "Ajoute un test",
        startMode = ProjectApprovalMode.PLAN, conditions = setOf(RunCondition.NETWORK, RunCondition.CHARGING),
        provider = ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "gemini"), profileId = "gemini-native",
        imagePaths = listOf("/x.png"), parentRunId = "parent",
    )

    @Test fun statusAndSpecRoundTrip_includingStartModeUsageAndEnd() {
        val j = FileRunJournal(tmp.root)
        val st = RunStatus(spec(), RunState.PARKED, step = 3, lastSeq = 12, detail = "attend", end = RunEnd.PARKED,
            stopReason = StopReason.QUOTA, usage = UsageTotals(10, 20, 3, 4, 5))
        j.saveStatusNow(st)
        // A new journal on the same directory = the next process.
        assertEquals(listOf(st), FileRunJournal(tmp.root).loadNow())
    }

    @Test fun anUnknownOrMissingMode_decodesToDemander_neverAuto() {
        val j = FileRunJournal(tmp.root)
        j.saveStatusNow(RunStatus(spec(), RunState.RUNNING))
        val f = File(tmp.root, "r1/status.json")
        f.writeText(f.readText().replace("\"plan\"", "\"yolo\""))
        assertEquals(ProjectApprovalMode.DEMANDER, j.loadNow().single().spec.startMode)
        f.writeText(f.readText().replace(",\"mode\":\"yolo\"", ""))
        assertEquals(ProjectApprovalMode.DEMANDER, j.loadNow().single().spec.startMode)
    }

    @Test fun everyEventKindRoundTrips_andATornLastLineIsSkipped() {
        val j = FileRunJournal(tmp.root)
        val events = listOf(
            RuntimeEvent.SessionStarted("s"), RuntimeEvent.AssistantDelta("s", "Je lis « build.gradle »\n"),
            RuntimeEvent.ThinkingDelta("s", "hmm"), RuntimeEvent.ReasoningProgress("s", 42),
            RuntimeEvent.ReasoningSummary("s", "plan", 7, startsNewBlock = true, isFinal = false),
            RuntimeEvent.ToolStarted("s", "shell", "npm test"), RuntimeEvent.ToolProgress("s", "shell", "3/9"),
            RuntimeEvent.RuntimeLog("s", "parked", "quota"),
            RuntimeEvent.ToolRequested("s", ToolRequest("a1", "s", "write_file", "écrire", listOf("a.kt"), "cat > a.kt", RiskLevel.REVIEW)),
            RuntimeEvent.ToolApproved("s", "a1"), RuntimeEvent.ToolRejected("s", "a2"),
            RuntimeEvent.ToolCompleted("s", "shell", "ok", failed = true),
            RuntimeEvent.FilesChanged("s", listOf(com.jarves.mh.model.ChangeItem("a.kt", 3, 1))),
            RuntimeEvent.PreviewStarted("s", "http://127.0.0.1:5173"),
            RuntimeEvent.SessionFailed("s", "quota", StopReason.QUOTA, "429"),
        )
        events.forEachIndexed { i, e -> j.appendNow("r1", SequencedEvent(i + 1L, "r1", e)) }
        File(tmp.root, "r1/events.jsonl").appendText("{\"seq\":99,\"run\":\"r1\",\"e\":{\"t\":\"te")
        val back = FileRunJournal(tmp.root).eventsAfterNow("r1", 0)
        assertEquals(events, back.map { it.event })
        assertEquals((1L..events.size).toList(), back.map { it.seq })
        assertEquals(listOf(14L, 15L), FileRunJournal(tmp.root).eventsAfterNow("r1", 13).map { it.seq })
    }

    @Test fun rvH6aShould1_afterATornLastLine_theNextProcesssFirstEventIsNotLost() {
        val j = FileRunJournal(tmp.root)
        j.appendNow("r1", SequencedEvent(1, "r1", RuntimeEvent.AssistantDelta("s", "a")))
        j.close("r1")
        // The process died mid-write of seq 2.
        File(tmp.root, "r1/events.jsonl").appendText("{\"seq\":2,\"run\":\"r1\",\"e\":{\"t\":\"te")
        // The next process appends seq 2 again: it must not be glued onto the torn line.
        val next = FileRunJournal(tmp.root)
        next.appendNow("r1", SequencedEvent(2, "r1", RuntimeEvent.AssistantDelta("s", "b")))
        next.appendNow("r1", SequencedEvent(3, "r1", RuntimeEvent.SessionCompleted("s")))
        assertEquals(listOf(1L, 2L, 3L), FileRunJournal(tmp.root).eventsAfterNow("r1", 0).map { it.seq })
    }

    @Test fun rvH6aMust1_theChatTurnMarkerRoundTrips_andIsFalseWhenAbsent() {
        val j = FileRunJournal(tmp.root)
        j.saveEngine("r1", EngineRecord("s", promptAcknowledged = true, chatTurn = true))
        assertEquals(EngineRecord("s", promptAcknowledged = true, chatTurn = true), FileRunJournal(tmp.root).loadEngine("r1"))
        File(tmp.root, "r1/engine.json").writeText("{\"session\":\"s\",\"ack\":true}")
        assertEquals(false, FileRunJournal(tmp.root).loadEngine("r1").chatTurn)
    }

    @Test fun eventsAreOnDiskBeforeAnyClose_aKilledProcessLosesNothingWritten() {
        val j = FileRunJournal(tmp.root, syncEvery = 20, syncMillis = 2_000)
        repeat(7) { j.appendNow("r1", SequencedEvent(it + 1L, "r1", RuntimeEvent.AssistantDelta("s", "x$it"))) }
        // No close, no flush: the next process reads them.
        assertEquals(7, FileRunJournal(tmp.root).eventsAfterNow("r1", 0).size)
    }

    @Test fun nativeTranscriptAndEngineRecordRoundTrip_withProviderStateKept() {
        val j = FileRunJournal(tmp.root)
        val t = listOf(
            ModelMessage.User("Ajoute un test", listOf("/i.png")),
            ModelMessage.Assistant("je lis", listOf(ToolCall("c1", "read_file", "{\"path\":\"a\"}", "sig")),
                listOf(OpaqueBlock(ToolDialect.entries.first(), "thinking", "{\"s\":1}"))),
            ModelMessage.ToolReply("c1", "read_file", "contenu", isError = false),
        )
        j.saveTranscript("r1", t)
        assertEquals(t, FileRunJournal(tmp.root).loadTranscript("r1"))
        j.saveEngine("r1", EngineRecord("sess-9", promptAcknowledged = true, parkedApprovalIds = listOf("a1")))
        assertEquals(EngineRecord("sess-9", true, listOf("a1")), FileRunJournal(tmp.root).loadEngine("r1"))
    }

    @Test fun pruneKeepsLiveRunsAndTheNewestEnded_andRefusesUnsafeIds() {
        var now = 1L
        val j = FileRunJournal(tmp.root, clock = { now++ })
        listOf("a", "b", "c").forEach { j.saveStatusNow(RunStatus(spec(it), RunState.DONE)) }
        j.saveStatusNow(RunStatus(spec("live"), RunState.RUNNING))
        j.prune(keep = 1) { it.state == RunState.RUNNING }
        assertEquals(setOf("c", "live"), j.loadNow().map { it.spec.runId }.toSet())
        assertTrue(runCatching { j.dir("../x") }.isFailure)
    }
}
