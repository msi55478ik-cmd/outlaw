package com.jarves.mh.ui.herdr

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.herdr.Herdr
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.runtime.herdr.HerdrInstaller
import com.jarves.mh.runtime.herdr.HerdrPins
import com.jarves.mh.runtime.herdr.HerdrPrefs
import com.jarves.mh.runtime.herdr.HerdrRuntime
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.SecondaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.OutlawSwitch
import com.jarves.mh.ui.theme.OutlawTheme

const val HERDR_PANEL_TAG = "herdr_panel"
const val HERDR_CHIP_TAG = "herdr_chip_"
const val HERDR_ROW_TAG = "herdr_row_"

/** The state's words and dot colour (a question in the accent, blocked in the warning tone). */
@Composable
fun herdrStateLabel(s: Herdr.State): String = stringResource(
    when (s) {
        Herdr.State.TRAVAILLE -> R.string.v025_herdr_working
        Herdr.State.BLOQUE -> R.string.v025_herdr_blocked
        Herdr.State.QUESTION -> R.string.v025_herdr_question
        Herdr.State.FINI -> R.string.v025_herdr_done
        Herdr.State.INACTIF -> R.string.v025_herdr_idle
    },
)

@Composable
fun herdrStateColor(s: Herdr.State): Color {
    val c = OutlawTheme.colors
    return when (s) {
        Herdr.State.TRAVAILLE -> com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
        Herdr.State.BLOQUE -> c.warning
        Herdr.State.QUESTION -> c.danger
        Herdr.State.FINI -> c.success
        Herdr.State.INACTIF -> c.textTertiary
    }
}

/** « 12 s », « 4 min », « 2 h » since [sinceMs]. */
@Composable
fun herdrElapsed(nowMs: Long, sinceMs: Long?): String {
    if (sinceMs == null || sinceMs <= 0L) return ""
    val s = ((nowMs - sinceMs) / 1000).coerceAtLeast(0)
    // 0.2.5 ROOT STEER 4: the locale's own unit and digits (« ١٢ ث » in Arabic, « 12 s » in French), isolated so it keeps
    // its order inside a row of the other direction.
    return com.jarves.mh.ui.design.bidiIsolate(
        when {
            s < 60 -> stringResource(R.string.v025_dur_s, s.toInt())
            s < 3600 -> stringResource(R.string.v025_dur_min, (s / 60).toInt())
            else -> stringResource(R.string.v025_dur_h, (s / 3600).toInt())
        },
    )
}

/**
 * 0.2.5 item 8: the native « Agents » panel over Herdr — chips Tous / Travaille / Bloqué / Question / Fini / Inactif with
 * their counts, then one row per agent (status dot, name, engine, folder, live timer; threebot's Working / Settled rows),
 * the ones that need the person first. [onOpen] opens that agent's terminal.
 */
@Composable
fun HerdrAgentsPanel(
    agents: List<Herdr.Agent>,
    since: Map<String, Long> = emptyMap(),
    initialFilter: Herdr.State? = null,
    nowMs: Long? = null,
    onOpen: (Herdr.Agent) -> Unit = {},
) {
    val c = OutlawTheme.colors
    var filter by remember { mutableStateOf(initialFilter) }
    var now by remember { mutableLongStateOf(nowMs ?: System.currentTimeMillis()) }
    if (nowMs == null) LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(1_000); now = System.currentTimeMillis() } }
    val counts = Herdr.counts(agents)
    Column(Modifier.fillMaxWidth().testTag(HERDR_PANEL_TAG), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(stringResource(R.string.v025_herdr_all, agents.size), filter == null, HERDR_CHIP_TAG + "all") { filter = null }
            Herdr.State.values().forEach { s -> Chip(stringResource(R.string.v025_herdr_chip, herdrStateLabel(s), counts[s] ?: 0), filter == s, HERDR_CHIP_TAG + s.name, herdrStateColor(s)) { filter = if (filter == s) null else s } }
        }
        val shown = Herdr.filter(agents, filter)
        if (shown.isEmpty()) Text(stringResource(R.string.v025_herdr_empty), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(vertical = 12.dp))
        shown.forEach { a ->
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).background(c.surfaceRaised, RoundedCornerShape(14.dp)).clickable { onOpen(a) }
                    .padding(horizontal = 14.dp, vertical = 10.dp).testTag(HERDR_ROW_TAG + a.paneId),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(Modifier.size(10.dp).background(herdrStateColor(a.state), CircleShape))
                Column(Modifier.weight(1f)) {
                    Text(a.name, style = MaterialTheme.typography.titleSmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        com.jarves.mh.ui.design.joinParts(*listOfNotNull(a.kind?.takeIf { it != a.name }, a.cwd?.substringAfterLast('/')?.ifBlank { null }).toTypedArray()),
                        style = MaterialTheme.typography.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(herdrStateLabel(a.state), style = MaterialTheme.typography.labelMedium, color = herdrStateColor(a.state))
                    Text(herdrElapsed(now, since[a.paneId]), style = MaterialTheme.typography.labelSmall, color = c.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, tag: String, dot: Color? = null, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val accent = com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
    // 0.2.6 polish: a 48 dp target around the 40 dp pill (the pill keeps its look; the finger gets the room).
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) { Row(
        Modifier.heightIn(min = 40.dp).background(if (selected) accent.copy(alpha = 0.16f) else c.surfaceRaised, RoundedCornerShape(20.dp))
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (dot != null) Box(Modifier.size(8.dp).background(dot, CircleShape))
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (selected) accent else c.textPrimary, modifier = Modifier.testTag(tag + "_text"))
    } }
}


/** The Moteurs row's state for Herdr (null in ExperimentalEnginesUi = the row is hidden, as in the older goldens). */
data class HerdrEngineUi(
    val on: Boolean = false,
    val installed: Boolean = false,
    val installing: Boolean = false,
    val progress: Float = 0f,
    val installFailed: Boolean = false,
    val running: Boolean = false,
    val agents: List<Herdr.Agent> = emptyList(),
    val since: Map<String, Long> = emptyMap(),
    val nowMs: Long? = null,
    val onSetOn: (Boolean) -> Unit = {},
    val onInstall: () -> Unit = {},
    val onCancelInstall: () -> Unit = {},
    val onRemove: () -> Unit = {},
    val onOpenAgent: (Herdr.Agent) -> Unit = {},
)

@Composable
fun rememberHerdrEngineUi(openInTerminal: (String) -> Unit): HerdrEngineUi {
    val context = androidx.compose.ui.platform.LocalContext.current
    val install by HerdrRuntime.install.collectAsState()
    val running by HerdrRuntime.running.collectAsState()
    val agents by HerdrRuntime.agents.collectAsState()
    var on by remember { mutableStateOf(HerdrPrefs.on(context)) }
    val installed = remember(install.tick) { HerdrInstaller(context.applicationContext, RuntimeInstaller(context.applicationContext)).isInstalled() }
    return HerdrEngineUi(
        on = on, installed = installed, installing = install.installing, progress = install.progress, installFailed = install.failed,
        running = running, agents = agents, since = HerdrRuntime.since,
        onSetOn = { v -> on = v; HerdrPrefs.setOn(context, v); if (v) { if (installed) HerdrRuntime.start(context) } else HerdrRuntime.stop(context) },
        onInstall = { HerdrRuntime.install(context) },
        onCancelInstall = { HerdrRuntime.cancelInstall() },
        onRemove = { on = false; HerdrPrefs.setOn(context, false); HerdrRuntime.remove(context) },
        // The agent's own terminal, attached through Herdr (detaching leaves it running).
        onOpenAgent = { a -> openInTerminal("HERDR_SOCKET_PATH=${HerdrPins.GUEST_SOCKET} ${HerdrPins.GUEST_BINARY} agent attach ${a.paneId}") },
    )
}

/** Herdr's sheet: what it does, its size, the on switch, install / remove, then the Agents panel while it runs. */
@Composable
fun HerdrSheetContent(ui: HerdrEngineUi) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = IosMetrics.layoutMargin, vertical = Space.s3),
        verticalArrangement = Arrangement.spacedBy(Space.s3),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.s2)) {
            Text("Herdr", style = MaterialTheme.typography.titleLarge, color = c.textPrimary, modifier = Modifier.weight(1f, fill = false))
            com.jarves.mh.ui.engines.ExperimentalPill()
        }
        Text(stringResource(R.string.v025_herdr_sub), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        if (!ui.installed) Text(stringResource(R.string.v025_herdr_size, HerdrPins.DOWNLOAD_MB_APPROX), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
        Row(Modifier.fillMaxWidth().heightIn(min = IosMetrics.minTouch), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.v025_herdr_enable), style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, modifier = Modifier.weight(1f))
            OutlawSwitch(checked = ui.on, onCheckedChange = ui.onSetOn, modifier = Modifier.testTag("herdr_on"), contentDescription = stringResource(R.string.v025_herdr_enable))
        }
        when {
            ui.installing -> {
                com.jarves.mh.ui.design.OutlawProgress(ui.progress, stringResource(R.string.engm_installing, (ui.progress * 100).toInt()))
                SecondaryButton(text = stringResource(R.string.engm_cancel), onClick = ui.onCancelInstall, modifier = Modifier.fillMaxWidth())
            }
            !ui.installed -> PrimaryButton(
                text = stringResource(if (ui.installFailed) R.string.engm_retry else R.string.v025_herdr_install),
                onClick = ui.onInstall, enabled = ui.on, modifier = Modifier.fillMaxWidth().testTag("herdr_install"),
            )
            else -> {
                if (ui.on) {
                    Text(stringResource(R.string.v025_herdr_title), style = MaterialTheme.typography.titleMedium, color = c.textPrimary)
                    HerdrAgentsPanel(ui.agents, ui.since, nowMs = ui.nowMs, onOpen = ui.onOpenAgent)
                }
                OutlawButton(text = stringResource(R.string.v025_herdr_remove), onClick = ui.onRemove, kind = ButtonKind.Danger, modifier = Modifier.fillMaxWidth().testTag("herdr_remove"))
            }
        }
    }
}
