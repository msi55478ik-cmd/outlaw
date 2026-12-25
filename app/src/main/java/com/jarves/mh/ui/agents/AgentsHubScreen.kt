package com.jarves.mh.ui.agents

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.design.ios.RowIconTile
import com.jarves.mh.ui.engines.BrandTile
import com.jarves.mh.ui.engines.EngineId
import com.jarves.mh.ui.engines.EngineRowState
import com.jarves.mh.ui.engines.engineShortStatus
import com.jarves.mh.ui.engines.logo
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * UXV1 (D-UXV1-1): what the Agents tab shows — the engines, the engines' own web interfaces, the project memory
 * (Hermes) and self-improvement.
 * beta-4 (Guest 2026-10-27 01:39 « Et les phrases enlève ça », 01:42 « ça fait quoi ici »): no footers and no descriptive
 * subtitles (only live values: an engine's state, « À installer d’abord »); the info-only « Agents spécialisés » rows and
 * the Coffre / Linux rows (Réglages has them) are gone; « Auto-amélioration » is the real switch (HarnessStore.off).
 */
data class AgentsHubUi(
    val engines: List<EngineRowState> = emptyList(),
    /** null = not read yet (the switch is drawn off and disabled until it is). */
    val selfImproveOff: Boolean? = null,
    val openCodeInstalled: Boolean = false,
    val dshInstalled: Boolean = false,
    val onOpenEngine: (EngineId) -> Unit = {},
    val onOpenHermes: () -> Unit = {},
    /** v23-int (critic F1 S6): no project or a free chat — the row opens the global store, and says so. */
    val memoryGlobal: Boolean = false,
    /** Writes the same switch the Studio's self-improvement reads ([com.jarves.mh.outlaw.selfimprove.SelfImproveController.setOff]). */
    val onSetSelfImprove: (on: Boolean) -> Unit = {},
    /** Opens the engine's own web interface (OpenCode, DeepSeek Harness) in Outlaw. */
    val onOpenWebUi: (EngineId) -> Unit = {},
    /** beta-4 (Guest's capture, 01:34): the back link sits in the page's own bar — one top bar, no second frame above it. */
    val onBack: (() -> Unit)? = null,
)

const val AGENTS_HUB_TAG = "agents-hub"
const val AGENTS_HUB_SELF_SWITCH_TAG = "agents-hub-self-switch"

@Composable
fun AgentsHubScreen(ui: AgentsHubUi) {
    val c = OutlawTheme.colors
    LargeTitleScaffold(
        title = stringResource(R.string.uxv1_tab_agents),
        grouped = true,
        modifier = Modifier.testTag(AGENTS_HUB_TAG),
        navigation = ui.onBack?.let { back ->
            { com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.d6_back), description = stringResource(R.string.n_back_poste), onBack = back) }
        },
    ) {
        // Engines first: what new chats run on, each with its logo, its state and (before installing) its download.
        item(key = "hub-engines") {
            InsetGroupedSection(header = stringResource(R.string.uxv1_hub_engines)) {
                ui.engines.forEachIndexed { i, row ->
                    InsetGroupedRow(
                        title = com.jarves.mh.ui.design.keepTogether(row.id.brand),
                        value = hubEngineLine(row),
                        leading = { BrandTile(row.id.logo(), 29.dp) },
                        chevron = true,
                        divider = i < ui.engines.lastIndex,
                        onClick = { ui.onOpenEngine(row.id) },
                    )
                }
            }
        }
        // The engines' real interfaces (UXV1 C): one tap instead of six. The only subtitle is the live « not installed ».
        item(key = "hub-interfaces") {
            InsetGroupedSection(header = stringResource(R.string.uxv1_hub_interfaces)) {
                InsetGroupedRow(
                    title = stringResource(R.string.uxv1_hub_dsh_web),
                    value = if (ui.dshInstalled) null else stringResource(R.string.uxv1_hub_web_install_first),
                    leading = { BrandTile(EngineId.DEEPSEEK.logo(), 29.dp) },
                    chevron = true,
                    onClick = { if (ui.dshInstalled) ui.onOpenWebUi(EngineId.DEEPSEEK) else ui.onOpenEngine(EngineId.DEEPSEEK) },
                )
                InsetGroupedRow(
                    title = stringResource(R.string.uxv1_hub_opencode_web),
                    value = if (ui.openCodeInstalled) null else stringResource(R.string.uxv1_hub_web_install_first),
                    leading = { BrandTile(EngineId.OPENCODE.logo(), 29.dp) },
                    chevron = true,
                    divider = false,
                    onClick = { if (ui.openCodeInstalled) ui.onOpenWebUi(EngineId.OPENCODE) else ui.onOpenEngine(EngineId.OPENCODE) },
                )
            }
        }
        // The project memory: the title only (no project or chat name under it: a free chat's hidden container is named
        // after its first message, which read as « … sessions passées de Trouve ce qui casse le build »).
        item(key = "hub-memory") {
            InsetGroupedSection(header = stringResource(R.string.uxv1_hub_memory)) {
                InsetGroupedRow(
                    title = stringResource(if (ui.memoryGlobal) R.string.uxv1_hub_memory_global else R.string.uxv1_hub_hermes),
                    leading = { RowIconTile(Icons.Outlined.Psychology, Color.White, c.accent) },
                    chevron = true,
                    divider = false,
                    onClick = ui.onOpenHermes,
                )
            }
        }
        // Self-improvement: the real switch, the one the Studio reads (on = proposals are evaluated and kept).
        item(key = "hub-self") {
            InsetGroupedSection {
                val on = ui.selfImproveOff == false
                val loaded = ui.selfImproveOff != null
                InsetGroupedRow(
                    title = stringResource(R.string.uxv1_hub_self),
                    modifier = Modifier
                        .testTag(AGENTS_HUB_SELF_SWITCH_TAG)
                        .toggleable(value = on, enabled = loaded, role = Role.Switch, onValueChange = { ui.onSetSelfImprove(it) }),
                    leading = { RowIconTile(Icons.Outlined.AutoFixHigh, Color.White, c.accent) },
                    trailing = { OutlawSwitch(checked = on, onCheckedChange = null, enabled = loaded) },
                    divider = false,
                )
            }
        }
    }
}

/** One short line per engine: « Utilisé · » when new chats run on it (and it can), its state, and before an install its cost on 4G. */
@Composable
private fun hubEngineLine(row: EngineRowState): String {
    val sep = com.jarves.mh.ui.design.joinSeparator()
    val ready = row.builtIn || row.installed
    val parts = mutableListOf<String>()
    if (row.active && ready) parts += stringResource(R.string.uxv1_hub_engine_active)
    parts += engineShortStatus(row)
    if (!ready && !row.installing) com.jarves.mh.ui.engines.engineDownloadLine(row.id)?.let { parts += it }
    return parts.joinToString(sep)
}
