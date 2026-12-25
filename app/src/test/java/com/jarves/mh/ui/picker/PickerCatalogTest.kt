package com.jarves.mh.ui.picker

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.ui.composer.composerEngineLabel
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineRowState
import com.jarves.mh.ui.engines.defaultModelsForProvider
import com.jarves.mh.ui.groupModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

internal fun pickerRow(id: EngineId, connection: EngineConnection, installed: Boolean = true, active: Boolean = false) = EngineRowState(
    id = id, builtIn = id == EngineId.OUTLAW, installed = installed, version = null, pinnedVersion = null, updateTo = null,
    connection = connection, active = active, installing = false, updating = false, preview = false,
)

internal fun allPickerRows(active: EngineId) = listOf(
    pickerRow(EngineId.OUTLAW, EngineConnection.CONNECTED, active = active == EngineId.OUTLAW),
    pickerRow(EngineId.ANTIGRAVITY, EngineConnection.ACCOUNT_BLOCKED, active = active == EngineId.ANTIGRAVITY),
    pickerRow(EngineId.CLAUDE_CODE, EngineConnection.CONNECTED, active = active == EngineId.CLAUDE_CODE),
    pickerRow(EngineId.DEEPSEEK, EngineConnection.TO_CONNECT, active = active == EngineId.DEEPSEEK),
    pickerRow(EngineId.OPENCODE, EngineConnection.NOT_APPLICABLE),
    pickerRow(EngineId.CURSOR, EngineConnection.TO_CONNECT, installed = false),
    pickerRow(EngineId.COPILOT, EngineConnection.CONNECTED, active = active == EngineId.COPILOT),
    // v2e: the two « expérimental » engines, not installed.
    pickerRow(EngineId.HERMES, EngineConnection.TO_CONNECT, installed = false),
    pickerRow(EngineId.OPENCLAW, EngineConnection.TO_CONNECT, installed = false),
    // v22-gem (beta 4): Gemini CLI, the tenth engine of Moteurs, so the picker the app builds from those rows lists it too.
    pickerRow(EngineId.GEMINI_CLI, EngineConnection.TO_CONNECT, installed = false),
    // 0.2.1 (Guest, 2 Nov « ajoute codex »): Codex, the eleventh row of Moteurs, not installed.
    pickerRow(EngineId.CODEX, EngineConnection.TO_CONNECT, installed = false),
)

internal val pickerKeysSample = listOf(
    ProviderKey("gemini:perso", ProviderId.GEMINI, "Perso", "4f2a", "", KeyStatus.OK),
    ProviderKey("deepseek:boulot", ProviderId.DEEPSEEK, "Boulot", "91c0", "", KeyStatus.NO_QUOTA),
    ProviderKey("openai:old", ProviderId.OPENAI, "Ancienne", "0000", "", KeyStatus.INVALID),
)

/** Lane P: the picker lists every engine with its real state and, per engine, the models its own catalog holds. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PickerCatalogTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun everyEngineIsListedInTheMoteursOrderWithItsAction() {
        val s = buildPickerState(PickerInputs(allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE))
        assertEquals(EngineId.entries.toList(), s.engines.map { it.id })
        assertEquals(EngineId.CLAUDE_CODE, s.active)
        assertEquals(listOf(EngineId.CLAUDE_CODE), s.engines.filter { it.active }.map { it.id })
        val actions = s.engines.associate { it.id to it.action }
        assertEquals(PickerAction.USE, actions[EngineId.OUTLAW])
        assertEquals(PickerAction.CONNECT, actions[EngineId.ANTIGRAVITY])
        assertEquals(PickerAction.CONNECT, actions[EngineId.DEEPSEEK])
        assertEquals(PickerAction.MANAGE, actions[EngineId.OPENCODE])
        assertEquals(PickerAction.INSTALL, actions[EngineId.CURSOR])
        assertEquals(PickerAction.USE, actions[EngineId.COPILOT])
        assertEquals(PickerAction.INSTALL, actions[EngineId.HERMES])
        assertEquals(PickerAction.INSTALL, actions[EngineId.OPENCLAW])
        assertEquals(PickerAction.INSTALL, actions[EngineId.GEMINI_CLI])
        assertEquals(PickerAction.INSTALL, actions[EngineId.CODEX])
    }

    @Test fun antigravityShowsAgysLiveList() {
        val live = listOf("gemini-3-pro-high", "gemini-3-pro-low", "gemini-3-flash")
        val s = buildPickerState(
            PickerInputs(allPickerRows(EngineId.ANTIGRAVITY), AgentKind.ANTIGRAVITY, agyModels = live, agyModel = "gemini-3-flash"),
        )
        val body = s.body as PickerBody.Antigravity
        assertEquals(groupModels(live).size, body.families)
        assertEquals("gemini-3-flash", body.selected)
    }

    @Test fun claudeCodeListsItsProvidersRealCatalogAndTheSavedModel() {
        val catalog = defaultModelsForProvider(ProviderKind.ANTHROPIC, context)
        assertTrue(catalog.isNotEmpty())
        val profile = ProviderProfile(ProviderKind.ANTHROPIC, model = catalog.last().id)
        val body = buildPickerState(
            PickerInputs(allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE, provider = profile, providerModels = catalog),
        ).body as PickerBody.Provider
        assertEquals(catalog.map { it.id }, body.models.map { it.id })
        assertEquals(catalog.last().id, body.selected)
    }

    @Test fun aCustomModelIdIsKeptFirst() {
        val catalog = defaultModelsForProvider(ProviderKind.ANTHROPIC, context)
        val profile = ProviderProfile(ProviderKind.ANTHROPIC, model = "my-own-model")
        val body = buildPickerState(
            PickerInputs(allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE, provider = profile, providerModels = catalog),
        ).body as PickerBody.Provider
        assertEquals("my-own-model", body.models.first().id)
        assertEquals(catalog.size + 1, body.models.size)
    }

    @Test fun outlawListsItsUsableKeysAndCursorPicksItsOwnModel() {
        val outlaw = buildPickerState(PickerInputs(allPickerRows(EngineId.OUTLAW), AgentKind.OUTLAW, outlawKeys = pickerKeysSample)).body
        assertEquals(listOf("gemini:perso", "deepseek:boulot"), (outlaw as PickerBody.Outlaw).keys.map { it.alias })
        val copilot = buildPickerState(PickerInputs(allPickerRows(EngineId.COPILOT), AgentKind.COPILOT)).body
        assertEquals(PickerBody.Managed(EngineId.COPILOT), copilot)
    }

    @Test fun composerChipNamesTheEngineAndTheModelThatRuns() {
        assertEquals("Claude Code · claude-x", composerEngineLabel(AgentKind.CLAUDE_CODE, ProviderProfile(ProviderKind.ANTHROPIC, model = "claude-x")))
        assertEquals("Outlaw", composerEngineLabel(AgentKind.OUTLAW, null))
        assertEquals("Cursor", composerEngineLabel(AgentKind.CURSOR, null))
    }

    @Test fun pickerTapsReachTheRealActions() {
        val used = mutableListOf<EngineId>(); val opened = mutableListOf<EngineId>(); val models = mutableListOf<String>()
        val catalog = defaultModelsForProvider(ProviderKind.ANTHROPIC, context)
        val state = buildPickerState(
            PickerInputs(
                allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE,
                provider = ProviderProfile(ProviderKind.ANTHROPIC, model = catalog.first().id), providerModels = catalog,
            ),
        )
        compose.setContent {
            com.jarves.mh.ui.theme.PocketTheme {
                ModelPickerContent(state, PickerActions(onUseEngine = { used += it }, onOpenEngine = { opened += it }, onSelectProviderModel = { models += it })) {}
            }
        }
        // v2i: the engines are a page of the sheet, opened from the compact « Moteur » row; using one returns to the main page.
        compose.onNodeWithTag("picker_engine_row").performClick()
        compose.onNodeWithTag("picker_connect_DEEPSEEK").performScrollTo().performClick()
        compose.onNodeWithTag("picker_install_CURSOR").performScrollTo().performClick()
        compose.onNodeWithTag("picker_engine_OUTLAW").performScrollTo().performClick()
        compose.onNodeWithTag("picker_engine_row").assertExists()
        // The models are a page too, opened from the « Modèle » row; a pick returns to the main page.
        compose.onNodeWithTag("picker_model_row").performClick()
        compose.onNodeWithTag("picker_model_${catalog.last().id}").performScrollTo().performClick()
        compose.onNodeWithTag("picker_model_row").assertExists()
        assertEquals(listOf(EngineId.OUTLAW), used)
        assertEquals(listOf(EngineId.DEEPSEEK, EngineId.CURSOR), opened)
        assertEquals(listOf(catalog.last().id), models)
    }
}
