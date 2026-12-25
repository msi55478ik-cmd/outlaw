package com.jarves.mh.ui.agy

import com.jarves.mh.data.AppPreferences
import com.jarves.mh.model.AgentKind

/**
 * Signing out of agy: its conversations, its models list and its /usage rows go (another account may see different
 * models and has its own quota; critic R2 S2). The rows are also kept per account, so a switch without a sign-out
 * never shows the previous account's either.
 */
internal fun forgetAgyAccount(preferences: AppPreferences, reports: AgyReportCache = AgyReportCache.shared) {
    preferences.clearAgentConversations(AgentKind.ANTIGRAVITY)
    preferences.antigravityModelsCache = emptyList()
    preferences.antigravityModelsFetchedAt = 0L
    reports.clear()
}
