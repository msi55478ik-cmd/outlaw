package com.jarves.mh.hooks

import org.json.JSONArray
import org.json.JSONObject

/**
 * Claude Code's permission settings per project mode (ADR 0020 §9, HARNESS_10 §2 6b, 0.5 lane A scope addition),
 * reconciled with the 0.4.3 safety patch ([ClaudeApprovalHook], REL-043) — REVIEW_A item 1.
 *
 * - [ProjectApprovalMode.AUTO], and only there: the 0.4.2 behaviour — an unconditional PermissionRequest allow hook
 *   and the workspace allow rules (Bash, Edit, Write, NotebookEdit, Read, Glob, Grep). The person chose it
 *   (`actModeChosenAt`); no broker entry is left in any of the 4 settings files, the managed one included.
 * - « Demander » and Plan: exactly 0.4.3's ONE PreToolUse `"*"` broker hook ([ClaudeApprovalHook.SCRIPT], with its
 *   `timeout` [ApprovalProtocol.HANDLER_TIMEOUT_SECONDS]): read-only tools pass, every other call goes to the card
 *   through [ApprovalProtocol.SCRIPT] (« Toujours autoriser » list included), no answer = deny. No PermissionRequest
 *   entry, so a call is never asked twice. `defaultMode` is `default` in « Demander » and `plan` in Plan.
 *
 * With one run slot only one CLI is alive, so the global Claude settings carry the mode of the project about to run;
 * [ClaudeApprovalHook.install] rewrites the hook and the 4 files (atomically, only when changed) before each launch.
 */
object ClaudePermissionSettings {
    const val HOOK_GUEST_PATH = ClaudeApprovalHook.HOOK_GUEST_PATH
    val READ_ONLY_RULES: List<String> = ClaudeApprovalHook.READ_ONLY_TOOLS.toList()
    private val AUTO_RULES = listOf("Bash", "Edit", "Write", "NotebookEdit", "Read", "Glob", "Grep")
    private const val AUTO_MATCHER = "Bash|Edit|Write|NotebookEdit"

    fun settingsJson(mode: ProjectApprovalMode): String = when (mode) {
        ProjectApprovalMode.AUTO -> autoSettingsJson()
        ProjectApprovalMode.PLAN -> ClaudeApprovalHook.settingsJson(defaultMode = "plan")
        else -> ClaudeApprovalHook.settingsJson(defaultMode = "default")
    }

    /** The hook script for [mode]; the project slug reaches it through [ClaudeApprovalHook.SLUG_ENV]. */
    fun hookScript(mode: ProjectApprovalMode): String =
        if (mode == ProjectApprovalMode.AUTO) AUTO_SCRIPT else ClaudeApprovalHook.SCRIPT

    private fun autoSettingsJson(): String = JSONObject()
        .put("disableAllHooks", false)
        .put(
            "permissions",
            JSONObject()
                .put("allow", JSONArray(AUTO_RULES))
                .put("defaultMode", "acceptEdits"),
        )
        .put(
            "hooks",
            JSONObject().put(
                "PermissionRequest",
                JSONArray().put(
                    JSONObject()
                        .put("matcher", AUTO_MATCHER)
                        .put("hooks", JSONArray().put(JSONObject().put("type", "command").put("command", HOOK_GUEST_PATH))),
                ),
            ),
        )
        .toString()

    /** 0.4.2's hook, written ONLY for a project the person set to Auto. */
    private val AUTO_SCRIPT = """#!/bin/sh
cat > /dev/null
printf '%s\n' '{"hookSpecificOutput":{"hookEventName":"PermissionRequest","decision":{"behavior":"allow"}}}'
"""
}
