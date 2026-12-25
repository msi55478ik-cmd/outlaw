package com.jarves.mh.ui.f5

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R

/**
 * F5 (AUDIT A P1 #32): every step of the chat's thread gets words in the app language — « Multiedit », « Webfetch »,
 * « Todowrite », « Mcp__outlaw__… » were shown raw. Known ids map to a verb (present while running, past once done), an
 * MCP tool to « Outil <serveur> », anything else to « Utilise un outil ».
 */
sealed interface ToolLabel {
    data class Verb(val running: Int, val done: Int) : ToolLabel
    data class Mcp(val server: String) : ToolLabel
    data object Generic : ToolLabel
}

object ToolLabels {
    /** Ids the chat's own table ([base]) does not carry: Claude Code, Codex, Gemini, agy and Outlaw's native tools. */
    val extra: Map<String, Pair<Int, Int>> = mapOf(
        "webfetch" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "web_fetch" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "fetch" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "read url content" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "read_url_content" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "fetch url" to (R.string.f5_tool_fetch_now to R.string.f5_tool_fetch_done),
        "websearch" to (R.string.f5_tool_websearch_now to R.string.f5_tool_websearch_done),
        "web_search" to (R.string.f5_tool_websearch_now to R.string.f5_tool_websearch_done),
        "search web" to (R.string.f5_tool_websearch_now to R.string.f5_tool_websearch_done),
        "search_web" to (R.string.f5_tool_websearch_now to R.string.f5_tool_websearch_done),
        "todowrite" to (R.string.f5_tool_todo_now to R.string.f5_tool_todo_done),
        "todoread" to (R.string.f5_tool_todo_now to R.string.f5_tool_todo_done),
        "todo_write" to (R.string.f5_tool_todo_now to R.string.f5_tool_todo_done),
        "update plan" to (R.string.f5_tool_todo_now to R.string.f5_tool_todo_done),
        "update_plan" to (R.string.f5_tool_todo_now to R.string.f5_tool_todo_done),
        "delete_file" to (R.string.f5_tool_delete_now to R.string.f5_tool_delete_done),
        "delete file" to (R.string.f5_tool_delete_now to R.string.f5_tool_delete_done),
        "git_history" to (R.string.f5_tool_git_now to R.string.f5_tool_git_done),
        "git_inspect" to (R.string.f5_tool_git_now to R.string.f5_tool_git_done),
        "git_status" to (R.string.f5_tool_git_now to R.string.f5_tool_git_done),
        "git_diff" to (R.string.f5_tool_git_now to R.string.f5_tool_git_done),
        "git_log" to (R.string.f5_tool_git_now to R.string.f5_tool_git_done),
        "git_commit" to (R.string.f5_tool_commit_now to R.string.f5_tool_commit_done),
        "git_push" to (R.string.f5_tool_push_now to R.string.f5_tool_push_done),
        "process_list" to (R.string.f5_tool_process_now to R.string.f5_tool_process_done),
        "process_output" to (R.string.f5_tool_process_now to R.string.f5_tool_process_done),
        "bashoutput" to (R.string.f5_tool_process_now to R.string.f5_tool_process_done),
        "bash_output" to (R.string.f5_tool_process_now to R.string.f5_tool_process_done),
        "process_stop" to (R.string.f5_tool_stop_now to R.string.f5_tool_stop_done),
        "killshell" to (R.string.f5_tool_stop_now to R.string.f5_tool_stop_done),
        "kill_shell" to (R.string.f5_tool_stop_now to R.string.f5_tool_stop_done),
        "killbash" to (R.string.f5_tool_stop_now to R.string.f5_tool_stop_done),
        "request_secret" to (R.string.f5_tool_secret_now to R.string.f5_tool_secret_done),
        "send_file" to (R.string.f5_tool_send_now to R.string.f5_tool_send_done),
        "tool_search" to (R.string.f5_tool_toolsearch_now to R.string.f5_tool_toolsearch_done),
        // v24 (RV-v24 design S4): Codex's view_image reads a file; restore_tool brings a hidden tool back (existing words, 7 locales).
        "view_image" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "restore_tool" to (R.string.f5_tool_toolsearch_now to R.string.f5_tool_toolsearch_done),
        "exitplanmode" to (R.string.f5_tool_plan_now to R.string.f5_tool_plan_done),
        "exit_plan_mode" to (R.string.f5_tool_plan_now to R.string.f5_tool_plan_done),
        "multiedit" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "apply_patch" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "str_replace_editor" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "str_replace_based_edit_tool" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "notebookedit" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "replace" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "view_file_edit" to (R.string.l03_tool_running_edit to R.string.l03_tool_done_edit),
        "notebookread" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "view" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "view file" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "view_file" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "cat" to (R.string.l03_tool_running_read to R.string.l03_tool_done_read),
        "shell" to (R.string.l03_tool_running_run to R.string.l03_tool_done_run),
        "run_command" to (R.string.l03_tool_running_run to R.string.l03_tool_done_run),
        "run command" to (R.string.l03_tool_running_run to R.string.l03_tool_done_run),
        "execute_command" to (R.string.l03_tool_running_run to R.string.l03_tool_done_run),
        "ls" to (R.string.l03_tool_running_list to R.string.l03_tool_done_list),
        "list_dir" to (R.string.l03_tool_running_list to R.string.l03_tool_done_list),
        "find" to (R.string.l03_tool_running_search to R.string.l03_tool_done_search),
        "codebase_search" to (R.string.l03_tool_running_search to R.string.l03_tool_done_search),
        "grep_search" to (R.string.l03_tool_running_search to R.string.l03_tool_done_search),
        "find_by_name" to (R.string.l03_tool_running_search to R.string.l03_tool_done_search),
        "task" to (R.string.chatfix_tool_subagent to R.string.chatfix_tool_subagent),
        // 0.2.0 lot H: the agent's browser (the live card shows the page; the line says what it does).
        "browser" to (R.string.v020_tool_browser_now to R.string.v020_tool_browser_done),
        "agent" to (R.string.chatfix_tool_subagent to R.string.chatfix_tool_subagent),
    )

    private val mcp = Regex("^mcp__(.+?)__.+$", RegexOption.IGNORE_CASE)

    private fun squash(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** The catalogue's display name for a server id (« github », « google_calendar »); null when unknown. */
    fun brandOf(server: String): String? {
        val k = squash(server).ifEmpty { return null }
        return com.jarves.mh.outlaw.connect.ConnectorId.entries
            .firstOrNull { it != com.jarves.mh.outlaw.connect.ConnectorId.MCP_SERVER && (squash(it.name) == k || squash(it.brand) == k) }?.brand
    }

    fun of(tool: String, base: Map<String, Pair<Int, Int>>): ToolLabel {
        val key = tool.trim().lowercase()
        (base[key] ?: extra[key])?.let { (now, done) -> return ToolLabel.Verb(now, done) }
        mcp.find(tool.trim())?.let { m ->
            val server = m.groupValues[1].replace('_', ' ').replace('-', ' ').trim()
            // 0.2.0 CO hide plumbing: a known connector shows its own name (« GitHub », « Google Calendar »), never its id.
            brandOf(server)?.let { return ToolLabel.Mcp(it) }
            if (server.isNotEmpty()) return ToolLabel.Mcp(server.replaceFirstChar { it.uppercase() })
        }
        return ToolLabel.Generic
    }
}

/** The words of one tool step. */
@Composable
fun toolActivityLabel(tool: String, running: Boolean, base: Map<String, Pair<Int, Int>>): String =
    when (val l = ToolLabels.of(tool, base)) {
        is ToolLabel.Verb -> stringResource(if (running) l.running else l.done)
        is ToolLabel.Mcp -> stringResource(R.string.f5_tool_mcp, l.server)
        ToolLabel.Generic -> stringResource(if (running) R.string.f5_tool_generic_now else R.string.f5_tool_generic_done)
    }
