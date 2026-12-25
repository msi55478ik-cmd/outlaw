package com.jarves.mh.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.LinuxUpgradeCard
import com.jarves.mh.ui.LinuxUpgradeState
import com.jarves.mh.ui.cardVisible
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.engines.IosBackLink
import com.jarves.mh.ui.theme.OutlawTheme

/** « Mise à jour » capsule on the Réglages › Linux row when a base update is offered (DSP-B, LAYOUT_PLAN §5). */
@Composable
fun LinuxUpdateBadge() {
    Text(
        stringResource(R.string.dspb_update_badge),
        style = IosType.footnote,
        // DSP-B5: ink by contrast (white on dark-mode primary was illegible), same rule as the Moteurs badges.
        color = com.jarves.mh.ui.engines.inkOn(MaterialTheme.colorScheme.primary),
        modifier = Modifier.testTag("linux_update_badge").background(MaterialTheme.colorScheme.primary, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/**
 * Réglages › Linux (DSP-B, LAYOUT_PLAN §9): a pushed page with the base's status card (distro, size) and, only when an
 * offer exists, the update card (« Mettre à jour » / « Plus tard », progress, result). Replaces the inline offer card
 * that sat on the Réglages root (P14C solved by removal).
 */
@Composable
fun LinuxPage(
    upgrade: LinuxUpgradeState,
    sizeLabel: String?,
    onUpgrade: () -> Unit,
    onDismissResult: () -> Unit,
    onBack: () -> Unit,
    /** 0.2.0 AB5/AB6: Mettre à jour · Réparer · Réinitialiser, and « ne répond pas » with « Réessayer » (null = none). */
    computer: ComputerActions? = null,
) {
    BackHandler(onBack = onBack)
    var reachable by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<Boolean?>(null) }
    var probes by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(computer, probes) { if (computer != null) reachable = runCatching { computer.reachable() }.getOrDefault(false) }
    val settingsTitle = stringResource(R.string.settings_title)
    LargeTitleScaffold(
        title = stringResource(R.string.dspb_linux),
        grouped = true,
        navigation = { IosBackLink(settingsTitle, onBack = onBack) },
    ) {
        item(key = "linux_status") {
            InsetGroupedSection() {
                InsetGroupedRow(
                    title = stringResource(R.string.d6_st_linux), // 2.2: the base's name lives in « À propos »
                    value = if (upgrade.cardVisible()) stringResource(R.string.dspb_linux_update_available) else null,
                    trailing = { Text(sizeLabel ?: "—", style = IosType.body, color = OutlawTheme.colors.textSecondary) },
                    divider = false,
                )
            }
        }
        if (computer != null && reachable == false) item(key = "linux_unreachable") {
            ComputerUnreachableCard(onRetry = { reachable = null; probes++ }, modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 10.dp))
        }
        if (computer != null) item(key = "linux_actions") {
            ComputerActionsSection(computer, canUpdate = upgrade.cardVisible(), onUpdate = onUpgrade)
        }
        if (upgrade.cardVisible()) {
            item(key = "linux_upgrade") {
                LinuxUpgradeCard(
                    upgrade,
                    onUpgrade = onUpgrade,
                    onDismissResult = onDismissResult,
                    modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 10.dp),
                )
            }
        }
    }
}
