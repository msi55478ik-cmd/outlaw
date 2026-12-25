package com.jarves.mh.hooks

import java.util.concurrent.ConcurrentHashMap

/**
 * Approvals rework: the per-AGENT level override, by project slug, while that agent runs there; the broker would read it
 * through [ApprovalLevels.effective]'s `agentOverride` (MainViewModel.approvalLevelFor). Null = follow the project.
 *
 * NOT WIRED in 2.2 (critic B1 R1 S3): no agent has a level of its own yet (no picker on the agent page) and nothing calls
 * [set], so every agent runs at its project's level. Kept as the seam for that picker; tested only as a resolution rule.
 */
object ApprovalLevelOverrides {
    private val bySlug = ConcurrentHashMap<String, ApprovalLevel>()

    fun set(slug: String, level: ApprovalLevel?) {
        if (level == null) bySlug.remove(slug) else bySlug[slug] = level
    }

    fun get(slug: String): ApprovalLevel? = bySlug[slug]

    fun clear() = bySlug.clear()
}
