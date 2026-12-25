package com.jarves.mh.ui.hermes

import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.PrimaryButton
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.hermes.HermesKit
import com.jarves.mh.outlaw.hermes.HermesLive
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File

/**
 * DSP-A (C70/P22, LAYOUT_PLAN §8): the Hermes tab root — [HermesRoute] for [projectId] (no back chevron at a tab
 * root), or an honest empty state when no project is open yet or Hermes is not wired.
 */
@Composable
internal fun HermesTabRoute(
    projectId: String?,
    onPickProject: () -> Unit,
    onBack: (() -> Unit)? = null,
    /** Critic F4 M4: a free chat (QUICK_PROJECT) writes to the global store, so its page is the global one. */
    isQuickChat: (String) -> Boolean = { false },
    /** Critic F4 S6: Réglages › Mémoire is app-wide: always the global store. */
    global: Boolean = false,
) {
    val kit = HermesLive.kit
    val context = LocalContext.current
    if (kit == null) {
        HermesTabEmpty(onPickProject)
        return
    }
    val shown = if (global) null else hermesProjectFor(projectId, isQuickChat)
    // Critic F4 S6: from a project's page, its « Global » row opens the global store; back returns to the project.
    var showGlobal by androidx.compose.runtime.saveable.rememberSaveable(shown) { androidx.compose.runtime.mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = showGlobal) { showGlobal = false }
    if (shown == null || showGlobal) {
        // F4: no project open: the global memory and skills, the same ones every chat's agent reads (HermesKit.snapshotFor,
        // the global skills in RepoExtensions), not an empty state.
        HermesRoute(kit, HermesKit.GLOBAL_ID, kit.globalRoot, if (showGlobal) ({ showGlobal = false }) else onBack, global = true)
        return
    }
    // Same workspace directory the view model gives the project's runs (MainViewModel: filesDir/workspaces/<id>).
    val workspace = remember(shown) { File(context.filesDir, "workspaces/$shown") }
    HermesRoute(kit, shown, workspace, onBack, onOpenGlobal = { showGlobal = true })
}

/** The project whose store the page shows; null = the global store (no project, or a free chat: HermesKit.scopeFor). */
internal fun hermesProjectFor(projectId: String?, isQuickChat: (String) -> Boolean): String? = projectId?.takeUnless(isQuickChat)

internal const val HERMES_EMPTY_FRACTION = 0.86f
internal const val HERMES_EMPTY_TAG = "hermes-empty"
internal const val HERMES_EMPTY_ICON_TAG = "hermes-empty-icon"

@Composable
internal fun HermesTabEmpty(onPickProject: () -> Unit) {
    val c = OutlawTheme.colors
    // DR-DSPOLISH MUST-2: a tab root like the others — LargeTitleScaffold with the « Hermes » large title (glass nav
    // bar, the shell's floating tab bar as its sibling), the honest empty state on the grouped page below it.
    LargeTitleScaffold(title = stringResource(R.string.v2b2_memory_skills), grouped = true) {
        item(key = "hermes-empty") {
            // DS11 (DR-DSPOLISH2 S2): centred in the viewport left under the large title, not pinned 56 dp under it.
            // DS11b (RV-DS11 MUST-1): a MINIMUM height, not a fixed one — the invisible spacer gives the item ≈ 86 % of
            // the list's padded height and the column is centred over it; when the column is taller (landscape, font
            // 150-200 %) the item grows with it and the list scrolls, so nothing overlaps the large title or the tab bar.
            val minHeight = Modifier.fillParentMaxHeight(HERMES_EMPTY_FRACTION)
            Box(
                Modifier.fillParentMaxWidth().testTag(HERMES_EMPTY_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Spacer(minHeight)
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(OutlawIcons.Bot, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(48.dp).testTag(HERMES_EMPTY_ICON_TAG))
                    Spacer(Modifier.height(16.dp))
                    Text(
                        stringResource(R.string.dspa_hermes_empty_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = c.textPrimary,
                        textAlign = TextAlign.Center,
                    )
                    // 2.2 copy cut: the title is the whole message (the body repeated it word for word).
                    Spacer(Modifier.height(24.dp))
                    PrimaryButton(stringResource(R.string.dspa_hermes_pick), onPickProject)
                }
            }
        }
    }
}
