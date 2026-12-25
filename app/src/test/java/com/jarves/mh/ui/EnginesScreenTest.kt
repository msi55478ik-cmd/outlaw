package com.jarves.mh.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import android.os.Looper
import org.robolectric.Shadows.shadowOf
import org.junit.Assert.assertNotNull
import com.jarves.mh.harness.AgyAccountBlock
import com.jarves.mh.model.AgentKind
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import com.jarves.mh.runtime.AgentUpdateInfo
import com.jarves.mh.runtime.AgyPin
import com.jarves.mh.runtime.acp.AcpEngines
import com.jarves.mh.ui.engines.EnginesScreen
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.jarves.mh.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@Composable
internal fun EnginesUnderTest(
    state: AppUiState,
    onInstall: (AgentKind) -> Unit = {},
    onUpdate: (AgentKind) -> Unit = {},
    onSelect: (AgentKind) -> Unit = {},
    acpAuth: AcpAuthActions = AcpAuthActions(),
    outlawKeys: OutlawKeyActions = OutlawKeyActions(),
    agyKeyActions: AgyKeyActions = AgyKeyActions(),
    providerConfigured: (AgentKind) -> Boolean = { false },
    initiallyOpen: Boolean = true,
    onSwitchAgy: (() -> Unit)? = null,
) = EnginesScreen(
    state = state,
    onSaveProvider = { _, _ -> },
    onDiscoverModels = { _, _ -> error("unused") },
    onValidateProvider = { _, _, _ -> error("unused") },
    onPing = {},
    getSavedApiKey = { "" },
    getSavedApiKeys = { emptyList() },
    onAddApiKey = { _, _, _ -> emptyList() },
    onActivateApiKey = { _, _ -> emptyList() },
    onRemoveApiKey = { _, _ -> emptyList() },
    onSelectAgent = onSelect,
    onInstallAgent = onInstall,
    onUpdateAgent = onUpdate,
    agyKeyActions = agyKeyActions,
    onSwitchAntigravityAccount = onSwitchAgy,
    acpAuth = acpAuth,
    outlawKeys = outlawKeys,
    providerConfigured = providerConfigured,
    initiallyOpen = initiallyOpen,
)

internal fun s1Key(alias: String, provider: ProviderId, status: KeyStatus) =
    ProviderKey(alias, provider, "Perso", "1234", provider.defaultBaseUrl, status)

/** Lane S1 « Moteurs »: one list, real states, and each engine's own flow reached from its row (fakes of the controllers). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class EnginesScreenTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private fun str(id: Int, vararg args: Any) = ApplicationProvider.getApplicationContext<android.content.Context>().getString(id, *args)
    private fun scrollTo(text: String) {
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(text, substring = true))
        compose.waitForIdle()
    }
    // DRFIX6 (DR-UXA MUST 8): row titles show the name with no-break spaces (« Claude Code » never splits).
    private fun shown(brand: String) = com.jarves.mh.ui.design.keepTogether(brand)
    private fun tapRow(brand: String) { scrollTo(shown(brand)); compose.onAllNodesWithText(shown(brand))[0].performClick(); compose.waitForIdle() }

    @Test fun oneListOfSevenEnginesUnderTheMoteursTitle() {
        compose.setContent { ScreenshotFrame(false) { EnginesUnderTest(readyState(false).copy(agentKind = AgentKind.OUTLAW), initiallyOpen = false) } }
        compose.onNodeWithText(str(R.string.engines_title)).assertExists()
        listOf("Outlaw", "Antigravity", "Claude Code", "DeepSeek", "OpenCode", "Cursor", "Copilot").forEach { brand ->
            scrollTo(shown(brand))
            assertTrue(brand, compose.onAllNodesWithText(shown(brand)).fetchSemanticsNodes().isNotEmpty())
        }
    }

    @Test fun antigravity403CardOffersVerifyAndGeminiKey() {
        var expanded: Boolean? = null
        compose.setContent {
            var st by remember {
                mutableStateOf(
                    readyState(false).copy(
                        agentKind = AgentKind.ANTIGRAVITY,
                        installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to AgyPin.VERSION),
                        antigravityAccountBlock = AgyAccountBlock(url = null, raw = "403 PERMISSION_DENIED: VALIDATION_REQUIRED"),
                    ),
                )
            }
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    st,
                    agyKeyActions = AgyKeyActions(onExpand = { expanded = it; st = st.copy(agyKey = st.agyKey.copy(expanded = it)) }),
                )
            }
        }
        assertTrue(compose.onAllNodesWithText(str(R.string.engine_state_account_blocked), substring = true).fetchSemanticsNodes().isNotEmpty())
        scrollTo(str(R.string.fl5_block_verify))
        compose.onAllNodesWithText(str(R.string.fl5_block_verify))[0].assertExists()
        scrollTo(str(R.string.fl8_use_key))
        compose.onAllNodesWithText(str(R.string.fl8_use_key))[0].performClick()
        compose.waitForIdle()
        assertEquals(true, expanded)
        // RV-S1 SHOULD 7: the visible result, not only the callback — the Gemini key field is on screen.
        assertKeyFieldShown()
    }

    private fun assertKeyFieldShown() {
        scrollTo(str(R.string.fl6_key_field_label))
        assertTrue(compose.onAllNodesWithText(str(R.string.fl6_key_field_label), substring = true).fetchSemanticsNodes().isNotEmpty())
    }

    /** Outlaw is the engine in use; Antigravity is installed and Google refused its account earlier (the committed list golden's state). */
    private fun agy403NotInUse() = readyState(false).copy(
        agentKind = AgentKind.OUTLAW,
        installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to AgyPin.VERSION),
        antigravityAuth = AntigravityAuthState(status = AntigravityAuthStatus.SIGNED_IN, accountEmail = "moi@example.com"),
        antigravityAccountBlock = AgyAccountBlock(url = null, raw = "403 PERMISSION_DENIED: VALIDATION_REQUIRED"),
    )

    /** RV-S1 MUST 1 (fails on 2b2ad04): « Utiliser une clé API Gemini » on a row NOT in use showed nothing. */
    @Test fun antigravity403WhenNotInUseGeminiKeyOpensTheKeyField() {
        val calls = mutableListOf<String>()
        compose.setContent {
            var st by remember { mutableStateOf(agy403NotInUse()) }
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    st,
                    initiallyOpen = false,
                    onSelect = { calls += "select:$it"; st = st.copy(agentKind = it) },
                    agyKeyActions = AgyKeyActions(onExpand = { st = st.copy(agyKey = st.agyKey.copy(expanded = it)) }),
                )
            }
        }
        tapRow("Antigravity")
        scrollTo(str(R.string.fl8_use_key))
        compose.onAllNodesWithText(str(R.string.fl8_use_key))[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("select:ANTIGRAVITY"), calls)
        assertKeyFieldShown()
    }

    /**
     * RV-S1 MUST 1 (fails on 2b2ad04): the card's « Changer de compte » (switchAntigravityAccount: signs out of Google, then starts
     * a new sign-in) on a row NOT in use signed the person out with no sign-in UI on screen. Now Antigravity becomes the engine
     * first, then the switch runs, and the sign-in URL + code field are on screen. (« Vérifier mon compte » itself opens
     * Google's page in the browser and works from any state.) The fake switch follows the view model's « Moteurs » contract
     * (switchAntigravityAccount(onlyWhenInUse = true): no sign-out unless Antigravity is in use).
     */
    @Test fun antigravity403WhenNotInUseSwitchAccountLeadsToTheSignInOnScreen() {
        val calls = mutableListOf<String>()
        compose.setContent {
            var st by remember { mutableStateOf(agy403NotInUse()) }
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    st,
                    initiallyOpen = false,
                    onSelect = { calls += "select:$it"; st = st.copy(agentKind = it) },
                    onSwitchAgy = {
                        calls += "switch:${st.agentKind}"
                        if (st.agentKind == AgentKind.ANTIGRAVITY) {
                            st = st.copy(
                                antigravityAccountBlock = null,
                                antigravityAuth = AntigravityAuthState(
                                    status = AntigravityAuthStatus.AWAITING_CODE,
                                    authorizationUrl = "https://accounts.google.com/o/oauth2/v2/auth?client_id=x",
                                ),
                            )
                        }
                    },
                )
            }
        }
        tapRow("Antigravity")
        scrollTo(str(R.string.fl5_block_switch))
        compose.onAllNodesWithText(str(R.string.fl5_block_switch))[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("select:ANTIGRAVITY", "switch:ANTIGRAVITY"), calls)
        scrollTo(str(R.string.st_one_time_auth_code))
        assertTrue(compose.onAllNodesWithText(str(R.string.st_one_time_auth_code), substring = true).fetchSemanticsNodes().isNotEmpty())
        assertTrue(compose.onAllNodesWithText(str(R.string.st_copy_google_signin_url)).fetchSemanticsNodes().isNotEmpty())
    }

    /** RV-S1 MUST 1, the view model side: from « Moteurs », no sign-out while Antigravity is not the engine in use. */
    @Test fun moteursSwitchAccountNeverSignsOutWhileAntigravityIsNotInUse() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val vm = MainViewModel(app)
        vm.selectAgent(AgentKind.OUTLAW)
        vm.noteAccountNotEligible("403 PERMISSION_DENIED: VALIDATION_REQUIRED")
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(AgentKind.OUTLAW, vm.state.value.agentKind)
        assertNotNull(vm.state.value.antigravityAccountBlock)
        vm.switchAntigravityAccount(onlyWhenInUse = true)
        shadowOf(Looper.getMainLooper()).idle()
        // Nothing ran: still Outlaw, the card is still there (the switch clears it only after a sign-out).
        assertEquals(AgentKind.OUTLAW, vm.state.value.agentKind)
        assertNotNull(vm.state.value.antigravityAccountBlock)
    }

    @Test fun notInstalledEngineInstallsFromItsRow() {
        val installed = mutableListOf<AgentKind>()
        compose.setContent { ScreenshotFrame(false) { EnginesUnderTest(readyState(false).copy(agentKind = AgentKind.OUTLAW), onInstall = { installed += it }, initiallyOpen = false) } }
        tapRow("Cursor")
        val install = str(R.string.engine_action_install, "Cursor")
        scrollTo(install)
        compose.onNodeWithText(install).performClick()
        compose.waitForIdle()
        assertEquals(listOf(AgentKind.CURSOR), installed)
    }

    @Test fun installedEngineBecomesTheOneInUseAndUpdatesToItsPinnedBuild() {
        val selected = mutableListOf<AgentKind>()
        val updated = mutableListOf<AgentKind>()
        compose.setContent {
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    readyState(false).copy(
                        agentKind = AgentKind.OUTLAW,
                        installedAgentVersions = mapOf(AgentKind.CLAUDE_CODE to "2.1.200"),
                        agentUpdates = mapOf(AgentKind.CLAUDE_CODE to AgentUpdateInfo("2.1.200", "2.1.263")),
                    ),
                    onSelect = { selected += it },
                    onUpdate = { updated += it },
                    initiallyOpen = false,
                )
            }
        }
        tapRow("Claude Code")
        val use = str(R.string.engine_action_use, "Claude Code")
        scrollTo(use); compose.onNodeWithText(use).performClick()
        // beta2 gauntlet R2 (design S1): the version is an LTR isolate, so it reads right inside Arabic copy.
        val update = str(R.string.engine_action_update)
        scrollTo(update); compose.onNodeWithText(update).performClick()
        compose.waitForIdle()
        assertEquals(listOf(AgentKind.CLAUDE_CODE), selected)
        assertEquals(listOf(AgentKind.CLAUDE_CODE), updated)
    }

    @Test fun outlawRowKeepsTheKeysCardAndRecheck() {
        val rechecked = mutableListOf<String>()
        compose.setContent {
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    readyState(false).copy(agentKind = AgentKind.OUTLAW),
                    outlawKeys = OutlawKeyActions(keys = listOf(s1Key("gemini:1", ProviderId.GEMINI, KeyStatus.INVALID)), onRecheck = { rechecked += it }),
                )
            }
        }
        assertTrue(compose.onAllNodesWithText(str(R.string.engine_state_key_refused), substring = true).fetchSemanticsNodes().isNotEmpty())
        val recheck = str(R.string.outlaw_keys_recheck)
        scrollTo(recheck)
        compose.onAllNodesWithText(recheck)[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf("gemini:1"), rechecked)
    }

    @Test fun cursorSignInStartsTheAcpLoginForCursor() {
        val started = mutableListOf<AgentKind>()
        compose.setContent {
            ScreenshotFrame(false) {
                EnginesUnderTest(
                    readyState(false).copy(agentKind = AgentKind.OUTLAW, installedAgentVersions = mapOf(AgentKind.CURSOR to AcpEngines.CURSOR_VERSION)),
                    acpAuth = AcpAuthActions(onStartLogin = { started += it }),
                    initiallyOpen = false,
                )
            }
        }
        tapRow("Cursor")
        val signIn = str(R.string.acp_auth_start_login)
        scrollTo(signIn)
        compose.onAllNodesWithText(signIn)[0].performClick()
        compose.waitForIdle()
        assertEquals(listOf(AgentKind.CURSOR), started)
    }
}
