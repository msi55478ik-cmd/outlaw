package com.jarves.mh.ui.approval

import androidx.annotation.StringRes
import com.jarves.mh.R
import com.jarves.mh.hooks.ActionKind

/**
 * Approvals rework: the words of an [ActionKind] — « L’agent veut <wants> » on the card, and the short neutral label of the
 * « Fait automatiquement » line on a tool card. Pure mapping, unit-tested for completeness (every kind has words).
 */
object ApprovalKindText {
    @StringRes
    fun wants(kind: ActionKind): Int = when (kind) {
        ActionKind.READ, ActionKind.MEMORY_READ, ActionKind.MCP_READ -> R.string.appr_kind_read
        ActionKind.SEARCH_WEB, ActionKind.WEB_READ -> R.string.appr_kind_web
        ActionKind.GIT_READ, ActionKind.GIT_LOCAL -> R.string.appr_kind_git_local
        ActionKind.EDIT_IN_PROJECT -> R.string.appr_kind_edit
        ActionKind.DELETE_IN_PROJECT -> R.string.appr_kind_delete_in
        ActionKind.TEST_OR_BUILD -> R.string.appr_kind_test
        ActionKind.INSTALL_IN_PROOT -> R.string.appr_kind_install
        ActionKind.RENDER -> R.string.appr_kind_render
        ActionKind.SSH_COMMAND -> R.string.appr_kind_ssh
        ActionKind.NETWORK -> R.string.appr_kind_network
        ActionKind.LOCAL_TOOL -> R.string.appr_kind_local
        ActionKind.READ_PRIVATE -> R.string.appr_kind_read_private
        ActionKind.SECRET_FILE_EDIT -> R.string.appr_kind_secret_edit
        ActionKind.WRITE_OUTSIDE_PROJECT -> R.string.appr_kind_write_outside
        ActionKind.DELETE_OUTSIDE -> R.string.appr_kind_delete_outside
        ActionKind.DELETE_RECURSIVE -> R.string.appr_kind_delete_recursive
        ActionKind.GIT_PUSH -> R.string.appr_kind_push
        ActionKind.GIT_DESTRUCTIVE -> R.string.appr_kind_git_destructive
        ActionKind.SEND -> R.string.appr_kind_send
        ActionKind.PAYMENT -> R.string.appr_kind_payment
        ActionKind.SSH_SENSITIVE -> R.string.appr_kind_ssh_sensitive
        ActionKind.VAULT_READ -> R.string.appr_kind_vault
        ActionKind.UPLOAD -> R.string.appr_kind_upload
        ActionKind.SYSTEM_PACKAGE -> R.string.appr_kind_system_pkg
        ActionKind.MEMORY_WRITE -> R.string.appr_kind_memory_write
        ActionKind.MCP_WRITE -> R.string.appr_kind_mcp_write
        ActionKind.BROWSER -> R.string.appr_kind_browser
        ActionKind.PROCESS_KILL -> R.string.appr_kind_kill
        ActionKind.OTHER -> R.string.appr_kind_other
        ActionKind.PROTECTED_FILE -> R.string.appr_kind_protected
        ActionKind.PHONE_DATA -> R.string.appr_kind_phone
        ActionKind.SECRET_EXFIL -> R.string.appr_kind_secret_exfil
        ActionKind.WRITE_OUTSIDE_SANDBOX -> R.string.appr_kind_outside_sandbox
        ActionKind.KILL_FOREIGN -> R.string.appr_kind_kill_foreign
    }

    /**
     * The tool card's neutral line for a call the level decided without a card: « Fait automatiquement » for an allow,
     * « Bloqué : action interdite » for a hard-deny; null when the call went through a card (nothing to add).
     */
    @StringRes
    fun autoLine(ran: com.jarves.mh.hooks.ApprovalBroker.AutoRan?): Int? = when (ran?.verdict) {
        com.jarves.mh.hooks.PolicyVerdict.ALLOW -> R.string.appr_done_auto
        com.jarves.mh.hooks.PolicyVerdict.DENY -> R.string.appr_done_denied
        else -> null
    }

    /**
     * The [autoRan] entry that belongs to one tool card: same project, same tool, same command or path, newest first, and
     * decided within [WINDOW_MS] of the card's own start ([startedAt]). CRITIC_F5 S1: without the window an old Libre run
     * of `git push` put « Fait automatiquement » under a `git push` the person approved later. No start time = no line.
     */
    fun match(
        autoRan: List<com.jarves.mh.hooks.ApprovalBroker.AutoRan>,
        slug: String,
        tool: String,
        commandOrPath: String,
        startedAt: Long?,
    ): com.jarves.mh.hooks.ApprovalBroker.AutoRan? {
        if (startedAt == null) return null
        val cmd = com.jarves.mh.outlaw.connect.KeyDetector.redact(commandOrPath).trim()
        return autoRan.lastOrNull {
            it.slug == slug && it.tool.equals(tool, ignoreCase = true) && it.commandOrPath.trim() == cmd &&
                kotlin.math.abs(it.at - startedAt) <= WINDOW_MS
        }
    }

    /** The hook decides a call just before the engine reports it started; a minute either side covers a slow phone. */
    const val WINDOW_MS = 60_000L
}
