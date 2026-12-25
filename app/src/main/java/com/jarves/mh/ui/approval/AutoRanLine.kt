package com.jarves.mh.ui.approval

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.hooks.ApprovalBroker
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * Approvals rework (Guest 2026-10-26 10:18Z): the small neutral line under a tool card when the project's level decided
 * the call without a card — « Fait automatiquement » (allowed by Auto/Libre) or « Bloqué : action interdite » (hard
 * deny). Nothing is drawn for a call that went through a card. Kept out of ChatScreen.kt on purpose: the tool card calls
 * `AutoRanLine(ApprovalKindText.match(autoRan, slug, tool, commandOrPath))` with the broker's `autoRan` flow
 * (MainViewModel.toolBackends.autoRan()). Lucide glyph, no emoji; text, not colour, carries the meaning.
 *
 * F5 (AUDIT A P1 #41): shown — ChatScreen's ToolCard composes it under the card from LocalAutoRan (PocketDevApp provides
 * the open project's slug and the broker's flow).
 */
@Composable
fun AutoRanLine(ran: ApprovalBroker.AutoRan?, modifier: Modifier = Modifier) {
    val res = ApprovalKindText.autoLine(ran) ?: return
    val c = OutlawTheme.colors
    val denied = ran?.verdict == com.jarves.mh.hooks.PolicyVerdict.DENY
    Row(modifier.heightIn(min = 20.dp).testTag(if (denied) "tool_auto_denied" else "tool_auto_ran"), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (denied) OutlawIcons.Shield else OutlawIcons.Zap, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(12.dp))
        Spacer(Modifier.width(4.dp))
        Text(stringResource(res), style = IosType.footnote, color = c.textTertiary)
    }
}
