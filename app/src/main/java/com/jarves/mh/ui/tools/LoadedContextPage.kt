package com.jarves.mh.ui.tools

import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.outlaw.ux.LoadedContext
import com.jarves.mh.outlaw.ux.RepoExtensions
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** IDEAS-1b (5): the project's « Ce que l'agent a chargé » page, read off the main thread. */
@Composable
fun LoadedContextRoute(projectPath: String, onBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lines by produceState<List<LoadedContext.Line>?>(null, projectPath) {
        value = withContext(Dispatchers.IO) {
            // Same plugin-approval store as the native engine's OutlawUx (stateDir outlaw/engine, extensions in /ux).
            // RV-v24 design MUST 2: the same skill roots as the engine (the Linux home's own skills and the bundled ones).
            val home = com.jarves.mh.outlaw.brain.AgentBrain.guestHome(context)
            val ext = RepoExtensions(
                File(context.filesDir, "outlaw/engine/ux"),
                com.jarves.mh.outlaw.hermes.HermesKit.globalRootIn(File(context.filesDir, "outlaw/engine/hermes")),
                guestHome = { home },
                systemSkillsRoot = { com.jarves.mh.outlaw.ux.SystemSkills.forApp(context, home, com.jarves.mh.BuildConfig.VERSION_CODE.toString()) },
            )
            runCatching { LoadedContext.collect(File(projectPath), ext, home) }.getOrDefault(emptyList())
        }
    }
    LoadedContextPage(lines, onBack)
}

/** Settings-style grouped page (approved redesign: LargeTitleScaffold + inset grouped sections). null = still reading. */
@Composable
fun LoadedContextPage(lines: List<LoadedContext.Line>?, onBack: () -> Unit) {
    val notApproved = stringResource(R.string.ideas_loaded_not_approved)
    // DS11b: at large text (isLargeText, ≥ 130 %, the matrix-wide rule) a trailing status squeezes the text column until the origin path wraps letter by letter
    // (font 150 %: « .outlaw/plugins/lint-pack » on 3 lines) — stack the status under the subtitle there, like iOS does at
    // accessibility sizes.
    val stackStatus = com.jarves.mh.ui.design.isLargeText()
    LargeTitleScaffold(
        title = stringResource(R.string.ideas_loaded_title),
        // IDEAS-1d (DR SHOULD S3): the same back control as the Git/Hooks/MCP pages opened from the same « … » menu.
        navigation = {
            // DRFIX8 (DR-DRFIX6 M2): the one back link, naming the parent (the chat's « … » menu opened it).
            com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.tab_chat), onBack = onBack)
        },
        bottomBar = null,
        grouped = true,
    ) {
        val all = lines.orEmpty()
        if (lines != null && all.isEmpty()) {
            item(key = "empty") {
                InsetGroupedSection() {
                    InsetGroupedRow(title = stringResource(R.string.ideas_loaded_empty), divider = false)
                }
            }
        }
        val kinds = LoadedContext.Kind.values().filter { k -> all.any { it.kind == k } }
        kinds.forEach { kind ->
            val rows = all.filter { it.kind == kind }
            item(key = kind.name) {
                InsetGroupedSection(
                    header = stringResource(kindLabel(kind)),
                ) {
                    rows.forEachIndexed { i, l ->
                        InsetGroupedRow(
                            title = l.name,
                            value = loadedRowSubtitle(l),
                            trailing = if (l.active || stackStatus) null else { { NotApprovedLabel(notApproved) } },
                            below = if (l.active || !stackStatus) null else { { NotApprovedLabel(notApproved, androidx.compose.ui.Modifier.padding(top = 4.dp)) } },
                            divider = i < rows.lastIndex,
                        )
                    }
                }
            }
        }
    }
}

/** DS11 (DR-IDEAS1 S4): the origin is shown only when it says something the title does not (« OUTLAW.md / OUTLAW.md »). */
internal fun loadedRowSubtitle(l: LoadedContext.Line): String? = l.origin.takeUnless { it.isBlank() || it == l.name }

/** DS11 (DR-IDEAS1 S5): an inactive plugin/MCP reads as a trailing status (Graphite warning = triangle + text), not grey prose. */
@Composable
private fun NotApprovedLabel(text: String, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier) {
    val c = com.jarves.mh.ui.theme.OutlawTheme.colors
    androidx.compose.foundation.layout.Row(modifier, verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Icon(
            androidx.compose.material.icons.Icons.Outlined.WarningAmber, contentDescription = null, tint = c.warning,
            modifier = androidx.compose.ui.Modifier.size(15.dp),
        )
        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.width(4.dp))
        androidx.compose.material3.Text(text, style = com.jarves.mh.ui.design.ios.IosType.footnote, color = c.textPrimary, maxLines = 1)
    }
}

private fun kindLabel(k: LoadedContext.Kind): Int = when (k) {
    LoadedContext.Kind.RULES -> R.string.ideas_loaded_rules
    LoadedContext.Kind.SKILL -> R.string.ideas_loaded_skills
    LoadedContext.Kind.AGENT -> R.string.ideas_loaded_agents
    LoadedContext.Kind.HOOK -> R.string.ideas_loaded_hooks
    LoadedContext.Kind.PLUGIN -> R.string.ideas_loaded_plugins
    LoadedContext.Kind.MCP -> R.string.ideas_loaded_mcp
}
