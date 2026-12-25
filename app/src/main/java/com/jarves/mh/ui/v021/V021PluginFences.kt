package com.jarves.mh.ui.v021

import androidx.compose.runtime.Composable
import com.jarves.mh.ui.v021.plugins.AutomationCard
import com.jarves.mh.ui.v021.plugins.AutomationDraft
import com.jarves.mh.ui.v021.plugins.LocalV021PluginHost
import com.jarves.mh.ui.v021.plugins.PluginProposal
import com.jarves.mh.ui.v021.plugins.PluginProposalCard

/**
 * OUTLAW 0.2.1 — the plugins / automations lane (P)'s in-thread blocks (see [V021Fences]). Owned by that lane only.
 * ```outlaw-plugin {"id","why"} → n°7's « <Plugin> aiderait pour ça » card; ```outlaw-schedule {…} → n°22's automation
 * card. A block that does not parse stays code (nothing half-filled). Buttons come from [LocalV021PluginHost], provided
 * by the chat; without it the cards draw without buttons.
 */
object V021PluginFences : FenceRenderer {
    override fun handles(language: String, code: String): Boolean = when (language) {
        PluginProposal.LANG -> PluginProposal.parse(code) != null
        AutomationDraft.LANG -> AutomationDraft.parse(code) != null
        else -> false
    }

    @Composable
    override fun Render(language: String, code: String, scope: String?) {
        val host = LocalV021PluginHost.current
        when (language) {
            PluginProposal.LANG -> PluginProposal.parse(code)?.let { PluginProposalCard(it, scope, host) }
            AutomationDraft.LANG -> AutomationDraft.parse(code)?.let { AutomationCard(it, scope, host?.automations) }
        }
    }
}
