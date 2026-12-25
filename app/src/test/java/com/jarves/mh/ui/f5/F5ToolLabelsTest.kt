package com.jarves.mh.ui.f5

import com.jarves.mh.R
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** AUDIT A P1 #32: raw tool ids (« Multiedit », « Webfetch », « Mcp__outlaw__… ») in the chat's thread. */
class F5ToolLabelsTest {
    private fun of(t: String) = ToolLabels.of(t, emptyMap())

    @Test fun knownIdsAreVerbs() {
        assertEquals(ToolLabel.Verb(R.string.l03_tool_running_edit, R.string.l03_tool_done_edit), of("MultiEdit"))
        assertEquals(ToolLabel.Verb(R.string.f5_tool_fetch_now, R.string.f5_tool_fetch_done), of("WebFetch"))
        assertEquals(ToolLabel.Verb(R.string.f5_tool_websearch_now, R.string.f5_tool_websearch_done), of("WebSearch"))
        assertEquals(ToolLabel.Verb(R.string.f5_tool_todo_now, R.string.f5_tool_todo_done), of("TodoWrite"))
        assertEquals(ToolLabel.Verb(R.string.chatfix_tool_subagent, R.string.chatfix_tool_subagent), of("Task"))
        assertEquals(ToolLabel.Verb(R.string.l03_tool_running_run, R.string.l03_tool_done_run), of("shell"))
        assertEquals(ToolLabel.Verb(R.string.f5_tool_push_now, R.string.f5_tool_push_done), of("git_push"))
    }

    @Test fun theChatTableWinsAndMcpNamesItsServer() {
        val base = mapOf("webfetch" to (1 to 2))
        assertEquals(ToolLabel.Verb(1, 2), ToolLabels.of("WebFetch", base))
        assertEquals(ToolLabel.Mcp("Notion"), of("mcp__notion__update_page"))
        assertEquals(ToolLabel.Mcp("Outlaw"), of("mcp__outlaw__run_blender"))
        // 0.2.0 CO: a known connector shows its own name (ToolLabelsBrand020Test).
        assertEquals(ToolLabel.Mcp("Google Drive"), of("mcp__google_drive__search"))
    }

    @Test fun anythingElseIsAGenericVerbNeverTheRawId() {
        assertEquals(ToolLabel.Generic, of("Frobnicate"))
        assertEquals(ToolLabel.Generic, of(""))
        assertEquals(ToolLabel.Generic, of("mcp__"))
    }

    @Test fun everyLabelExistsInTheSevenLocales() {
        val res = listOf("src/main/res", "app/src/main/res").map(::File).first { it.isDirectory }
        val names = Regex("name=\"(f5_tool_[a-z_]+)\"").findAll(File(res, "values/strings_v23f5.xml").readText()).map { it.groupValues[1] }.toSet()
        assertTrue(names.size >= 29)
        for (loc in listOf("fr", "ar", "es", "hi", "ru", "zh")) {
            val text = File(res, "values-$loc/strings_v23f5.xml").readText()
            names.forEach { n -> assertTrue("$n in $loc", text.contains("name=\"$n\"")) }
        }
    }
}
