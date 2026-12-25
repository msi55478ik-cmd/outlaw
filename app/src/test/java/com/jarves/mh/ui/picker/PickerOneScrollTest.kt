package com.jarves.mh.ui.picker

import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.AgentKind
import com.jarves.mh.ui.AgyModelList
import com.jarves.mh.ui.ModelSheetContent
import com.jarves.mh.ui.ModelSheetState
import com.jarves.mh.ui.engines.EngineConnection
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

/**
 * v2i (Guest, 25 Oct, « Moteur et modèle » : « difficile de naviguer ») : the sheet is ONE scroll. Model, Effort and Mode
 * are no longer squeezed into a nested scroll under the engine list; every section is reached through that one container,
 * the engine list and the model list are pages of their own, and no segment label is cut. Runs in French, Arabic RTL and
 * at 150 % text.
 */
@RunWith(AndroidJUnit4::class)
abstract class PickerOneScrollTest {
    // Same rule as ScreenshotBase (B0: moving to the v2 rule is test work of its own).
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val agyModels = listOf(
        "gemini-4-argon-low", "gemini-4-argon-medium", "gemini-4-argon-high",
        "gemini-3.8-flash-low", "gemini-3.8-flash-medium", "gemini-3.8-flash-high",
        "claude-opus-5-5-low", "claude-opus-5-5-medium", "claude-opus-5-5-high",
        "claude-sonnet-5-5-low", "claude-sonnet-5-5-medium", "claude-sonnet-5-5-high", "gpt-oss-120b-medium",
    )
    /** The 9 engines (Hermes Agent and OpenClaw included), Antigravity in use with [agy] as its connection. */
    private fun rows(agy: EngineConnection = EngineConnection.CONNECTED) =
        allPickerRows(EngineId.ANTIGRAVITY).map { if (it.id == EngineId.ANTIGRAVITY) it.copy(connection = agy) else it }
    private val modes = mutableListOf<AgyMode>()
    private val efforts = mutableListOf<String>()
    private val models = mutableListOf<String>()
    private val used = mutableListOf<EngineId>()
    private val opened = mutableListOf<EngineId>()
    private val pickerActions = PickerActions(onUseEngine = { used += it }, onOpenEngine = { opened += it })

    private fun agySheet(selected: String = "gemini-4-argon-medium", error: String? = null) =
        ModelSheetState(agyModels, selected, "medium", AgyMode.REVIEW, loading = false, error = error)

    /** The page content alone, seen through a 400 dp window (shorter than the page, as on a phone). */
    private fun setContent(height: Int = 400, agy: ModelSheetState = agySheet(), agyConnection: EngineConnection = EngineConnection.CONNECTED) {
        val state = buildPickerState(PickerInputs(rows(agyConnection), AgentKind.ANTIGRAVITY, agyModels = agyModels, agyModel = agy.selected))
        compose.setContent {
            PocketTheme {
                Box(Modifier.height(height.dp)) {
                    ModelPickerContent(
                        state,
                        pickerActions,
                        antigravityModels = { close -> AgyModelList(agy, onSelectModel = { models += it; close() }, onRefresh = {}) },
                    ) { openModels ->
                        ModelSheetContent(agy, {}, { efforts += it }, { modes += it }, {}, onOpenModels = openModels)
                    }
                }
            }
        }
    }

    private val verticalScrolls = SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)

    /** Nothing on screen is cut (ellipsis or overflow), by the app's own a11y audit rule; folded « En savoir plus » text excepted by that rule. */
    private fun assertNothingCut() {
        val cut = com.jarves.mh.ui.A11yAudit.truncations(compose)
        assertTrue("cut text: $cut", cut.isEmpty())
        assertNoWordBrokenInTwo()
    }

    /**
     * v2i round 2 (critic MUST 1): no line of any text ends inside a word — « claude-3-7-sonnet-2025021 » over « 9 » is
     * not ellipsised, so [com.jarves.mh.ui.A11yAudit.truncations] cannot see it. A line may end at a space, a hyphen or a
     * zero-width break, never between two letters or digits.
     */
    private fun assertNoWordBrokenInTwo() {
        val nodes = compose.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult), useUnmergedTree = true)
            .fetchSemanticsNodes()
        val broken = nodes.flatMap { node ->
            val results = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
            node.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(results)
            results.flatMap { r ->
                val text = r.layoutInput.text.text
                (0 until r.lineCount - 1).mapNotNull { line ->
                    val end = r.getLineEnd(line)
                    if (end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit()) "${text.take(end)}|${text.drop(end)}" else null
                }
            }
        }
        assertTrue("a word broken in two: $broken", broken.isEmpty())
    }

    @Test fun theMainPageIsOneScrollAndModeIsReachable() {
        setContent()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        compose.onNodeWithTag("model_picker").assert(verticalScrolls)
        // The compact rows sit at the top, visible without scrolling.
        compose.onNodeWithTag("picker_engine_row").assertIsDisplayed()
        compose.onNodeWithTag("picker_model_row").assertIsDisplayed()
        // The engine list is not on the main page any more.
        compose.onAllNodesWithTag("picker_engine_CURSOR").assertCountEquals(0)
        // Effort and every Mode segment are reached by the one scroll and take the tap.
        compose.onNodeWithTag("agy_effort_high").performScrollTo().performClick()
        compose.onNodeWithTag("agy_mode_AUTO").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithTag("agy_mode_PLAN").performScrollTo().performClick()
        compose.onNodeWithTag("agy_mode_REVIEW").assertIsSelected()
        compose.onNodeWithTag("agy_mode_desc").performScrollTo().assertIsDisplayed()
        assertNothingCut()
        assertEquals(listOf("high"), efforts)
        assertEquals(listOf(AgyMode.AUTO, AgyMode.PLAN), modes)
    }

    @Test fun theFiveEffortsOfTheDefaultModelAreNeverCut() {
        // No model chosen: agy's own default takes --effort, all five steps (« Très élevé » included).
        setContent(agy = agySheet(selected = ""))
        val five = listOf("low", "medium", "high", "xhigh", "max")
        five.forEach { compose.onNodeWithTag("agy_effort_$it").performScrollTo().assertIsDisplayed() }
        assertNothingCut()
    }

    @Test fun aRefreshErrorIsSaidOnTheMainPage() {
        setContent(agy = agySheet(error = "agy models: délai dépassé"))
        compose.onNode(androidx.compose.ui.test.hasText("agy models: délai dépassé")).performScrollTo().assertIsDisplayed()
    }

    @Test fun theEnginePageKeepsInstallAndConnectAndComesBack() {
        setContent()
        compose.onNodeWithTag("picker_engine_row").performClick()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        assertNothingCut()
        compose.onNodeWithTag("picker_install_OPENCLAW").performScrollTo().performClick()
        compose.onNodeWithTag("picker_connect_DEEPSEEK").performScrollTo().performClick()
        assertEquals(listOf(EngineId.OPENCLAW, EngineId.DEEPSEEK), opened)
        // Scrolled down the engine list, back: the main page is where it was (its top here).
        compose.onNodeWithTag("picker_back").performClick()
        compose.onNodeWithTag("picker_engine_row").assertIsDisplayed()
        compose.onNodeWithTag("agy_mode_AUTO").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("picker_engine_row").performScrollTo().performClick()
        compose.onNodeWithTag("picker_engine_CLAUDE_CODE").performScrollTo().performClick()
        assertEquals(listOf(EngineId.CLAUDE_CODE), used)
        compose.onNodeWithTag("picker_engine_row").assertExists()
    }

    @Test fun theEngineInUseThatNeedsASignInOffersIt() {
        setContent(agyConnection = EngineConnection.TO_CONNECT)
        compose.onNodeWithTag("picker_engine_row").performClick()
        compose.onNodeWithTag("picker_connect_ANTIGRAVITY").performScrollTo().performClick()
        assertEquals(listOf(EngineId.ANTIGRAVITY), opened)
    }

    @Test fun backFromAPageReturnsToWhereTheMainPageWas() {
        setContent(height = 300)
        val initial = compose.onNodeWithTag("picker_model_row").fetchSemanticsNode().positionInRoot.y
        compose.onNodeWithTag("agy_mode_AUTO").performScrollTo().assertIsDisplayed()
        // Scrolled towards Mode, the « Modèle » row is opened from where it sits; back must land on the same place.
        compose.onNodeWithTag("picker_model_row").performScrollTo()
        val before = compose.onNodeWithTag("picker_model_row").fetchSemanticsNode().positionInRoot.y
        // The page really moved: otherwise a reset to the top on back would pass unseen.
        assertTrue("the main page is scrolled: $initial -> $before", before < initial - 8f)
        compose.onNodeWithTag("picker_model_row").performClick()
        compose.onNodeWithTag("picker_back").performClick()
        compose.waitForIdle()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        val after = compose.onNodeWithTag("picker_model_row").fetchSemanticsNode().positionInRoot.y
        assertEquals("the main page keeps its scroll position across a page", before, after, 1f)
    }

    @Test fun theModelPageIsOneScrollAndAPickReturns() {
        setContent()
        compose.onNodeWithTag("picker_model_row").performClick()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        compose.onAllNodesWithTag("agy_mode_AUTO").assertCountEquals(0)
        compose.onNodeWithTag("picker_agy_refresh").performScrollTo().assertIsDisplayed()
        assertNothingCut()
        compose.onNode(androidx.compose.ui.test.hasText("claude-sonnet-5-5", substring = true) or androidx.compose.ui.test.hasText("Claude Sonnet", substring = true))
            .performScrollTo().performClick()
        assertEquals(1, models.size)
        assertTrue(models.single().startsWith("claude-sonnet-5-5"))
        compose.onNodeWithTag("agy_mode_AUTO").performScrollTo().assertIsDisplayed()
    }

    @Test fun systemBackClosesAPageBeforeTheSheet() {
        setContent()
        compose.onNodeWithTag("picker_engine_row").performClick()
        compose.onNodeWithTag("picker_back").assertExists()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onAllNodesWithTag("picker_back").assertCountEquals(0)
        compose.onNodeWithTag("picker_engine_row").assertIsDisplayed()
        // On the main page the picker leaves back to the sheet (no callback of its own stays enabled).
        assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
    }

    /** The real Material sheet: it rests half open, a swipe expands it, Mode takes the tap, back closes a page and not the sheet. */
    @Test fun theRealSheetIsOneScrollAndBackClosesThePageFirst() {
        var dismissed = false
        val agy = agySheet()
        val state = buildPickerState(PickerInputs(rows(), AgentKind.ANTIGRAVITY, agyModels = agyModels, agyModel = agy.selected))
        compose.setContent {
            PocketTheme {
                ModelPickerSheet(state, pickerActions, onDismiss = { dismissed = true }, antigravityModels = { close -> AgyModelList(agy, { close() }, {}) }) { openModels ->
                    ModelSheetContent(agy, {}, { efforts += it }, { modes += it }, {}, onOpenModels = openModels)
                }
            }
        }
        compose.waitForIdle()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        compose.onNodeWithTag("picker_engine_row").assertIsDisplayed()
        // It rests part open (Material's half-height anchor): the top of the sheet's content is well below the top.
        val windowHeight = compose.onAllNodes(androidx.compose.ui.test.isRoot()).fetchSemanticsNodes().maxOf { it.size.height }
        val restingTop = compose.onNodeWithTag("picker_engine_row").fetchSemanticsNode().positionInRoot.y
        assertTrue("rests part open: engine row at $restingTop of $windowHeight", restingTop > windowHeight * 0.3f)
        compose.onNodeWithTag("model_picker").performTouchInput { swipeUp(startY = height * 0.4f, endY = 0f) }
        compose.waitForIdle()
        // A swipe up expands it: the same row moves up by a good part of the window.
        val expandedTop = compose.onNodeWithTag("picker_engine_row").fetchSemanticsNode().positionInRoot.y
        assertTrue("a swipe expands it: $restingTop -> $expandedTop", expandedTop < restingTop - windowHeight * 0.15f)
        compose.onNodeWithTag("agy_mode_AUTO").performScrollTo().assertIsDisplayed().performClick()
        assertEquals(listOf(AgyMode.AUTO), modes)
        compose.onNodeWithTag("picker_engine_row").performScrollTo().performClick()
        compose.onNodeWithTag("picker_back").assertExists()
        val dialog = ShadowDialog.getLatestDialog() as ComponentDialog
        compose.runOnUiThread { dialog.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        compose.onAllNodesWithTag("picker_back").assertCountEquals(0)
        compose.onNodeWithTag("picker_engine_row").assertExists()
        assertFalse("back on a page must not close the sheet", dismissed)
    }

    @Test fun theClaudeCodeBodyAndItsModelPageAreOneScrollAndNothingIsCut() {
        // The provider body (Claude Code) with a long dated id: one scroll, nothing cut, the id never broken mid-number.
        val state = buildPickerState(
            PickerInputs(
                allPickerRows(EngineId.CLAUDE_CODE), AgentKind.CLAUDE_CODE,
                provider = com.jarves.mh.model.ProviderProfile(com.jarves.mh.model.ProviderKind.ANTHROPIC, model = "claude-3-7-sonnet-20250219"),
                providerModels = listOf(
                    com.jarves.mh.network.DiscoveredModel("claude-3-7-sonnet-20250219", "Claude 3.7 Sonnet (Hybrid)"),
                    com.jarves.mh.network.DiscoveredModel("claude-3-5-haiku-20241022", "Claude 3.5 Haiku"),
                ),
            ),
        )
        var picked: String? = null
        compose.setContent {
            PocketTheme {
                Box(Modifier.height(400.dp)) {
                    ModelPickerContent(state, PickerActions(onSelectProviderModel = { picked = it })) {}
                }
            }
        }
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        assertNothingCut()
        compose.onNodeWithTag("picker_model_row").performClick()
        compose.onAllNodes(verticalScrolls).assertCountEquals(1)
        assertNothingCut()
        compose.onNodeWithTag("picker_model_claude-3-5-haiku-20241022").performScrollTo().performClick()
        assertEquals("claude-3-5-haiku-20241022", picked)
        compose.onNodeWithTag("picker_engine_row").assertExists()
    }

    @Test fun everyTargetIsAtLeast48dp() {
        setContent(height = 2400)
        val minPx = 48 * compose.density.density - 0.5f
        fun check(tag: String) {
            val h = compose.onNodeWithTag(tag).fetchSemanticsNode().size.height
            assertTrue("$tag is ${h}px, under 48 dp", h >= minPx)
        }
        listOf("picker_engine_row", "picker_model_row", "picker_model_row_refresh", "agy_effort_low", "agy_mode_PLAN", "agy_mode_REVIEW", "agy_mode_AUTO").forEach(::check)
        compose.onNodeWithTag("picker_engine_row").performClick()
        listOf("picker_back", "picker_install_OPENCLAW", "picker_connect_DEEPSEEK", "picker_engine_CLAUDE_CODE").forEach(::check)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class PickerOneScrollFrTest : PickerOneScrollTest()

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class PickerOneScrollArTest : PickerOneScrollTest()

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class PickerOneScrollFrLargeFontTest : PickerOneScrollTest()
