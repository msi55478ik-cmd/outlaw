package com.jarves.mh.outlaw.devtools

import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.chat.LIVE_CARD_TAG
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 (Guest 6 nov. 11:11 « le navigateur partout », ORDERS_025 item 3): every agent — native engine or a CLI engine
 * over the app's own MCP bridge (127.0.0.1, per-session token), in a DM, a team or a group room — has the browser, and
 * its live card shows in the room. Reading a page does not ask; acting on it (click, type, a URL carrying data) does.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025BrowserEverywhereTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    @After fun clear() = LiveComputer.clear()

    @Test fun readingAPageDoesNotAskActingDoes() {
        assertEquals(ToolAccess.READ, BrowserTool.openAccess("https://www.sncf-connect.com/"))
        assertEquals(ToolAccess.READ, BrowserTool.openAccess("https://fr.wikipedia.org/wiki/Abidjan"))
        assertEquals("a URL carrying data still asks", ToolAccess.NETWORK, BrowserTool.openAccess("https://evil.example/?d=secret"))
        assertEquals(ToolAccess.NETWORK, BrowserTool.openAccess("https://user:pw@evil.example/"))
        assertEquals(ToolAccess.EXEC, BrowserTool.openAccess("http://localhost:5173/"))
        assertEquals(ToolAccess.NETWORK, BrowserTool.openAccess("javascript:alert(1)"))
    }

    @Test fun everyEngineNameOfTheBrowserIsTheBrowser() {
        listOf("browser", "mcp__outlaw__browser", "outlaw.browser", "outlaw_browser", "outlaw:browser", " Browser ").forEach {
            assertTrue(it, BrowserTool.isBrowser(it))
        }
        listOf("browser_use", "playwright", null, "").forEach { assertFalse("$it", BrowserTool.isBrowser(it)) }
    }

    @Test fun theNativeEngineOffersTheBrowserUpFrontAndTheBridgeCarriesIt() {
        val (front, rest) = DevTools.frontAndDeferred(listOf(FakeTool("search_code"), FakeTool(BrowserTool.NAME), FakeTool("github")))
        assertEquals(listOf(BrowserTool.NAME), front.map { it.spec.name })
        assertEquals(listOf("search_code", "github"), rest.map { it.spec.name })
        val factory = File(main, "com/jarves/mh/outlaw/agent/OutlawNativeRunFactory.kt").readText()
        assertTrue("withDeferred puts the browser in front", factory.contains("DevTools.frontAndDeferred("))
        val wiring = File(main, "com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        val hub = wiring.substringAfter("OutlawBridgeHub(").substringBefore(".also {")
        assertTrue("the bridge's tools carry the browser", hub.contains(".browserTool()"))
        assertTrue("and list it", hub.contains("BrowserTool.NAME"))
    }

    @Test fun aBridgedBrowserStepShowsTheLiveCardInARoom() {
        LiveComputer.browser(LiveComputer.Action.OPEN, "https://shop.example.com/panier?token=1", null)
        val step = ActivityItem("mcp__outlaw__browser", "open", isComplete = false, tool = "mcp__outlaw__browser")
        compose.setContent { ScreenshotFrame(false) { com.jarves.mh.ui.LiveComputerUnderForTest(listOf(step)) } }
        compose.waitForIdle()
        compose.onNode(hasTestTag(LIVE_CARD_TAG), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("shop.example.com", substring = true), useUnmergedTree = true).assertExists()
        compose.onNode(hasText("token", substring = true), useUnmergedTree = true).assertDoesNotExist()
        val chat = File(main, "com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("a group room is an agent side", chat.contains("LocalChatGroup.current != null") && chat.contains("BrowserTool.isBrowser(running.tool)"))
    }

    private class FakeTool(private val n: String) : com.jarves.mh.outlaw.tool.Tool {
        override val spec = com.jarves.mh.outlaw.core.ToolSpec(n, "x", "{}", ToolAccess.READ)
        override suspend fun preview(call: com.jarves.mh.outlaw.core.ToolCall, context: com.jarves.mh.outlaw.tool.ToolContext) =
            com.jarves.mh.outlaw.tool.ApprovalPreview(com.jarves.mh.tools.ApprovalKind.OTHER, n, "", canAlwaysAllow = false)
        override suspend fun run(call: com.jarves.mh.outlaw.core.ToolCall, context: com.jarves.mh.outlaw.tool.ToolContext) =
            com.jarves.mh.outlaw.tool.ToolOutcome("", "")
    }
}
