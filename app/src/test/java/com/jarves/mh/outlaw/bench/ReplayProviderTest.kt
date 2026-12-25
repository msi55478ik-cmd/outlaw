package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.core.FinishReason
import com.jarves.mh.outlaw.core.ModelEvent
import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplayProviderTest {
    private val json = """{"task":"t","variants":[
        {"name":"tuned","when":{"systemContains":["ASK FIRST"]},"turns":[{"text":"Lequel ?"}]},
        {"name":"plain","turns":[{"calls":[{"name":"write_file","args":{"file_path":"a.txt","content":"x"}}],"usage":{"in":10,"out":3}},{"text":"fait"}]}]}"""
    private val config = ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "m", "k")

    private fun req(system: String, assistants: Int) = ModelRequest(
        "m", system,
        listOf<ModelMessage>(ModelMessage.User("go")) + List(assistants) { ModelMessage.Assistant("") },
        emptyList(),
    )

    @Test fun defaultVariantReplaysToolCallsThenText() = runBlocking {
        val p = ReplayProvider(config, ReplayProvider.Recording.parse(json))
        val first = p.stream(req("sys", 0)).toList()
        assertEquals(ModelEvent.Usage(10, 3), first.first())
        assertEquals(ModelEvent.ToolCallStart("r0-0", "write_file"), first[1])
        assertTrue((first[2] as ModelEvent.ToolCallArgs).fragment.contains("a.txt"))
        assertEquals(ModelEvent.Finished(FinishReason.TOOL_USE), first.last())
        val second = p.stream(req("sys", 1)).toList()
        assertTrue(second.contains(ModelEvent.TextDelta("fait")))
        assertEquals(ModelEvent.Finished(FinishReason.END_TURN), second.last())
        val past = p.stream(req("sys", 5)).toList()
        assertEquals(ModelEvent.Finished(FinishReason.END_TURN), past.last())
        assertEquals("plain", p.variantName)
    }

    @Test fun variantFollowsTheSystemPromptAndStaysForTheRun() = runBlocking {
        val p = ReplayProvider(config, ReplayProvider.Recording.parse(json))
        val ev = p.stream(req("rules\n- ASK FIRST", 0)).toList()
        assertTrue(ev.contains(ModelEvent.TextDelta("Lequel ?")))
        assertEquals("tuned", p.variantName)
        p.stream(req("other", 1)).toList()
        assertEquals("tuned", p.variantName)
    }

    @Test fun shippedRecordingsCoverEveryTaskAndTheTunerLine() {
        val recs = BenchTestKit().let { k -> k.recordings().also { k.close() } }
        assertEquals(BenchTasks.ALL.map { it.id }.toSet(), recs.keys)
        val conditional = recs.values.flatMap { it.variants }.flatMap { it.systemContains }.toSet()
        assertEquals(setOf(ProfileTuner.PROMPT_VERIFY.line), conditional)
    }
}
