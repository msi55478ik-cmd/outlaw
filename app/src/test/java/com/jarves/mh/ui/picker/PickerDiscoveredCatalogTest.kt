package com.jarves.mh.ui.picker

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.defaultModelsForProvider
import com.jarves.mh.ui.readyState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * P2 (RV-P M1): the picker's Claude Code / DeepSeek models are the provider's list as discovered from its API and
 * persisted per provider (the same list « Moteurs » reads) — never the upstream hardcoded catalog with retired ids.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PickerDiscoveredCatalogTest {
    private val discovered = listOf(DiscoveredModel("claude-sonnet-4-5", "Claude Sonnet 4.5"), DiscoveredModel("claude-opus-4-1"))

    private fun claudeState(cache: Map<ProviderKind, List<DiscoveredModel>>) = readyState(false).copy(
        agentKind = AgentKind.CLAUDE_CODE,
        provider = ProviderProfile(ProviderKind.ANTHROPIC).copy(model = ""),
        discoveredModels = cache,
    )

    @Test
    fun providerListIsTheDiscoveredOne() {
        val body = buildPickerState(pickerInputsFor(claudeState(mapOf(ProviderKind.ANTHROPIC to discovered)), allPickerRows(EngineId.CLAUDE_CODE), emptyList())).body
        body as PickerBody.Provider
        assertEquals(listOf("claude-sonnet-4-5", "claude-opus-4-1"), body.models.map { it.id })
        assertTrue(body.discovered)
        assertFalse(body.models.any { it.id.startsWith("claude-3") })
    }

    @Test
    fun nothingDiscoveredMeansNoHardcodedRetiredIds() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val hardcoded = defaultModelsForProvider(ProviderKind.ANTHROPIC, ctx).map { it.id }.toSet()
        val body = buildPickerState(pickerInputsFor(claudeState(emptyMap()), allPickerRows(EngineId.CLAUDE_CODE), emptyList())).body
        body as PickerBody.Provider
        assertTrue(body.models.isEmpty())
        assertFalse(body.discovered)
        assertTrue(body.models.none { it.id in hardcoded })
    }

    @Test
    fun discoveredListIsPersistedPerProvider() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        AppPreferences(ctx).saveDiscoveredModels(ProviderKind.ANTHROPIC, discovered)
        val reread = AppPreferences(ctx)
        assertEquals(discovered, reread.discoveredModels(ProviderKind.ANTHROPIC))
        assertTrue(reread.discoveredModels(ProviderKind.DEEPSEEK).isEmpty())
        assertEquals(setOf(ProviderKind.ANTHROPIC), reread.allDiscoveredModels().keys)
    }
}
