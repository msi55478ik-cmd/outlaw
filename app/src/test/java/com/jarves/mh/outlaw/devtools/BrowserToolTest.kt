package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A scripted page for the browser tool (the WebView driver is phone-only). */
class FakeBrowser : BrowserDriver {
    var url: String? = null
    val actions = mutableListOf<String>()
    var navigateOnClick: String? = null
    /** Like the WebView driver: a navigation the page itself starts (click, redirect) goes through [guard]. */
    val guard = NavigationGuard()
    var guardedNavigateOnClick: String? = null
    var redirectOnOpen: String? = null
    val logs = mutableListOf(ConsoleLine("log", "ready"), ConsoleLine("error", "TypeError: x is undefined", "http://localhost:5173/app.js", 12))

    override suspend fun open(url: String, timeoutMs: Long): PageState {
        actions += "open $url"
        if (guard.allowMainFrame(url)) this.url = url
        redirectOnOpen?.let { if (guard.allowMainFrame(it)) this.url = it }
        return state()!!
    }
    override suspend fun click(selector: String, timeoutMs: Long): String {
        actions += "click $selector"
        navigateOnClick?.let { url = it }
        guardedNavigateOnClick?.let { if (guard.allowMainFrame(it)) url = it }
        return if (selector == "#missing") "error: no element matches #missing" else "clicked <button> Envoyer"
    }
    override suspend fun type(selector: String, text: String, submit: Boolean, timeoutMs: Long): String { actions += "type $selector $text $submit"; return "typed ${text.length} characters into <input>" }
    override suspend fun screenshot(out: File, maxBytes: Int): Boolean {
        if (url == null) return false
        out.parentFile?.mkdirs(); out.writeBytes(ByteArray(1234) { 7 }); return true
    }
    override suspend fun consoleLogs() = logs
    override suspend fun state(): PageState? = url?.let { PageState(it, "Demo", "Hello cart", listOf("button  text=Envoyer", "input[email]  #email"), true) }
    override suspend fun inspect(selector: String?, xFrac: Double?, yFrac: Double?) = """{"path":"body > h1","html":"<h1>Hi</h1>"}"""
    override fun currentUrl() = url
    override fun close() { url = null }
    override fun allowExternalNavigation(allowed: Boolean, site: String?) { guard.allow(allowed, site) }
    override fun takeBlockedHost(): String? = guard.takeBlockedHost()
}

class BrowserToolTest {
    private val kit = ToolTestKit()
    private val page = FakeBrowser()
    private val tool = BrowserTool(page, File(kit.tmp, "shots"))

    @After fun tearDown() = kit.close()

    private fun access(vararg kv: Pair<String, Any?>) = tool.accessFor(kit.call("browser", *kv))

    @Test fun accessIsPerCallLocalhostExecElsewhereNetwork() {
        assertEquals(ToolAccess.NETWORK, tool.spec.access)
        assertEquals(ToolAccess.EXEC, access("action" to "open", "url" to "http://localhost:5173/"))
        assertEquals(ToolAccess.EXEC, access("action" to "open", "url" to "127.0.0.1:3000"))
        assertEquals(ToolAccess.EXEC, access("action" to "open", "url" to "http://0.0.0.0:8080"))
        // 0.2.5 (Guest « reads don't ask »): opening a page is a read; an address carrying data still asks.
        assertEquals(ToolAccess.READ, access("action" to "open", "url" to "https://example.com"))
        assertEquals(ToolAccess.NETWORK, access("action" to "open", "url" to "https://example.com/?q=x"))
        assertEquals(ToolAccess.NETWORK, access("action" to "open", "url" to "http://localhost.evil.com/?x=1"))
        assertEquals(ToolAccess.READ, access("action" to "screenshot"))
        assertEquals(ToolAccess.READ, access("action" to "console_logs"))
        assertEquals(ToolAccess.READ, access("action" to "page"))
        assertEquals(ToolAccess.EXEC, access("action" to "click", "selector" to "a")) // no page yet
        page.url = "https://shop.example.com/"
        assertEquals(ToolAccess.NETWORK, access("action" to "click", "selector" to "a"))
        assertEquals(ToolAccess.NETWORK, access("action" to "type", "selector" to "#q", "text" to "x"))
    }

    @Test fun onlyHttpCanBeOpened() = runBlocking {
        assertNull(BrowserTool.normalize("file:///data/data/x"))
        assertNull(BrowserTool.normalize("javascript:alert(1)"))
        assertNull(BrowserTool.normalize("content://media/1"))
        assertEquals("http://127.0.0.1:8080/", BrowserTool.normalize("0.0.0.0:8080/"))
        val out = tool.run(kit.call("browser", "action" to "open", "url" to "file:///etc/passwd"), kit.context)
        assertTrue(out.isError)
        assertTrue(page.actions.isEmpty())
    }

    @Test fun openClickTypeAndPageState() = runBlocking {
        val o = tool.run(kit.call("browser", "action" to "open", "url" to "localhost:5173"), kit.context)
        assertFalse(o.isError)
        assertEquals("open http://localhost:5173", page.actions.single())
        assertTrue(o.content, o.content.contains("Demo") && o.content.contains("text=Envoyer"))
        val c = tool.run(kit.call("browser", "action" to "click", "selector" to "text=Envoyer"), kit.context)
        assertTrue(c.content.startsWith("clicked"))
        assertTrue(tool.run(kit.call("browser", "action" to "click", "selector" to "#missing"), kit.context).isError)
        tool.run(kit.call("browser", "action" to "type", "selector" to "#email", "text" to "a@b.c", "submit" to true), kit.context)
        assertEquals("type #email a@b.c true", page.actions.last())
    }

    @Test fun aCallApprovedForLocalhostIsRefusedIfThePageMovedToAnotherSite() = runBlocking {
        page.url = "http://localhost:5173/"
        val call = kit.call("browser", "action" to "click", "selector" to "text=Payer")
        assertEquals(ToolAccess.EXEC, tool.accessFor(call)) // what the gate cleared
        page.url = "https://pay.example.com/checkout" // a redirect happened in between
        val out = tool.run(call, kit.context)
        assertTrue(out.isError)
        assertTrue(out.content, out.content.contains("approved as EXEC"))
        assertTrue(page.actions.none { it.startsWith("click") })
    }

    @Test fun screenshotIsAnImageAndConsoleIsReadable() = runBlocking {
        assertTrue(tool.run(kit.call("browser", "action" to "screenshot"), kit.context).isError)
        page.url = "http://localhost:5173/"
        val s = tool.run(kit.call("browser", "action" to "screenshot"), kit.context)
        assertFalse(s.isError)
        assertEquals(1, s.imagePaths.size)
        assertTrue(File(s.imagePaths.single()).isFile)
        val logs = tool.run(kit.call("browser", "action" to "console_logs"), kit.context)
        assertTrue(logs.content, logs.content.contains("[error] TypeError: x is undefined (app.js:12)"))
        assertEquals("console : 2 lignes, 1 erreurs", logs.summary)
        assertTrue(tool.run(kit.call("browser", "action" to "inspect", "selector" to "h1"), kit.context).content.contains("body > h1"))
    }

    @Test fun previewCardsSayWhereTheyGo() = runBlocking {
        // 0.2.5: an address carrying data (a plain page is a read and gets no card).
        val ext = tool.preview(kit.call("browser", "action" to "open", "url" to "https://example.com/?q=x"), kit.context)
        assertEquals(ApprovalKind.NETWORK, ext.kind)
        assertFalse(ext.canAlwaysAllow)
        val local = tool.preview(kit.call("browser", "action" to "open", "url" to "http://localhost:3000"), kit.context)
        assertEquals(ApprovalKind.COMMAND, local.kind)
        assertTrue(page.actions.isEmpty())
    }

    @Test fun scriptsQuoteTheirInputs() {
        val js = BrowserTool.typeJs("#q", "a'\"</script>", true)
        assertTrue(js.contains("\"a'\\\"<\\/script>\""))
        assertTrue(BrowserTool.clickJs("text=O'Brien").contains("\"text=O'Brien\""))
        assertEquals("ok", BrowserTool.unquote("\"ok\""))
        assertNull(BrowserTool.unquote("null"))
        val s = BrowserTool.parseState("""{"u":"http://localhost/","t":"T","r":"complete","x":"txt","c":["a  #x"]}""")
        assertEquals(listOf("a  #x"), s?.controls)
        assertTrue(s!!.loaded)
    }
}
