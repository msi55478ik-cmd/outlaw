package com.jarves.mh.outlaw.vault

/**
 * MCPX-A5-e (C98/ROOT steer): which chat shows (and answers) a key card. A card belongs to the chat whose project key IS
 * the requesting run's ToolContext.projectId — the same id the run, its approvals and its MCP pool are keyed by. Never the
 * slug or a display name: another project whose id happens to equal this one's slug must not see or answer its card.
 */
object VaultCardScope {
    fun belongsTo(request: SecretRequest, projectKey: String?): Boolean =
        projectKey != null && request.projectId != null && request.projectId == projectKey
}
