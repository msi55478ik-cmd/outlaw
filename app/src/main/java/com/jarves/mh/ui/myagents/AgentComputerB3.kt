package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.agents.AgentColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val AGENT_COMPUTER_TAG = "f22-agent-computer"
const val AGENT_COMPUTER_TERMINAL_TAG = "f22-agent-computer-terminal"
const val AGENT_COMPUTER_PREVIEW_TAG = "f22-agent-computer-preview"
const val AGENT_COMPUTER_STATUS_TAG = "f22-agent-computer-status"
const val AGENT_COMPUTER_UPGRADE_TAG = "f22-agent-computer-upgrade"

/**
 * Brief R4 (LAYOUTS « Ordinateur », Manus): what the computer page shows live. [preview] is the tail of the agent's
 * terminal (newest last); [onUpgrade] is non-null only when a newer Linux base is really available (the same
 * upgradeLinuxBase as Réglages › Linux); [upgrading] while it runs. F4: [onReset] (« Réinitialiser Linux ») wipes the
 * Ubuntu root for real (LinuxReset: projects kept) after a confirmation, [reset] is its progress or its error.
 */
class AgentComputerFeed(
    val preview: List<String> = emptyList(),
    val onUpgrade: (() -> Unit)? = null,
    val upgrading: Boolean = false,
    /**
     * Code critic B1 R4 S1: the project terminal, collected inside the Ordinateur page only while it is shown (not by the
     * whole workspace on every line). It is the project's terminal, not a log of the agent's own tool calls, so the
     * card says « Terminal du projet ».
     */
    val terminal: kotlinx.coroutines.flow.StateFlow<List<com.jarves.mh.ui.TerminalOutputLine>>? = null,
    val reset: com.jarves.mh.ui.LinuxResetPhase = com.jarves.mh.ui.LinuxResetPhase.Idle,
    val onReset: (() -> Unit)? = null,
    val onDismissResetError: () -> Unit = {},
    /** Critic F4 S5: checked before the confirmation (false = it says why and nothing opens). */
    val canReset: () -> Boolean = { true },
    /** 0.2.0 K1/K2: « Connecter un serveur » (the person's own server over SSH, or one made with their cloud token). */
    val server: RemoteServerController? = null,
)

const val AGENT_COMPUTER_SERVER_TAG = "v020-agent-computer-server"
const val AGENT_COMPUTER_RESET_TAG = "f4-agent-computer-reset"
const val AGENT_COMPUTER_RESET_CONFIRM_TAG = "f4-agent-computer-reset-confirm"
const val AGENT_COMPUTER_RESET_PROGRESS_TAG = "f4-agent-computer-reset-progress"

/**
 * The last [max] screen lines of a terminal, newest last: each command as « $ cmd », then its output lines; blank lines
 * dropped; secret-shaped tokens masked (SecretRedaction). Walks from the end, so a long history costs only its tail.
 */
fun computerPreview(lines: List<com.jarves.mh.ui.TerminalOutputLine>, max: Int = 8): List<String> {
    val out = ArrayDeque<String>()
    var inKey = false
    // Code critic B1 R5 NIT 7: a key's body is masked whole — between its PEM markers (seen from the end, the END marker
    // comes first), and any long bare base64 line — since the per-line redaction stops at « + » and « / ».
    fun add(raw: String): Boolean {
        val t = raw.trimEnd()
        if (t.isBlank() || t == "$ ") return false
        val pem = t.trimStart()
        val shown = when {
            pem.startsWith("-----END ") -> { inKey = true; t }
            pem.startsWith("-----BEGIN ") -> { inKey = false; t }
            inKey || BASE64_LINE.matches(pem) -> "••••••••"
            else -> com.jarves.mh.outlaw.context.SecretRedaction.redact(t)
        }
        out.addFirst(shown)
        return out.size == max
    }
    var i = lines.lastIndex
    while (i >= 0 && out.size < max) {
        val l = lines[i]
        // The output is walked from its end (a huge output costs only its last lines), then the command line.
        val text = l.output
        var end = text.length
        while (end > 0 && out.size < max) {
            val start = text.lastIndexOf('\n', end - 1).let { if (it < 0) 0 else it + 1 }
            if (add(text.substring(start, end))) break
            end = if (start == 0) 0 else start - 1
        }
        if (out.size < max) add("$ " + l.command.trim())
        inKey = false
        i--
    }
    return out.toList()
}

private val BASE64_LINE = Regex("[A-Za-z0-9+/=]{40,}")

/**
 * 2.2 « Ordinateur » (Guest 2026-10-26 10:00Z, Manus): the agent's computer. Today one: « Local », the Linux (PRoot) on
 * the phone — its card (framed in the agent's colour, dots) and « Ouvrir le terminal ». Design critic B1 R2 M1 (Guest
 * 10:38: no greyed « Bientôt » rows, no helper sentences): the live desktop and remote computers (SSH, batch B2) are not
 * built, so nothing about them is shown until they work — no disabled row, no button that only explains.
 */
@Composable
fun AgentComputerScreen(
    agent: PersonalAgent,
    running: Boolean,
    onBack: () -> Unit,
    onOpenTerminal: () -> Unit,
    modifier: Modifier = Modifier,
    feed: AgentComputerFeed = AgentComputerFeed(),
    /** 0.2.2 B3: the actions card — each row only when it really opens something (no dead row). */
    onOpenFiles: (() -> Unit)? = null,
    onOpenBrowser: (() -> Unit)? = null,
    onStopAll: (() -> Unit)? = null,
    /** The browser's live picture (the last frame the agent's browser drew), when it has one. */
    browserFrame: androidx.compose.ui.graphics.ImageBitmap? = null,
    browserHost: String? = null,
) {
    val c = OutlawTheme.colors
    var serverOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    feed.server?.let { server -> if (serverOpen) { ConnectServerScreen(server, onBack = { serverOpen = false }, modifier = modifier); return } }
    androidx.activity.compose.BackHandler(onBack = onBack)
    val terminalState = feed.terminal?.collectAsState()
    val preview by remember(feed.terminal, feed.preview) { derivedStateOf { terminalState?.value?.let { computerPreview(it) } ?: feed.preview } }
    val commands = terminalState?.value?.size ?: preview.count { it.startsWith("$ ") }
    val lastAction = preview.lastOrNull { it.startsWith("$ ") }?.removePrefix("$ ")
    Column(modifier.fillMaxSize().background(c.background).statusBarsPadding().navigationBarsPadding().testTag(AGENT_COMPUTER_TAG)) {
        SheetTopBar(
            // Design critic B1 R2 NIT: one title, « Ordinateur d’Astra » (it was « Ordinateur » again above the same words).
            title = stringResource(if (elidesDe(agent.name)) R.string.f22k_of_elided else R.string.f22k_of, agent.name),
            leading = { RoundGlyph(OutlawIcons.ChevronLeft, stringResource(R.string.f22c_back), onBack) },
            trailing = {},
        )
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
            // 0.2.2 B3 (Grok-06 + Hark video 2): a dot and a word, then the last action — no « Local » chip.
            ComputerStatus(running = running, updating = feed.upgrading, lastAction = lastAction)
            Spacer(Modifier.height(12.dp))
            // The live screen: always dark (a screen, not a card), no coloured frame; a tap opens it full screen.
            val openFull: () -> Unit = if (browserFrame != null && onOpenBrowser != null) onOpenBrowser else onOpenTerminal
            LiveThumbnail(preview, browserFrame, browserHost, openFull)
            Spacer(Modifier.height(10.dp))
            // Quiet stats, one grey line.
            Text(
                listOfNotNull(stringResource(R.string.b3c_stat_linux), if (commands > 0) androidx.compose.ui.res.pluralStringResource(R.plurals.b3c_commands, commands, commands) else null)
                    .joinToString(com.jarves.mh.ui.design.joinSeparator()),
                style = ObsidianType.caption, color = c.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp).testTag(AGENT_COMPUTER_STATS_TAG),
            )
            Spacer(Modifier.height(16.dp))
            // One grouped actions card (Material 3 list in a rounded surface, dividers inset).
            ActionsCard {
                ActionRow(OutlawIcons.Terminal, stringResource(R.string.f22k_terminal), Modifier.testTag(AGENT_COMPUTER_TERMINAL_TAG), onClick = onOpenTerminal)
                onOpenFiles?.let { ActionRow(OutlawIcons.Folder, stringResource(R.string.tab_files), Modifier.testTag(AGENT_COMPUTER_FILES_TAG), onClick = it) }
                ActionRow(
                    OutlawIcons.Activity, stringResource(R.string.b3c_processes), Modifier.testTag(AGENT_COMPUTER_PROCESSES_TAG),
                    trailing = if (running && onStopAll != null) ({
                        androidx.compose.material3.TextButton(onClick = onStopAll, modifier = Modifier.heightIn(min = 48.dp).testTag(AGENT_COMPUTER_STOP_ALL_TAG)) {
                            Text(stringResource(R.string.b3c_stop_all), style = ObsidianType.quietRow, color = c.danger)
                        }
                    }) else null,
                    onClick = onOpenTerminal,
                )
                if (feed.server != null) ActionRow(OutlawIcons.Server, stringResource(R.string.v020_srv_connect), Modifier.testTag(AGENT_COMPUTER_SERVER_TAG), divider = false) { serverOpen = true }
            }
            feed.onUpgrade?.let { upgrade ->
                if (!feed.upgrading) {
                    Spacer(Modifier.height(8.dp))
                    NavRow(OutlawIcons.Download, stringResource(R.string.l04_linux_upgrade_action), Modifier.testTag(AGENT_COMPUTER_UPGRADE_TAG), upgrade)
                }
            }
            feed.onReset?.let { reset -> ResetLinux(feed.reset, reset, feed.onDismissResetError, feed.upgrading || running, feed.canReset) }
        }
    }
}

/** The agent browser's last frame as a picture (decoded small, off the main thread), or null when it has drawn nothing. */
@Composable
fun rememberLiveFrame(): androidx.compose.ui.graphics.ImageBitmap? {
    val screen by com.jarves.mh.outlaw.devtools.LiveComputer.screen.collectAsState()
    val s = screen
    val frame by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, s?.frame, s?.frameAt) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            s?.frame?.takeIf { it.isFile }?.let { f ->
                runCatching {
                    val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 2 }
                    android.graphics.BitmapFactory.decodeFile(f.absolutePath, o)?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    return frame
}

const val AGENT_COMPUTER_STATS_TAG = "b3-agent-computer-stats"
const val AGENT_COMPUTER_FILES_TAG = "b3-agent-computer-files"
const val AGENT_COMPUTER_PROCESSES_TAG = "b3-agent-computer-processes"
const val AGENT_COMPUTER_STOP_ALL_TAG = "b3-agent-computer-stop-all"
const val AGENT_COMPUTER_FULL_TAG = "b3-agent-computer-full"

/** « Au repos · prêt » (grey dot) / « Au travail » (emerald dot) / « Mise à jour », and the last action in grey. */
@Composable
private fun ComputerStatus(running: Boolean, updating: Boolean, lastAction: String?) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp).testTag(AGENT_COMPUTER_STATUS_TAG)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val busy = running || updating
            Box(Modifier.size(8.dp).clip(CircleShape).background(if (busy) c.accent else c.textTertiary))
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(if (updating) R.string.b3c_updating else if (running) R.string.b3c_working else R.string.b3c_idle),
                style = ObsidianType.row, color = c.textPrimary,
            )
        }
        lastAction?.takeIf { it.isNotBlank() }?.let {
            Text(
                stringResource(R.string.b3c_last, it), style = ObsidianType.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 16.dp, top = 2.dp),
            )
        }
    }
}

/** The dark live screen: the browser's last frame, or the terminal's last lines (always LTR); a corner icon says « Plein écran ». */
@Composable
private fun LiveThumbnail(preview: List<String>, frame: androidx.compose.ui.graphics.ImageBitmap?, host: String?, onOpen: () -> Unit) {
    val screen = androidx.compose.ui.graphics.Color(0xFF111315)
    val ink = androidx.compose.ui.graphics.Color(0xFFE6E8EA)
    val dim = androidx.compose.ui.graphics.Color(0xFF9BA1A6)
    val label = stringResource(R.string.b3c_fullscreen)
    Box(
        Modifier.fillMaxWidth().aspectRatio(16f / 10f).clip(RoundedCornerShape(18.dp)).background(screen)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onOpen).testTag(AGENT_COMPUTER_PREVIEW_TAG),
    ) {
        if (frame != null) {
            androidx.compose.foundation.Image(frame, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop, alignment = Alignment.TopCenter)
            host?.let {
                Text(
                    it, style = ObsidianType.caption, color = ink, maxLines = 1,
                    modifier = Modifier.align(Alignment.BottomStart).padding(10.dp).clip(RoundedCornerShape(8.dp)).background(screen.copy(alpha = 0.72f)).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        } else if (preview.isEmpty()) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(OutlawIcons.Terminal, null, tint = dim, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(6.dp))
                Text(stringResource(R.string.f22k_linux), style = ObsidianType.quiet, color = dim)
            }
        } else {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Ltr) {
                Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.Bottom) {
                    preview.forEach { line ->
                        Text(
                            line,
                            style = ObsidianType.caption.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace),
                            color = if (line.startsWith("$ ")) ink else dim,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(8.dp).size(32.dp).clip(CircleShape).background(screen.copy(alpha = 0.6f)).testTag(AGENT_COMPUTER_FULL_TAG),
            contentAlignment = Alignment.Center,
        ) { Icon(OutlawIcons.Maximize, label, tint = ink, modifier = Modifier.size(16.dp)) }
    }
}

@Composable
private fun ActionsCard(content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill()), content = content)
}

@Composable
private fun ActionRow(
    icon: ImageVector,
    title: String,
    modifier: Modifier = Modifier,
    divider: Boolean = true,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    val c = OutlawTheme.colors
    Column {
        Row(
            modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onClick).padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
            Spacer(Modifier.width(12.dp))
            Text(title, style = ObsidianType.quietRow, color = c.textPrimary, modifier = Modifier.weight(1f))
            if (trailing != null) trailing() else Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.padding(end = 8.dp).size(14.dp))
        }
        if (divider) Box(Modifier.padding(start = 48.dp).fillMaxWidth().height(0.5.dp).background(c.textPrimary.copy(alpha = 0.08f)))
    }
}

/** F4 « Réinitialiser Linux »: the row, its confirmation, the wipe's progress, or what went wrong. */
@Composable
internal fun ResetLinux(phase: com.jarves.mh.ui.LinuxResetPhase, onReset: () -> Unit, onDismissError: () -> Unit, busy: Boolean, canReset: () -> Boolean) {
    val c = OutlawTheme.colors
    var confirm by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    Spacer(Modifier.height(8.dp))
    when (phase) {
        is com.jarves.mh.ui.LinuxResetPhase.Running -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill()).padding(16.dp).testTag(AGENT_COMPUTER_RESET_PROGRESS_TAG),
        ) {
            val pct = if (phase.total > 0) (phase.done * 100 / phase.total).coerceIn(0, 100) else 0
            Text(
                if (phase.total == 0) stringResource(R.string.f4_lx_reset_counting) else stringResource(R.string.f4_lx_reset_running, pct),
                style = ObsidianType.quietRow, color = c.textPrimary,
            )
            Spacer(Modifier.height(8.dp))
            if (phase.total == 0) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            else com.jarves.mh.ui.design.OutlawProgressBar(pct / 100f, fill = com.jarves.mh.ui.theme.OutlawTheme.colors.accent) // the app's one bar (UxAOneProgressBarTest)
        }
        is com.jarves.mh.ui.LinuxResetPhase.Failed -> Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill()).padding(16.dp),
        ) {
            Text(phase.message, style = ObsidianType.quietRow, color = c.danger)
            androidx.compose.material3.TextButton(onClick = onDismissError, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.f4_ok), color = c.textPrimary)
            }
        }
        com.jarves.mh.ui.LinuxResetPhase.Idle -> if (!busy) {
            NavRow(OutlawIcons.RefreshCw, stringResource(R.string.f4_lx_reset), Modifier.testTag(AGENT_COMPUTER_RESET_TAG)) { if (canReset()) confirm = true }
        }
    }
    if (confirm) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.f4_lx_reset_confirm_title)) },
            text = { Text(stringResource(R.string.f4_lx_reset_confirm_body)) },
            confirmButton = {
                androidx.compose.material3.TextButton(
                    onClick = { confirm = false; onReset() },
                    modifier = Modifier.heightIn(min = 48.dp).testTag(AGENT_COMPUTER_RESET_CONFIRM_TAG),
                ) { Text(stringResource(R.string.f4_lx_reset_confirm_action), color = c.danger) }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirm = false }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.f4_lx_reset_cancel), color = c.textPrimary)
                }
            },
        )
    }
}

@Composable
private fun NavRow(icon: ImageVector, title: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(ObsidianFinesse.tonalFill()).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        Icon(icon, null, tint = c.textSecondary, modifier = Modifier.size(ObsidianFinesse.iconSmall))
        Spacer(Modifier.width(12.dp))
        Text(title, style = ObsidianType.quietRow, color = c.textPrimary, modifier = Modifier.weight(1f))
        Icon(OutlawIcons.ChevronRight, null, tint = c.textTertiary, modifier = Modifier.size(14.dp))
    }
}
