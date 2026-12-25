package com.jarves.mh.outlaw.profile

import com.jarves.mh.outlaw.core.ModelMessage
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.WireFixtures
import com.jarves.mh.outlaw.provider.codec.AnthropicCodec
import com.jarves.mh.outlaw.provider.codec.OpenAiResponsesCodec
import com.jarves.mh.outlaw.provider.codec.ToolNaming
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RV-H2 MUST 1: H2's profiles name tools exactly as H3 registers them (h3 DefaultTools.tools / wireNames @833de19).
 * At integration ProfileToolNamesMatchDefaultToolsTest replaces the literal maps below by DefaultTools.wireNames(style).
 */
class ProfileToolNamesTest {
    /** Literal copy of h3 DefaultTools.wireNames (h3 @833de19), so a drift on either side fails here. */
    private val h3WireNames = mapOf(
        EditStyle.STR_REPLACE to mapOf("str_replace_editor" to "str_replace_based_edit_tool", "shell" to "bash"),
        EditStyle.APPLY_PATCH to mapOf("shell" to "shell"),
        EditStyle.OLD_NEW_STRING to mapOf("edit_file" to "replace", "shell" to "run_shell_command", "list_dir" to "list_directory", "grep" to "search_file_content"),
    )

    @Test
    fun everyShippedProfileUsesH3NamesForItsEditStyle() {
        EditStyle.entries.forEach { assertEquals(h3WireNames[it], ToolWireNames.forStyle(it)) }
        val profiles = Profiles.defaults { "P" }
        assertEquals(8, profiles.size)
        profiles.forEach { p -> assertEquals(p.id, h3WireNames[p.editStyle], p.toolNames) }
        assertEquals("str_replace_editor", ToolWireNames.editTool(EditStyle.STR_REPLACE))
        assertEquals("apply_patch", ToolWireNames.editTool(EditStyle.APPLY_PATCH))
        assertEquals("edit_file", ToolWireNames.editTool(EditStyle.OLD_NEW_STRING))
        // H3's neutral names (EditTools/FileTools/ShellTool/WebTools NAME constants).
        assertEquals(
            listOf("read_file", "list_dir", "glob", "grep", "write_file", "edit_file", "str_replace_editor", "apply_patch", "delete_file", "shell", "web_fetch", "web_search"),
            with(ToolWireNames) { listOf(READ_FILE, LIST_DIR, GLOB, GREP, WRITE_FILE, EDIT_FILE, STR_REPLACE_EDITOR, APPLY_PATCH, DELETE_FILE, SHELL, WEB_FETCH, WEB_SEARCH) },
        )
        assertEquals("input", ToolWireNames.APPLY_PATCH_INPUT)
    }

    @Test
    fun claudeProfileEmitsTheTypedTextEditorForH3sStrReplaceEditorAndMapsItBack() {
        val naming = ToolNaming(Profiles.claude("P").toolNames)
        val req = WireFixtures.request(ModelMessage.User("go"), model = "claude-sonnet-4-5", tools = listOf(WireFixtures.readFile, WireFixtures.strReplaceEditor, WireFixtures.shell))
        val call = AnthropicCodec().buildCall(req, ProviderConfig(ProviderId.ANTHROPIC, "claude-sonnet-4-5", "k"), WireFixtures.FAKE_KEY, naming)
        val tools = JSONObject(call.body!!).getJSONArray("tools")
        val editor = (0 until tools.length()).map { tools.getJSONObject(it) }.single { it.optString("name") == "str_replace_based_edit_tool" }
        assertTrue(editor.getString("type").startsWith("text_editor_"))
        assertEquals("str_replace_editor", naming.neutral("str_replace_based_edit_tool"))
        assertEquals("shell", naming.neutral("bash"))
    }

    @Test
    fun codexProfileOffersTheBuiltInApplyPatchForH3sApplyPatchTool() {
        val naming = ToolNaming(Profiles.codex("P").toolNames)
        val body = OpenAiResponsesCodec().body(WireFixtures.request(tools = listOf(WireFixtures.applyPatch, WireFixtures.shell)), "gpt-5.1-codex", naming)
        val tools = body.getJSONArray("tools")
        assertEquals("apply_patch", tools.getJSONObject(0).getString("type"))
        assertEquals("apply_patch", naming.neutral("apply_patch"))
        assertEquals("shell", naming.neutral("shell"))
    }
}
