package com.jarves.mh.outlaw

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.EvalScore
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.RequestShape
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ToolDialect
import com.jarves.mh.outlaw.provider.TuningRule
import com.jarves.mh.outlaw.testing.FakeModelProfiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HX0b contract test (NATIVE_HARNESS.md §7.3): profiles are picked per provider + model, shape each step model-natively
 * (dialect, thinking per task, cache key, parallel calls, structured output) with a byte-stable system prefix, roll back
 * in one call, and the bench keeps a change only when the score rises. Pure JVM.
 */
class ModelProfileContractTest {
    private val claude = FakeModelProfiles.profile(
        "claude", ProviderId.ANTHROPIC, listOf(""), edit = EditStyle.STR_REPLACE, cache = CacheStrategy.EXPLICIT_BREAKPOINTS,
    )
    private val geminiDefault = FakeModelProfiles.profile("gemini", ProviderId.GEMINI, listOf(""))
    private val geminiPro = FakeModelProfiles.profile("gemini-pro", ProviderId.GEMINI, listOf("gemini-3-pro"), structured = false)
    private val geminiProV2 = FakeModelProfiles.profile("gemini-pro", ProviderId.GEMINI, listOf("gemini-3-pro"), version = 2, structured = false)
    private val codex = FakeModelProfiles.profile(
        "codex", ProviderId.OPENAI, listOf(""), edit = EditStyle.APPLY_PATCH, cache = CacheStrategy.IMPLICIT_KEYED,
    )
    private val profiles = FakeModelProfiles(listOf(claude, geminiDefault, geminiPro, geminiProV2, codex))

    private val editTool = ToolSpec("edit_file", "edit", "{}", ToolAccess.WRITE)
    private fun request() = ModelRequest(
        model = "m",
        system = "",
        messages = listOf(ModelMessage.User("Corrige le test"), ModelMessage.Assistant("Je regarde.")),
        tools = listOf(editTool),
    )

    @Test
    fun picksMostSpecificProfileThenProviderDefaultAndNativeDialects() {
        assertEquals("gemini-pro", profiles.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-3-pro-preview", "k")).id)
        assertEquals("gemini", profiles.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-3-flash", "k")).id)
        assertEquals(ToolDialect.ANTHROPIC_MESSAGES, ToolDialect.nativeFor(ProviderId.ANTHROPIC))
        assertEquals(ToolDialect.OPENAI_RESPONSES, ToolDialect.nativeFor(ProviderId.OPENAI))
        assertEquals(ToolDialect.GEMINI_FUNCTIONS, ToolDialect.nativeFor(ProviderId.GEMINI))
        for (p in listOf(ProviderId.DEEPSEEK, ProviderId.OPENROUTER, ProviderId.OPENAI_COMPATIBLE)) {
            assertEquals(ToolDialect.OPENAI_CHAT_COMPAT, ToolDialect.nativeFor(p))
        }
        assertEquals("str_replace_based_edit_tool", claude.wireName(editTool))
        assertEquals("edit_file", codex.wireName(editTool))
    }

    @Test
    fun shapeIsModelNativeAndKeepsTheSystemPrefixByteStable() {
        val a = claude.shape(request(), TaskKind.DEBUG, "# OUTLAW.md\nrègles", cacheKey = "p1:claude")
        val b = claude.shape(request(), TaskKind.EDIT, "# OUTLAW.md\nrègles", cacheKey = "p1:claude")
        assertEquals(a.system, b.system)
        assertTrue(a.system.startsWith(claude.systemPrompt))
        assertEquals("high", a.effort)
        assertEquals(16_384, a.shape.thinking.budgetTokens)
        assertEquals("medium", b.effort)
        assertEquals(CacheStrategy.EXPLICIT_BREAKPOINTS, a.shape.cache)
        assertEquals("p1:claude", a.shape.cacheKey)
        assertEquals(1, a.shape.cacheablePrefixMessages)
        assertEquals("claude@1", a.shape.profileId)
        assertTrue(a.shape.parallelToolCalls)

        val chat = claude.shape(request(), TaskKind.CHAT, "", cacheKey = "p1:claude", schema = """{"type":"object"}""")
        assertNull(chat.effort)
        assertEquals("""{"type":"object"}""", chat.shape.responseSchema)
        val noSchema = geminiPro.shape(request(), TaskKind.PLAN, "", cacheKey = null, schema = """{"type":"object"}""")
        assertNull(noSchema.shape.responseSchema)
        assertEquals(RequestShape.DEFAULT, request().shape)
    }

    @Test
    fun rollbackAndTuningRuleKeepOnlyARisingScore() = runBlocking {
        val cfg = ProviderConfig(ProviderId.GEMINI, "gemini-3-pro", "k")
        assertEquals(2, profiles.profileFor(cfg).version)
        assertEquals(listOf(1, 2), profiles.history("gemini-pro").map { it.version })
        assertTrue(profiles.activate("gemini-pro", 1))
        assertEquals(1, profiles.profileFor(cfg).version)
        assertFalse(profiles.activate("gemini-pro", 9))

        fun score(v: Int, mb: Double, vararg pass: Boolean) =
            EvalScore("gemini-pro", v, pass.withIndex().associate { "t${it.index}" to it.value }, mb, 1_000)
        val cur = score(1, 10.0, true, true, false)
        assertTrue(TuningRule.keeps(cur, score(2, 12.0, true, true, true)))
        assertFalse(TuningRule.keeps(cur, score(2, 9.5, true, true, false)))
        assertTrue(TuningRule.keeps(cur, score(2, 8.0, true, true, false)))
        assertFalse(TuningRule.keeps(cur, score(2, 1.0, false, true, true)))
        assertFalse(TuningRule.keeps(cur, score(2, 1.0, false, true, true), mustKeep = setOf("t0")))
        assertFalse(TuningRule.keeps(cur, score(2, 1.0, true, false, true), mustKeep = setOf("t1")))
        assertFalse(TuningRule.keeps(cur, EvalScore("gemini-pro", 2, mapOf("x" to true), 1.0, 1)))
    }
}
