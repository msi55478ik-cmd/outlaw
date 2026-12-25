package com.jarves.mh.outlaw.profile

import com.jarves.mh.outlaw.provider.EditStyle

/**
 * Tool names shared with H3 (RV-H2 MUST 1). H3 owns the neutral tool names and their argument schemas
 * (h3 `DefaultTools.tools` / `DefaultTools.wireNames`, `EditTools.kt`, `FileTools.kt`, `ShellTool.kt`, `WebTools.kt`);
 * this file mirrors them EXACTLY so the profiles and codecs on h2 compile without h3. After the merge the integration
 * lane replaces this mirror by DefaultTools (ProfileToolNamesMatchDefaultToolsTest pins both maps equal).
 *
 * One edit tool per [EditStyle], each with its own arguments:
 * - STR_REPLACE → `str_replace_editor` (wire `str_replace_based_edit_tool`, Anthropic's text-editor commands) + `write_file`;
 * - APPLY_PATCH → `apply_patch`, arguments `{"input": "<V4A patch text>"}` (Codex's shape);
 * - OLD_NEW_STRING → `edit_file` (wire `replace` for Gemini) + `write_file`.
 */
object ToolWireNames {
    const val READ_FILE = "read_file"
    const val LIST_DIR = "list_dir"
    const val GLOB = "glob"
    const val GREP = "grep"
    const val WRITE_FILE = "write_file"
    const val EDIT_FILE = "edit_file"
    const val STR_REPLACE_EDITOR = "str_replace_editor"
    const val APPLY_PATCH = "apply_patch"
    const val DELETE_FILE = "delete_file"
    const val SHELL = "shell"
    const val WEB_FETCH = "web_fetch"
    const val WEB_SEARCH = "web_search"

    /** Argument of [APPLY_PATCH]: the whole V4A patch (`*** Begin Patch` … `*** End Patch`). */
    const val APPLY_PATCH_INPUT = "input"

    /** Anthropic's typed text-editor tool name (text_editor_20250728) and typed bash tool name. */
    const val ANTHROPIC_TEXT_EDITOR = "str_replace_based_edit_tool"
    const val ANTHROPIC_BASH = "bash"

    /** The edit tool H3 registers for [style] (the one whose calls carry that style's argument schema). */
    fun editTool(style: EditStyle): String = when (style) {
        EditStyle.STR_REPLACE -> STR_REPLACE_EDITOR
        EditStyle.APPLY_PATCH -> APPLY_PATCH
        EditStyle.OLD_NEW_STRING -> EDIT_FILE
    }

    /** Neutral → wire names per style: equal to h3 `DefaultTools.wireNames(style)` (h3 @833de19). */
    fun forStyle(style: EditStyle): Map<String, String> = when (style) {
        EditStyle.STR_REPLACE -> mapOf(STR_REPLACE_EDITOR to ANTHROPIC_TEXT_EDITOR, SHELL to ANTHROPIC_BASH)
        EditStyle.APPLY_PATCH -> mapOf(SHELL to "shell")
        EditStyle.OLD_NEW_STRING -> mapOf(EDIT_FILE to "replace", SHELL to "run_shell_command", LIST_DIR to "list_directory", GREP to "search_file_content")
    }
}
