package com.jarves.mh.outlaw.tool

import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.provider.EditStyle
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.tool.fs.ApplyPatchTool
import com.jarves.mh.outlaw.tool.fs.DeleteFileTool
import com.jarves.mh.outlaw.tool.fs.EditFileTool
import com.jarves.mh.outlaw.tool.fs.GlobTool
import com.jarves.mh.outlaw.tool.fs.GrepTool
import com.jarves.mh.outlaw.tool.fs.ListDirTool
import com.jarves.mh.outlaw.tool.fs.PostEditCheck
import com.jarves.mh.outlaw.tool.fs.ReadFileTool
import com.jarves.mh.outlaw.tool.fs.StrReplaceEditorTool
import com.jarves.mh.outlaw.tool.fs.WriteFileTool
import com.jarves.mh.outlaw.tool.web.HttpFetcher
import com.jarves.mh.outlaw.tool.web.UrlConnectionFetcher
import com.jarves.mh.outlaw.tool.web.WebFetchTool
import com.jarves.mh.outlaw.tool.web.WebSearchTool
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File

/**
 * The native engine's tool set for one run (H3). The edit tools follow the model's [EditStyle] — one tool per style,
 * each with its own argument schema (RV-API SHOULD: EditStyle is not only a rename):
 * - STR_REPLACE → `str_replace_editor` (+ write_file), Claude's text-editor shape;
 * - APPLY_PATCH → `apply_patch` (V4A), Codex's shape;
 * - OLD_NEW_STRING → `edit_file` + `write_file`, Gemini CLI's replace shape.
 * All three write through the same diff engine. Every tool is wrapped by the project's deny rules ([RuleGuardedTool]).
 * Extra tools (MCP, dev tools) go to [deferred]: offered through `tool_search` (HARNESS_ALL 53) when [onDemand].
 */
object DefaultTools {
    data class Config(
        val exec: LinuxExec,
        val editStyle: EditStyle,
        val ledger: ProcessLedger? = null,
        val escalation: EscalationGate? = null,
        val postEditCheck: PostEditCheck = PostEditCheck.NONE,
        val http: HttpFetcher = UrlConnectionFetcher,
        val web: Boolean = true,
        /** Rules per project: `.outlaw/permissions.json` merged with the person's app-level rules. */
        val rules: (ToolContext) -> PermissionRules = { PermissionRules.load(it.hostWorkspace) },
        val ignoreFor: (File) -> IgnoreRules = IgnoreRules::load,
        val progress: ((callId: String, chunk: String) -> Unit)? = null,
    )

    /** The tools, unwrapped (for previews of the whole set and tests). */
    fun tools(c: Config): List<Tool> = buildList {
        add(ReadFileTool(c.ignoreFor))
        add(ListDirTool(c.ignoreFor))
        add(GlobTool(c.ignoreFor))
        add(GrepTool(c.ignoreFor))
        when (c.editStyle) {
            EditStyle.STR_REPLACE -> {
                add(StrReplaceEditorTool(c.ignoreFor, c.postEditCheck))
                add(WriteFileTool(c.ignoreFor, c.postEditCheck))
            }
            EditStyle.APPLY_PATCH -> add(ApplyPatchTool(c.ignoreFor, c.postEditCheck))
            EditStyle.OLD_NEW_STRING -> {
                add(EditFileTool(c.ignoreFor, c.postEditCheck))
                add(WriteFileTool(c.ignoreFor, c.postEditCheck))
            }
        }
        add(DeleteFileTool(c.ignoreFor))
        add(ShellTool(c.exec, c.ledger, c.escalation, c.progress))
        c.ledger?.let { l ->
            add(ProcessListTool(l))
            add(ProcessOutputTool(l))
            add(ProcessStopTool(l))
        }
        add(GitInspectTool(c.exec))
        add(GitCommitTool(c.exec))
        add(GitPushTool(c.exec))
        add(GitHistoryTool(c.exec))
        if (c.web) {
            add(WebFetchTool(c.http))
            add(WebSearchTool(c.http))
            // 0.2.2 B3: the « Météo » and « Cartes » plugins (keyless public services, reads only).
            add(com.jarves.mh.outlaw.tool.web.WeatherTool(c.http))
            add(com.jarves.mh.outlaw.tool.web.PlacesTool(c.http))
        }
    }

    /** The run's registry: core tools always offered; [deferred] behind tool_search when [onDemand], else all offered. */
    fun registry(c: Config, deferred: List<Tool> = emptyList(), extra: List<Tool> = emptyList(), onDemand: Boolean = true): ToolRegistry {
        val core = (tools(c) + extra).map { RuleGuardedTool(it, c.rules) }
        val more = deferred.map { RuleGuardedTool(it, c.rules) }
        return if (onDemand && more.isNotEmpty()) OnDemandToolRegistry(core, more) else ToolRegistry(core + more)
    }

    /**
     * The names each style's models were trained on (neutral → wire). H2's profiles carry the same map in
     * ModelProfile.toolNames; this is the default when a profile does not name a tool.
     */
    fun wireNames(style: EditStyle): Map<String, String> = when (style) {
        EditStyle.STR_REPLACE -> mapOf(StrReplaceEditorTool.NAME to "str_replace_based_edit_tool", ShellTool.NAME to "bash")
        EditStyle.APPLY_PATCH -> mapOf(ShellTool.NAME to "shell")
        EditStyle.OLD_NEW_STRING -> mapOf(EditFileTool.NAME to "replace", ShellTool.NAME to "run_shell_command", ListDirTool.NAME to "list_directory", GrepTool.NAME to "search_file_content")
    }

    /** Reverse map for the codec (RV-API SHOULD): the wire name the model called → the neutral tool name in the registry. */
    fun neutralName(profile: ModelProfile, wireName: String): String =
        profile.toolNames.entries.firstOrNull { it.value == wireName }?.key
            ?: wireNames(profile.editStyle).entries.firstOrNull { it.value == wireName }?.key
            ?: wireName

    /** The wire name for a neutral tool under [profile] (profile map first, then the style default). */
    fun wireName(profile: ModelProfile, tool: ToolSpec): String =
        profile.toolNames[tool.name] ?: wireNames(profile.editStyle)[tool.name] ?: tool.name
}
