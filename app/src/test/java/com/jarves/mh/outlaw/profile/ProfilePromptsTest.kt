package com.jarves.mh.outlaw.profile

import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * RV-H2b MUST 1: the shipped profile prompts only instruct what H3's tools actually allow.
 * - every snake_case tool or argument name a prompt mentions exists in that profile's tool set (wire names) or in its
 *   edit tool's arguments/commands;
 * - no prompt names a tool of another edit style;
 * - no prompt tells apply_patch to delete (H3 refuses `*** Delete File`; deletes go through delete_file, DESTRUCTIVE);
 * - no prompt sends reads through the editor's `view` (WRITE on h3 @f4dc9a3, so a card per read in « Demander »);
 * - every prompt names the profile's own edit tool, shell tool, read_file and delete_file.
 * The neutral tool set below is a literal copy of h3 DefaultTools.tools (h3 @f4dc9a3); at integration
 * ProfileToolNamesMatchDefaultToolsTest replaces it by DefaultTools.tools(config).
 */
class ProfilePromptsTest {
    private val promptDir = listOf(File("src/main/assets/outlaw/prompts"), File("app/src/main/assets/outlaw/prompts")).first { it.isDirectory }
    private val profiles = Profiles.defaults { name -> OutlawProfiles.cleanPrompt(File(promptDir, "$name.md").readText()) }

    /** h3 DefaultTools.tools: neutral names per edit style (ledger and web on, i.e. the full set). */
    private fun neutralTools(style: EditStyle): Set<String> = buildSet {
        addAll(listOf("read_file", "list_dir", "glob", "grep"))
        when (style) {
            EditStyle.STR_REPLACE -> addAll(listOf("str_replace_editor", "write_file"))
            EditStyle.APPLY_PATCH -> add("apply_patch")
            EditStyle.OLD_NEW_STRING -> addAll(listOf("edit_file", "write_file"))
        }
        addAll(listOf("delete_file", "shell", "process_list", "process_output", "process_stop"))
        addAll(listOf("git_inspect", "git_commit", "git_push", "git_history", "web_fetch", "web_search", "tool_search"))
    }

    /** Argument names and sub-commands of the style's edit tool (h3 EditTools.kt schemas). */
    private fun editVocabulary(style: EditStyle): Set<String> = when (style) {
        EditStyle.STR_REPLACE -> setOf("str_replace", "create", "insert", "old_str", "new_str", "file_text", "insert_line", "file_path")
        EditStyle.APPLY_PATCH -> setOf("input")
        EditStyle.OLD_NEW_STRING -> setOf("old_string", "new_string", "replace_all", "file_path")
    }

    private fun wireTools(p: ModelProfile): Set<String> = neutralTools(p.editStyle).map { p.toolNames[it] ?: it }.toSet()

    /** Every wire tool name of every style: a prompt must not name one its own profile does not offer. */
    private val allWireTools: Set<String> = EditStyle.entries.flatMap { s -> neutralTools(s).map { ToolWireNames.forStyle(s)[it] ?: it } }.toSet()

    private fun word(name: String) = Regex("(?<![A-Za-z0-9_])" + Regex.escape(name) + "(?![A-Za-z0-9_])")

    @Test
    fun everyToolOrArgumentNamedInAPromptExistsInThatProfilesToolSet() {
        assertEquals(8, profiles.size)
        val snake = Regex("(?<![A-Za-z0-9_])[a-z]+(?:_[a-z]+)+(?![A-Za-z0-9_])")
        profiles.forEach { p ->
            val known = wireTools(p) + editVocabulary(p.editStyle)
            val text = p.systemPrompt.replace(Regex("</?[a-z_]+>"), " ") // section tags such as <working_style>
            val unknown = snake.findAll(text).map { it.value }.filter { it !in known }.toSet()
            assertTrue("${p.id}: names not in its tool set: $unknown", unknown.isEmpty())
            val foreign = (allWireTools - wireTools(p)).filter { word(it).containsMatchIn(text) }
            assertTrue("${p.id}: names tools of another edit style: $foreign", foreign.isEmpty())
        }
    }

    @Test
    fun everyPromptNamesItsOwnEditShellReadAndDeleteTools() {
        profiles.forEach { p ->
            val wire = wireTools(p)
            val edit = p.toolNames[ToolWireNames.editTool(p.editStyle)] ?: ToolWireNames.editTool(p.editStyle)
            val shell = p.toolNames[ToolWireNames.SHELL] ?: ToolWireNames.SHELL
            listOf(edit, shell, ToolWireNames.READ_FILE, ToolWireNames.DELETE_FILE).forEach { t ->
                assertTrue("${p.id}: $t is offered", t in wire)
                assertTrue("${p.id}: prompt names $t", word(t).containsMatchIn(p.systemPrompt))
            }
        }
    }

    @Test
    fun noPromptInstructsAnOperationH3Refuses() {
        val deleteWord = Regex("(?i)\\b(delet|remov)\\w*")
        profiles.forEach { p ->
            // apply_patch refuses `*** Delete File` (h3 ApplyPatchTool): no line may pair apply_patch/patches with deleting.
            p.systemPrompt.lines().filter { word("apply_patch").containsMatchIn(it) || Regex("(?i)\\bpatch(es)?\\b").containsMatchIn(it) }.forEach { line ->
                val deletes = deleteWord.findAll(line).map { it.value.lowercase() }.filter { it != "delete_file" }.toList()
                val negated = Regex("(?i)\\bnever\\s+(delet|remov)").containsMatchIn(line)
                assertTrue("${p.id}: apply_patch line asks for a delete: $line", deletes.isEmpty() || negated)
            }
            // The editor's view is WRITE on h3 @f4dc9a3 (a card per read): reads go through read_file.
            assertFalse("${p.id}: prompt tells the model to `view`", p.systemPrompt.contains("`view`") || Regex("(?i)\\bview\\s+first\\b").containsMatchIn(p.systemPrompt))
        }
        val codex = profiles.single { it.id == "codex" }.systemPrompt
        assertFalse(Regex("(?i)apply_patch[^\\n]*\\bdelete\\s+files\\b").containsMatchIn(codex))
        assertTrue(Regex("delete_file").containsMatchIn(codex))
        val claude = profiles.single { it.id == "claude" }.systemPrompt
        assertTrue(Regex("(?i)read files with read_file").containsMatchIn(claude))
    }

    @Test
    fun detectorCatchesTheOldPromptsWording() {
        // The pre-H2d wording must trip the checks above (guards against a vacuous test).
        val oldCodex = "- Edit files only with apply_patch (create, update or delete files with precise diffs)."
        val deletes = Regex("(?i)\\b(delet|remov)\\w*").findAll(oldCodex).map { it.value }.filter { it != "delete_file" }.toList()
        assertTrue(deletes.isNotEmpty())
        val oldClaude = "- Edit with str_replace_based_edit_tool: `view` first, then `str_replace`."
        assertTrue(oldClaude.contains("`view`"))
        val oldGeneric = "Use run_shell_command and bash"
        val generic = profiles.single { it.id == "generic" }
        assertTrue((allWireTools - wireTools(generic)).any { word(it).containsMatchIn(oldGeneric) })
    }
}
