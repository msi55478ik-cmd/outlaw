package com.jarves.mh.outlaw.profile

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.core.ModelRequest
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.CacheStrategy
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.TaskKind
import com.jarves.mh.outlaw.provider.ThinkingSetting
import com.jarves.mh.outlaw.provider.ToolDialect
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OutlawProfilesTest {
    /** Unit tests run with the module dir as working dir; the prompts are the real shipped assets. */
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }

    private fun registry(store: ProfileStore = ProfileStore.MEMORY) = OutlawProfiles.fromDir(promptDir, store)

    @Test
    fun shippedPromptsAreOursSmallCleanedAndCited() {
        val names = listOf("claude", "codex", "gemini", "deepseek", "generic")
        names.forEach { n ->
            val raw = File(promptDir, "$n.md").readText()
            assertTrue("$n.md ≤ 2.5 kB", raw.toByteArray().size <= 2_560)
            assertTrue("$n.md says it was written by Outlaw", raw.contains("Written by Outlaw"))
        }
        val r = registry()
        listOf(ProviderId.GEMINI, ProviderId.DEEPSEEK, ProviderId.ANTHROPIC, ProviderId.OPENAI, ProviderId.OPENROUTER, ProviderId.OPENAI_COMPATIBLE).forEach { id ->
            val p = r.profileFor(ProviderConfig(id, "x", "k"))
            assertFalse(p.systemPrompt.contains("<!--"))
            assertTrue(p.systemPrompt.contains("Outlaw rules"))
            assertTrue(p.promptSources.all { it.startsWith("https://") })
            assertFalse(p.systemPrompt == OutlawProfiles.FALLBACK_PROMPT)
        }
    }

    @Test
    fun picksTheModelNativeProfilePerProviderAndPrefix() {
        val r = registry()
        val claude = r.profileFor(ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "k"))
        assertEquals("claude", claude.id)
        assertEquals(EditStyle.STR_REPLACE, claude.editStyle)
        assertEquals("str_replace_based_edit_tool", claude.toolNames["str_replace_editor"])
        assertEquals(CacheStrategy.EXPLICIT_BREAKPOINTS, claude.cache)
        val codex = r.profileFor(ProviderConfig(ProviderId.OPENAI, "gpt-5-codex", "k"))
        assertEquals(ToolDialect.OPENAI_RESPONSES, codex.dialect)
        assertEquals(EditStyle.APPLY_PATCH, codex.editStyle)
        assertNull(codex.toolNames["apply_patch"])
        val gemini = r.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-3-pro-preview", "k"))
        assertEquals("replace", gemini.toolNames["edit_file"])
        assertEquals(ThinkingSetting("minimal", 0), gemini.thinkingFor(TaskKind.CHAT))
        assertEquals("openrouter-claude", r.profileFor(ProviderConfig(ProviderId.OPENROUTER, "anthropic/claude-opus-4.5", "k")).id)
        assertEquals("openrouter-gemini", r.profileFor(ProviderConfig(ProviderId.OPENROUTER, "google/gemini-2.5-pro", "k")).id)
        assertEquals("openrouter", r.profileFor(ProviderConfig(ProviderId.OPENROUTER, "qwen/qwen3-coder", "k")).id)
        val generic = r.profileFor(ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "llama", "k"))
        assertFalse(generic.parallelToolCalls)
        assertEquals(CacheStrategy.NONE, generic.cache)
        assertEquals(ToolDialect.OPENAI_CHAT_COMPAT, r.profileFor(ProviderConfig(ProviderId.DEEPSEEK, "deepseek-reasoner", "k")).dialect)
    }

    @Test
    fun shapeKeepsTheSystemPrefixByteStableAndToolNamesResolveFromTheProfileId() {
        val r = registry()
        val p = r.profileFor(ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "k"))
        val tools = listOf(ToolSpec("str_replace_editor", "e", "{}", ToolAccess.WRITE))
        val step1 = p.shape(ModelRequest("claude-sonnet-4-5", "", listOf(ModelMessage.User("a")), tools), TaskKind.PLAN, "OUTLAW.md: règles", "proj1")
        val step2 = p.shape(ModelRequest("claude-sonnet-4-5", "", listOf(ModelMessage.User("a"), ModelMessage.Assistant("b"), ModelMessage.User("c")), tools), TaskKind.EDIT, "OUTLAW.md: règles", "proj1")
        assertEquals(step1.system, step2.system)
        assertEquals(16_384, step1.shape.thinking.budgetTokens)
        assertEquals(2, step2.shape.cacheablePrefixMessages)
        assertEquals("claude@1", step2.shape.profileId)
        assertEquals("str_replace_based_edit_tool", r.toolNamesFor(step2.shape.profileId)["str_replace_editor"])
        assertTrue(r.toolNamesFor(null).isEmpty())
    }

    @Test
    fun benchKeptVersionsPersistAndRollBackInOneTap() = runBlocking {
        val store = ProfileStore.MEMORY
        val r = registry(store)
        val base = r.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "k"))
        val v2 = r.add(base.copy(systemPrompt = base.systemPrompt + "\n- Prefer grep before reading.", thinkingByTask = base.thinkingByTask + (TaskKind.EDIT to ThinkingSetting("low", 1_024))))
        assertEquals(2, v2.version)
        assertEquals(2, r.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "k")).version)

        val reopened = registry(store)
        assertEquals(listOf(1, 2), reopened.history("gemini").map { it.version })
        val active = reopened.profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "k"))
        assertEquals(2, active.version)
        assertEquals(ThinkingSetting("low", 1_024), active.thinkingFor(TaskKind.EDIT))
        assertTrue(active.systemPrompt.endsWith("Prefer grep before reading."))

        assertTrue(reopened.activate("gemini", 1))
        assertFalse(reopened.activate("gemini", 9))
        assertEquals(1, registry(store).profileFor(ProviderConfig(ProviderId.GEMINI, "gemini-2.5-flash", "k")).version)
        assertNull(registry(store).activeVersion("nope"))
    }
}
