package com.jarves.mh.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.jarves.mh.R
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.ui.tools.McpServerPage
import com.jarves.mh.ui.tools.TEST_TAP_GUARD_MS
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** FX111 DBL-1 (DEV11, S23 + S24): a fast double-tap on « Tester » must not open « Modifier ». Both fail on 446a3d63. */
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Fx111Dbl1Test : ScreenshotBase() {
    private val ctx get() = ApplicationProvider.getApplicationContext<android.content.Context>()
    private val server = McpServer("deepwiki", "deepwiki", McpTransport.HTTP, url = "https://mcp.deepwiki.com/mcp", status = McpStatus.CONNECTED, toolCount = 3)
    private val okResult = McpTestResult.Ok(listOf("read_wiki_structure", "read_wiki_contents", "ask_question"), 412)

    private var edits = 0
    private var testing by mutableStateOf(false)
    private var last by mutableStateOf<McpTestResult?>(okResult)
    private var tests = 0
    private fun show(onTest: () -> Unit = { last = null; testing = true }) {
        compose.setContent {
            ScreenshotFrame(false) {
                McpServerPage(
                    server = server, testing = testing, lastTest = last, onBack = {},
                    // Same order as ToolsEntryPoints: the old answer is dropped at once, `testing` follows, no answer yet.
                    onTest = { tests++; onTest() },
                    onEdit = { edits++ }, onDelete = {},
                )
            }
        }
    }

    /** Root cause: « Modifier » does not move while the test runs (the result slot keeps its height). */
    @Test fun editRowDoesNotMoveWhileTesting() {
        show()
        val edit = ctx.getString(R.string.d6_edit)
        val before = compose.onNodeWithText(edit).getBoundsInRoot()
        compose.onNodeWithText(ctx.getString(R.string.d6_mcp_test)).performClick()
        compose.waitForIdle()
        val during = compose.onNodeWithText(edit).getBoundsInRoot()
        assertEquals("« Modifier » top moved during the test", before.top.value, during.top.value, 0.5f)
        assertEquals("« Modifier » bottom moved during the test", before.bottom.value, during.bottom.value, 0.5f)
    }

    /** Belt: a tap on « Modifier » within 300 ms of « Tester » is ignored; a later one opens the sheet. */
    @Test fun editTapRightAfterTesterIsIgnored() {
        show()
        val edit = ctx.getString(R.string.d6_edit)
        compose.onNodeWithText(ctx.getString(R.string.d6_mcp_test)).performClick()
        ShadowSystemClock.advanceBy(Duration.ofMillis(TEST_TAP_GUARD_MS / 2))
        compose.onNodeWithText(edit).performClick()
        compose.waitForIdle()
        assertEquals("« Modifier » opened 150 ms after « Tester »", 0, edits)
        ShadowSystemClock.advanceBy(Duration.ofMillis(TEST_TAP_GUARD_MS))
        compose.onNodeWithText(edit).performClick()
        compose.waitForIdle()
        assertEquals(1, edits)
    }

    /** RV-FX111b MUST-1: an answer equal to the last one and the `testing` flip landing in one frame must free « Tester ». */
    @Test fun testerComesBackWhenAnEqualAnswerLandsInOneFrame() {
        show { last = null; testing = true; last = okResult.copy(); testing = false }
        val tester = ctx.getString(R.string.d6_mcp_test)
        compose.onNodeWithText(tester).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(tester).assertExists().performClick()
        compose.waitForIdle()
        assertEquals("« Tester » stayed « Test en cours… »", 2, tests)
    }

    /** RV-FX111b SHOULD-2: the whole run — tap, late `testing`, equal answer — and a run that ends without an answer. */
    @Test fun testerComesBackWhenTheTestEnds() {
        show { last = null } // this caller reports `testing` a frame later
        val tester = ctx.getString(R.string.d6_mcp_test)
        val running = ctx.getString(R.string.d6_mcp_testing)
        compose.onNodeWithText(tester).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(running).assertExists() // the tap→report gap is covered
        testing = true; compose.waitForIdle()
        compose.onNodeWithText(running).assertExists()
        last = okResult.copy(); testing = false; compose.waitForIdle()
        compose.onNodeWithText(tester).assertExists().performClick()
        compose.waitForIdle()
        assertEquals(2, tests)
        testing = true; compose.waitForIdle()
        testing = false; compose.waitForIdle() // ended with no answer (e.g. cancelled)
        compose.onNodeWithText(tester).assertExists()
    }
}
