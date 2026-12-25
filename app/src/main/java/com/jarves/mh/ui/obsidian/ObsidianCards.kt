package com.jarves.mh.ui.obsidian

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/** Actions the chat's Smart Tool Cards can take that live outside the chat (provided by the mission screen). */
class ObsidianActions(
    /** « Installer / Tester l'APK »: install (or open) the project's latest debug APK. */
    val installApk: (() -> Unit)? = null,
)

val LocalObsidianActions = staticCompositionLocalOf { ObsidianActions() }

/** « +24 −2 » in emerald / coral, mono digits. */
@Composable
fun DiffCounter(added: Int, removed: Int, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("+$added", style = ObsidianType.code.copy(fontWeight = FontWeight.W600), color = obsidianAccent(ObsidianAccent.EMERALD), maxLines = 1)
            Text("\u2212$removed", style = ObsidianType.code.copy(fontWeight = FontWeight.W600), color = obsidianAccent(ObsidianAccent.CORAL), maxLines = 1)
        }
    }
}

/** « 0,8 s » in the person's locale. */
@Composable
fun shortSeconds(ms: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return stringResource(R.string.l03_tool_seconds, String.format(locale, "%.1f", ms / 1000.0))
}

/** Consecutive reads/searches folded: « ✓ 3 fichiers inspectés · 0,8 s ▾ », the basenames one tap away. */
@Composable
fun ReadGroupRow(names: List<String>, totalMillis: Long?, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    var open by rememberSaveable(names.joinToString("|")) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth().testTag(READ_GROUP_TAG)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { open = !open }
                .heightIn(min = 40.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(OutlawIcons.Check, null, Modifier.size(15.dp), tint = obsidianAccent(ObsidianAccent.EMERALD))
            Spacer(Modifier.width(8.dp))
            Text(
                pluralStringResource(R.plurals.obs_files_inspected, names.size, names.size) + (totalMillis?.let { com.jarves.mh.ui.design.joinSeparator() + shortSeconds(it) } ?: ""),
                style = ObsidianType.pill.copy(fontWeight = FontWeight.W500),
                color = c.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(Icons.Outlined.ExpandMore, null, Modifier.size(16.dp).rotate(if (open) 180f else 0f), tint = c.textTertiary)
        }
        AnimatedVisibility(open, enter = expandVertically(ObsidianMotion.springNoBounce()), exit = shrinkVertically(ObsidianMotion.springNoBounce())) {
            Column(Modifier.padding(start = 27.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    names.forEach { n ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Search, null, Modifier.size(12.dp), tint = c.textTertiary)
                            Spacer(Modifier.width(6.dp))
                            Text(n, style = ObsidianType.code.copy(fontSize = ObsidianType.caption.fontSize), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/**
 * The « Android Build Pipeline » card: Configuration → Résolution → Compilation → Packaging → APK prêt, a circular
 * gauge, the console's last lines while it runs, and « Installer / Tester l'APK » once the APK exists.
 */
@Composable
fun BuildPipelineCard(output: String, running: Boolean, failed: Boolean, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val stage = GradlePipeline.stage(output, finished = !running, failed = failed)
    val progress by animateFloatAsState(GradlePipeline.progress(stage), ObsidianMotion.springNoBounce(), label = "gradle-gauge")
    val ice = obsidianAccent(ObsidianAccent.ICE)
    val emerald = obsidianAccent(ObsidianAccent.EMERALD)
    val ready = stage == GradlePipeline.Stage.READY
    // beta2 (Guest 2026-10-24): a confirm haptic the moment a build this card saw running reaches 100 % — never for a
    // build restored already finished.
    val readyHaptic = androidx.compose.ui.platform.LocalHapticFeedback.current
    val sawRunning = androidx.compose.runtime.remember { booleanArrayOf(false) }
    if (running) sawRunning[0] = true
    androidx.compose.runtime.LaunchedEffect(ready) {
        if (com.jarves.mh.ui.motion.OutlawHaptics.buildReachedFull(sawRunning[0], ready, failed)) {
            sawRunning[0] = false
            com.jarves.mh.ui.motion.OutlawHaptics.confirm(readyHaptic)
        }
    }
    Column(
        modifier
            .fillMaxWidth()
            .testTag(BUILD_PIPELINE_TAG)
            .obsidianGlass(RoundedCornerShape(16.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SemanticTile(Icons.Outlined.Android, if (ready) ObsidianAccent.EMERALD else ObsidianAccent.ICE, size = 30.dp, iconSize = 16.dp, corner = 9.dp)
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.obs_build_title), style = ObsidianType.pill, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            when {
                failed -> Icon(OutlawIcons.Close, stringResource(R.string.l03_tool_failed), Modifier.size(18.dp), tint = c.danger)
                else -> CircularGauge(progress, if (ready) emerald else ice, size = 22.dp)
            }
        }
        val stages = listOf(R.string.obs_build_configure, R.string.obs_build_resolve, R.string.obs_build_compile, R.string.obs_build_package, R.string.obs_build_ready)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            stages.forEachIndexed { i, res ->
                val done = i < stage.ordinal || ready
                val current = i == stage.ordinal && !ready
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(
                                when {
                                    failed && current -> c.danger
                                    done -> emerald
                                    current -> ice
                                    else -> c.borderStrong
                                },
                            ),
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        stringResource(res),
                        style = ObsidianType.caption.copy(fontSize = ObsidianType.pill.fontSize, fontWeight = if (current) FontWeight.W600 else FontWeight.W500),
                        color = if (done || current) c.textPrimary else c.textTertiary,
                        maxLines = 1,
                    )
                }
            }
        }
        val install = LocalObsidianActions.current.installApk
        if (ready && install != null) {
            WhitePill(stringResource(R.string.obs_build_install), install, Modifier.fillMaxWidth().testTag(APK_INSTALL_TAG), height = 44.dp)
        }
    }
}

/** « APK Debug prêt » (AUDIT v3 §2.3): the APK a command produced, « 📲 Installer l'APK » in one tap. */
@Composable
fun ApkReadyCard(apkPath: String, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val install = LocalObsidianActions.current.installApk
    Column(
        modifier
            .fillMaxWidth()
            .testTag(APK_READY_TAG)
            .obsidianGlass(SquircleShape(18.dp), obsidianGlassFill(), specularBorder(), shadow = 0.dp)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SemanticTile(Icons.Outlined.Android, ObsidianAccent.EMERALD, size = 30.dp, iconSize = 16.dp, corner = 9.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.obs_apk_ready), style = ObsidianType.pill, color = c.textPrimary, maxLines = 1)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(apkPath.substringAfterLast('/'), style = ObsidianType.code.copy(fontSize = ObsidianType.caption.fontSize), color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (install != null) WhitePill(stringResource(R.string.obs_build_install), install, Modifier.fillMaxWidth().testTag(APK_INSTALL_TAG), height = 44.dp)
    }
}

/** A circular gauge (Dynamic Island, build card). */
@Composable
fun CircularGauge(progress: Float, color: Color, size: Dp = 18.dp, stroke: Dp = 2.4.dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size)) {
        val s = stroke.toPx()
        val d = this.size.minDimension - s
        val tl = Offset(s / 2f, s / 2f)
        drawArc(color.copy(alpha = 0.25f), 0f, 360f, false, topLeft = tl, size = Size(d, d), style = Stroke(s))
        drawArc(color, -90f, 360f * progress.coerceIn(0f, 1f), false, topLeft = tl, size = Size(d, d), style = Stroke(s, cap = StrokeCap.Round))
    }
}

const val READ_GROUP_TAG = "obsidian-read-group"
const val BUILD_PIPELINE_TAG = "obsidian-build-pipeline"
const val APK_READY_TAG = "obsidian-apk-ready"
const val APK_INSTALL_TAG = "obsidian-apk-install"
