package com.jarves.mh.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 0.2.0 AB4: the phone is almost full — once per episode, the 5 biggest files of the project, deleted only after « Oui ». */
object DiskWatch {
    data class BigFile(val path: String, val name: String, val bytes: Long)

    const val LOW_BYTES = 1L shl 30 // 1 Go
    const val LOW_PERCENT = 5

    fun low(free: Long, total: Long): Boolean = free in 0 until LOW_BYTES || (total > 0 && free * 100 / total < LOW_PERCENT)

    /** The [n] biggest files under [root] (at most [maxVisit] files looked at; links not followed). */
    fun biggest(root: File, n: Int = 5, maxVisit: Int = 20_000): List<BigFile> {
        if (!root.isDirectory) return emptyList()
        val top = java.util.PriorityQueue<BigFile>(compareBy { it.bytes })
        var seen = 0
        root.walkTopDown().onEnter { d -> !java.nio.file.Files.isSymbolicLink(d.toPath()) }.forEach { f ->
            if (seen >= maxVisit) return@forEach
            if (f.isFile && !java.nio.file.Files.isSymbolicLink(f.toPath())) {
                seen++
                top.add(BigFile(f.absolutePath, f.name, f.length()))
                if (top.size > n) top.poll()
            }
        }
        return top.toList().sortedByDescending { it.bytes }
    }

    /** Deletes only files that are inside [root] (canonical paths); returns how many were removed. */
    fun delete(root: File, files: List<BigFile>): Int {
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return 0
        return files.count { b ->
            val f = File(b.path)
            val c = runCatching { f.canonicalFile }.getOrNull()
            c != null && c.toPath().startsWith(base.toPath()) && c != base && c.isFile && c.delete()
        }
    }

    /** « once »: the episode is remembered until there is room again. */
    fun warned(context: android.content.Context): Boolean = context.getSharedPreferences(PREFS, 0).getBoolean("warned", false)
    fun setWarned(context: android.content.Context, on: Boolean) { context.getSharedPreferences(PREFS, 0).edit().putBoolean("warned", on).apply() }
    private const val PREFS = "outlaw_disk_watch"
}

const val DISK_CARD_TAG = "v020-disk-card"
const val DISK_DELETE_TAG = "v020-disk-delete"
const val COMPUTER_ACTIONS_TAG = "v020-computer-actions"
const val COMPUTER_UNREACHABLE_TAG = "v020-computer-unreachable"
const val COMPUTER_RETRY_TAG = "v020-computer-retry"

@Composable
private fun sizeLabel(bytes: Long): String {
    val ctx = LocalContext.current
    return android.text.format.Formatter.formatShortFileSize(ctx, bytes)
}

/** AB4: « Il reste peu de place » with the 5 biggest files; « Supprimer » asks « Oui » first. */
@Composable
fun DiskFullCard(free: Long, files: List<DiskWatch.BigFile>, onDelete: () -> Unit, onLater: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    var confirm by rememberSaveable { mutableStateOf(false) }
    if (confirm) {
        SettingsGlassDialog(
            title = stringResource(R.string.v020_disk_confirm, files.size),
            confirm = stringResource(R.string.v020_disk_yes),
            destructive = true,
            onConfirm = { confirm = false; onDelete() },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { confirm = false },
        )
    }
    Column(
        modifier.fillMaxWidth().clip(ContinuousCornerShape(16.dp)).background(c.surface).padding(14.dp).testTag(DISK_CARD_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.AlertTriangle, null, tint = IosTileColors.orange(c.isDark), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.v020_disk_title, sizeLabel(free)), style = IosType.headline, color = c.textPrimary)
        }
        Text(stringResource(R.string.v020_disk_body), style = IosType.footnote, color = c.textSecondary)
        files.forEach { f ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("\u2066${f.name}\u2069", style = IosType.callout, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(sizeLabel(f.bytes), style = IosType.footnote, color = c.textSecondary)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            com.jarves.mh.ui.myagents.CardCapsule(stringResource(R.string.v020_disk_later), filled = false, modifier = Modifier.weight(1f), onClick = onLater)
            com.jarves.mh.ui.myagents.CardCapsule(stringResource(R.string.v020_disk_delete), filled = true, modifier = Modifier.weight(1f).testTag(DISK_DELETE_TAG)) { confirm = true }
        }
    }
}

/** AB4 in an agent's chat: checks the room once when the chat opens; the card shows once per « almost full » episode. */
@Composable
fun DiskWatchHost(root: String?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var files by remember { mutableStateOf<List<DiskWatch.BigFile>?>(null) }
    var free by remember { mutableStateOf(0L) }
    LaunchedEffect(root) {
        val dir = root?.let(::File) ?: return@LaunchedEffect
        val (f, t) = withContext(Dispatchers.IO) {
            runCatching { android.os.StatFs(context.filesDir.absolutePath).let { it.availableBytes to it.totalBytes } }.getOrDefault(Long.MAX_VALUE to Long.MAX_VALUE)
        }
        if (!DiskWatch.low(f, t)) { DiskWatch.setWarned(context, false); return@LaunchedEffect }
        if (DiskWatch.warned(context)) return@LaunchedEffect
        free = f
        files = withContext(Dispatchers.IO) { runCatching { DiskWatch.biggest(dir) }.getOrDefault(emptyList()) }.takeIf { it.isNotEmpty() }
    }
    val list = files ?: return
    DiskFullCard(
        free, list,
        onDelete = {
            val dir = root?.let(::File)
            scope.launch { withContext(Dispatchers.IO) { if (dir != null) DiskWatch.delete(dir, list) }; DiskWatch.setWarned(context, true); files = null }
        },
        onLater = { DiskWatch.setWarned(context, true); files = null },
        modifier = modifier,
    )
}

/** AB5/AB6: what the Linux page can do with this computer. [agentsThatStop] names the agents working now. */
class ComputerActions(
    val agentsThatStop: () -> List<String>,
    val onRepair: suspend () -> Boolean,
    val onReset: () -> Unit,
    val reachable: suspend () -> Boolean,
)

/** AB5: « Mettre à jour » · « Réparer » · « Réinitialiser », each confirming with the agents that will stop. */
@Composable
fun ComputerActionsSection(actions: ComputerActions, canUpdate: Boolean, onUpdate: () -> Unit) {
    var ask by rememberSaveable { mutableStateOf<String?>(null) }
    var repairing by remember { mutableStateOf(false) }
    var repaired by remember { mutableStateOf<Boolean?>(null) }
    val scope = rememberCoroutineScope()
    val agents = remember(ask) { runCatching { actions.agentsThatStop() }.getOrDefault(emptyList()) }
    ask?.let { what ->
        val stops = if (agents.isEmpty()) stringResource(R.string.v020_pc_nobody_stops) else stringResource(R.string.v020_pc_agents_stop, agents.joinToString(", "))
        SettingsGlassDialog(
            title = stringResource(when (what) { "update" -> R.string.v020_pc_update_q; "repair" -> R.string.v020_pc_repair_q; else -> R.string.v020_pc_reset_q }),
            body = stops,
            confirm = stringResource(when (what) { "update" -> R.string.v020_pc_update; "repair" -> R.string.v020_pc_repair; else -> R.string.v020_pc_reset }),
            destructive = what == "reset",
            onConfirm = {
                ask = null
                when (what) {
                    "update" -> onUpdate()
                    "repair" -> scope.launch { repairing = true; repaired = runCatching { actions.onRepair() }.getOrDefault(false); repairing = false }
                    else -> actions.onReset()
                }
            },
            dismissLabel = stringResource(R.string.action_cancel),
            onDismiss = { ask = null },
        )
    }
    InsetGroupedSection(header = stringResource(R.string.v020_pc_section), modifier = Modifier.testTag(COMPUTER_ACTIONS_TAG)) {
        if (canUpdate) InsetGroupedRow(title = stringResource(R.string.v020_pc_update), onClick = { ask = "update" })
        InsetGroupedRow(
            title = stringResource(R.string.v020_pc_repair),
            value = when { repairing -> stringResource(R.string.v020_pc_repairing); repaired == true -> stringResource(R.string.v020_pc_repaired); repaired == false -> stringResource(R.string.v020_pc_nothing); else -> null },
            onClick = if (repairing) null else ({ ask = "repair" }),
        )
        InsetGroupedRow(title = stringResource(R.string.v020_pc_reset), destructive = true, divider = false, onClick = { ask = "reset" })
    }
}

/** AB6: the computer does not answer — said plainly, with « Réessayer » (nothing is lost). */
@Composable
fun ComputerUnreachableCard(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    Column(
        modifier.fillMaxWidth().clip(ContinuousCornerShape(16.dp)).background(c.surface).padding(14.dp).testTag(COMPUTER_UNREACHABLE_TAG),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.AlertTriangle, null, tint = IosTileColors.orange(c.isDark), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.v020_pc_unreachable), style = IosType.headline, color = c.textPrimary)
        }
        Text(stringResource(R.string.v020_pc_unreachable_body), style = IosType.footnote, color = c.textSecondary)
        com.jarves.mh.ui.myagents.CardCapsule(stringResource(R.string.v020_pc_retry), filled = true, modifier = Modifier.fillMaxWidth().testTag(COMPUTER_RETRY_TAG), onClick = onRetry)
    }
}

/** AB5 « Réparer »: the doctor's lines that fail, each repaired once; true when at least one was. */
suspend fun repairComputer(doctor: com.jarves.mh.outlaw.devtools.Doctor): Boolean {
    val bad = doctor.runAll(network = true).filter { it.repairLabel != null }
    return bad.map { doctor.repair(it.id).first.ok }.any { it }
}
