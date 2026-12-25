package com.jarves.mh.outlaw.context

import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * PERF127 G6 + RV-127 S3: the context reserve is the max_tokens the request really asks for (answer + thinking budget
 * only when thinking is on, capped at 64 000), half the window at most; unknown and other models keep 8 192.
 * Reached by reflection so that on aecf7698 these tests fail red.
 */
class Perf127OutputReserveTest {
    private val obj by lazy { Class.forName("com.jarves.mh.outlaw.context.OutputReserve").getField("INSTANCE").get(null) }
    private fun reserve(id: ProviderId, model: String, window: Int, thinking: Int?): Int =
        obj.javaClass.methods.first { it.name == "tokensFor" && it.parameterCount == 4 }.invoke(obj, ProviderConfig(id, model, "k"), window, 8_192, thinking) as Int
    private fun budgetOf(profile: ModelProfile): Int? =
        obj.javaClass.methods.first { it.name == "thinkingBudgetOf" && it.parameterCount == 1 }.invoke(obj, profile) as Int?
    private fun profile(thinking: Map<TaskKind, ThinkingSetting>) = ModelProfile(
        id = "claude", version = 1, provider = ProviderId.ANTHROPIC, modelPrefixes = listOf("claude-"),
        dialect = ToolDialect.ANTHROPIC_MESSAGES, editStyle = EditStyle.STR_REPLACE, systemPrompt = "", promptSources = emptyList(),
        cache = CacheStrategy.EXPLICIT_BREAKPOINTS, thinkingByTask = thinking, parallelToolCalls = false, structuredOutputs = false,
    )

    @Test
    fun claudeReservesTheThinkingBudgetOnlyWhenThinkingIsOn() {
        assertEquals("thinking off → the plain answer", 8_192, reserve(ProviderId.ANTHROPIC, "claude-sonnet-4-5", 200_000, null))
        assertEquals("a budget under 1 024 is no thinking", 8_192, reserve(ProviderId.ANTHROPIC, "claude-sonnet-4-5", 200_000, 512))
        assertEquals(8_192 + 16_384, reserve(ProviderId.ANTHROPIC, "claude-sonnet-4-5", 200_000, 16_384))
        assertEquals(8_192 + 2_048, reserve(ProviderId.ANTHROPIC, "claude-opus-4-7", 200_000, 2_048))
        assertEquals("capped at the codec's 64 000", 64_000, reserve(ProviderId.ANTHROPIC, "claude-opus-4-7", 200_000, 100_000))
    }

    @Test
    fun modelsWithoutThinkingAndUnknownModelsKeep8192() {
        assertEquals(8_192, reserve(ProviderId.ANTHROPIC, "claude-3-5-sonnet-20241022", 200_000, 16_384))
        assertEquals(8_192, reserve(ProviderId.GEMINI, "gemini-2.5-pro", 1_000_000, 16_384))
        assertEquals(8_192, reserve(ProviderId.DEEPSEEK, "deepseek-chat", 64_000, null))
        assertEquals(8_192, reserve(ProviderId.OPENAI_COMPATIBLE, "some-unknown-model", 128_000, 16_384))
    }

    @Test
    fun theReserveNeverTakesMoreThanHalfTheWindow() {
        assertEquals(50_000, reserve(ProviderId.ANTHROPIC, "claude-sonnet-4-5", 100_000, 64_000))
        assertEquals(5_000, reserve(ProviderId.GEMINI, "gemma-3", 10_000, null))
    }

    @Test
    fun theProfileSaysWhetherThinkingIsOn() {
        assertNull(budgetOf(profile(emptyMap())))
        assertNull(budgetOf(profile(mapOf(TaskKind.CHAT to ThinkingSetting.OFF, TaskKind.EDIT to ThinkingSetting(null, null)))))
        assertEquals(16_384, budgetOf(profile(mapOf(TaskKind.CHAT to ThinkingSetting("low"), TaskKind.DEBUG to ThinkingSetting("high")))))
        assertEquals(30_000, budgetOf(profile(mapOf(TaskKind.PLAN to ThinkingSetting("medium", 30_000)))))
    }
}
