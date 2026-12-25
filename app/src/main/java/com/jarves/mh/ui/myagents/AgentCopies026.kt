package com.jarves.mh.ui.myagents

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentCopies
import com.jarves.mh.outlaw.agents.AgentCopyStore
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import com.jarves.mh.ui.AppStrings
import com.jarves.mh.ui.design.bidiIsolate
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val AGENT_COPY_TAG = "v026-agent-copy"
const val AGENT_COPY_MERGE_TAG = "v026-agent-copy-merge"
const val AGENT_COPY_COMPARE_TAG = "v026-agent-copy-compare"
const val AGENT_COPY_CONFIRM_TAG = "v026-agent-copy-confirm"
const val AGENT_COPY_DELETE_TAG = "v026-agent-copy-delete"

/**
 * 0.2.6 item 1 (Guest « 1 » : une copie du projet par agent): the app side of [AgentCopies] — where copies are kept, git
 * in the project's Linux space, the brief line that puts an agent's runs in its copy. Set once by the app
 * ([rememberAgentCardHandler]); null in previews and tests, where the agent page shows no copy.
 */
object AgentCopyHub {
    @Volatile var store: AgentCopyStore? = null
    @Volatile var exec: LinuxExec? = null
    @Volatile var dirOf: (projectId: String) -> ExecDir? = { null }
    private val making = java.util.Collections.synchronizedSet(HashSet<String>())
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    fun init(filesDir: File, exec: LinuxExec, dirOf: (String) -> ExecDir?) {
        if (store == null) store = AgentCopyStore(File(filesDir, "outlaw-agents/copies.json"))
        this.exec = exec
        this.dirOf = dirOf
    }

    /** The copy of [agent] in [projectId], when its folder is still there. */
    fun copyOf(agentId: String, projectId: String?): AgentCopies.Copy? {
        val c = projectId?.let { store?.of(agentId, it) } ?: return null
        val dir = dirOf(c.projectId) ?: return c
        return c.takeIf { File(dir.host, "${it.rel}/.git").exists() }
    }

    /**
     * The engine lines for [agent]'s task in [projectId]: where its copy is (the marker narrows the run's scope to it), or
     * nothing — then the copy is made in the background and its next task works there.
     */
    fun briefFor(context: Context, agent: PersonalAgent, projectId: String?): String {
        val c = copyOf(agent.id, projectId)
        if (c == null) { ensure(agent, projectId); return "" }
        return AppStrings.get(context, R.string.v026_copy_brief, c.rel, c.branch) + "\n" + AgentCopies.marker(c) + "\n\n"
    }

    /** Makes [agent]'s copy of [projectId] (once at a time; quietly nothing outside git or without Linux). */
    fun ensure(agent: PersonalAgent, projectId: String?, done: (AgentCopies.Outcome) -> Unit = {}) {
        val pid = projectId ?: return
        val st = store ?: return
        val ex = exec ?: return
        if (copyOf(agent.id, pid) != null || !making.add(agent.id + "|" + pid)) return
        scope.launch {
            try {
                val dir = dirOf(pid) ?: return@launch
                val o = AgentCopies.create(ex, dir, agent.id, pid, agent.name)
                if (o is AgentCopies.Outcome.Done) st.put(o.copy)
                withContext(Dispatchers.Main) { done(o) }
            } finally { making.remove(agent.id + "|" + pid) }
        }
    }

    suspend fun compare(c: AgentCopies.Copy): AgentCopies.Summary? = withContext(Dispatchers.IO) {
        val ex = exec ?: return@withContext null
        dirOf(c.projectId)?.let { AgentCopies.compare(ex, it, c) }
    }

    suspend fun merge(c: AgentCopies.Copy, agentName: String, message: String): AgentCopies.Outcome = withContext(Dispatchers.IO) {
        val ex = exec ?: return@withContext AgentCopies.Outcome.Failed(AgentCopies.Reason.NO_LINUX)
        val dir = dirOf(c.projectId) ?: return@withContext AgentCopies.Outcome.Failed(AgentCopies.Reason.NOT_A_REPO)
        AgentCopies.merge(ex, dir, c, agentName, message)
    }

    /** The agent is deleted and the person said to remove its copies too. */
    fun removeAll(agentId: String) {
        val st = store ?: return
        val ex = exec ?: return
        scope.launch {
            st.of(agentId).forEach { c ->
                val dir = dirOf(c.projectId) ?: return@forEach
                if (AgentCopies.remove(ex, dir, c) is AgentCopies.Outcome.Removed) st.drop(c)
            }
        }
    }
}

/** What the agent page's « Copie du projet » shows. */
data class AgentCopyUi(
    val agentName: String,
    val current: AgentCopies.Copy?,
    val summary: AgentCopies.Summary? = null,
    /** A short line after an action (merged, conflict, why it could not be made); null = none. */
    val note: String? = null,
    val busy: Boolean = false,
    val canCreate: Boolean = true,
)

fun copyNote(context: Context, o: AgentCopies.Outcome, agentName: String): String? = when (o) {
    is AgentCopies.Outcome.Merged -> AppStrings.get(context, R.string.v026_copy_merged, o.files)
    is AgentCopies.Outcome.Conflict -> AppStrings.get(context, R.string.v026_copy_conflict, o.files.joinToString(", "), agentName)
    is AgentCopies.Outcome.Failed -> AppStrings.get(context, when (o.reason) {
        AgentCopies.Reason.NOT_A_REPO -> R.string.v026_copy_no_git
        AgentCopies.Reason.NO_COMMIT -> R.string.v026_copy_no_commit
        AgentCopies.Reason.NO_LINUX -> R.string.v026_copy_no_linux
        AgentCopies.Reason.GIT -> R.string.v026_copy_git_failed
    })
    else -> null
}

/** The agent page (Ordinateur tab): its copy of the project — compare, merge on an explicit yes, or make it. */
@Composable
fun AgentCopySection(agent: PersonalAgent, projectId: String?) {
    if (projectId == null || AgentCopyHub.store == null) return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var ui by remember(agent.id, projectId) { mutableStateOf(AgentCopyUi(agent.name, AgentCopyHub.copyOf(agent.id, projectId))) }
    LaunchedEffect(agent.id, projectId, reload) {
        val c = AgentCopyHub.copyOf(agent.id, projectId)
        ui = ui.copy(current = c, summary = c?.let { AgentCopyHub.compare(it) })
    }
    AgentCopyContent(
        ui,
        onCreate = {
            ui = ui.copy(busy = true, note = null)
            AgentCopyHub.ensure(agent, projectId) { o -> ui = ui.copy(busy = false, note = copyNote(context, o, agent.name)); reload++ }
        },
        onMerge = {
            val c = ui.current ?: return@AgentCopyContent
            ui = ui.copy(busy = true, note = null)
            scope.launch {
                val o = AgentCopyHub.merge(c, agent.name, AppStrings.get(context, R.string.v026_copy_commit, agent.name))
                ui = ui.copy(busy = false, note = copyNote(context, o, agent.name)); reload++
            }
        },
    )
}

@Composable
fun AgentCopyContent(ui: AgentCopyUi, onCreate: () -> Unit = {}, onMerge: () -> Unit = {}, startCompared: Boolean = false, startConfirm: Boolean = false) {
    val c = OutlawTheme.colors
    val accent = com.jarves.mh.ui.theme.Spatial.accent(c.isDark)
    var compared by remember { mutableStateOf(startCompared) }
    var confirm by remember { mutableStateOf(startConfirm) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).background(c.surfaceRaised, RoundedCornerShape(16.dp)).padding(16.dp).testTag(AGENT_COPY_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.v026_copy_title), style = IosType.headline, color = c.textPrimary)
        val copy = ui.current
        if (copy == null) {
            Text(stringResource(R.string.v026_copy_none, ui.agentName), style = IosType.footnote, color = c.textSecondary)
            if (ui.canCreate) ActionText(stringResource(R.string.v026_copy_create), enabled = !ui.busy, color = accent, onClick = onCreate)
        } else {
            Text(stringResource(R.string.v026_copy_where, bidiIsolate(copy.branch), bidiIsolate(copy.rel)), style = IosType.callout, color = c.textPrimary)
            val s = ui.summary
            if (s != null && s.empty) Text(stringResource(R.string.v026_copy_up_to_date), style = IosType.footnote, color = c.textSecondary)
            if (s != null && !s.empty) {
                if (s.changes.isNotEmpty()) Text(stringResource(R.string.v026_copy_changes, s.changes.size, s.added, s.removed), style = IosType.callout, color = c.textPrimary)
                if (s.uncommitted > 0) Text(stringResource(R.string.v026_copy_dirty, s.uncommitted), style = IosType.callout, color = c.textSecondary)
                // File paths and +/− counts are code: listed left to right in every language (as a diff is).
                if (compared) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        s.changes.take(12).forEach { ch ->
                            Row(Modifier.fillMaxWidth()) {
                                Text(ch.path, style = IosType.footnote.copy(textDirection = TextDirection.Ltr), color = c.textPrimary, modifier = Modifier.weight(1f))
                                Text("+${ch.added} −${ch.removed}", style = IosType.footnote.copy(textDirection = TextDirection.Ltr), color = c.textSecondary, modifier = Modifier.padding(start = 12.dp))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.changes.isNotEmpty()) ActionText(stringResource(R.string.v026_copy_compare), enabled = !ui.busy, color = c.textPrimary, tag = AGENT_COPY_COMPARE_TAG) { compared = !compared }
                    ActionText(stringResource(R.string.v026_copy_merge), enabled = !ui.busy, color = accent, tag = AGENT_COPY_MERGE_TAG) { confirm = true }
                }
            }
        }
        ui.note?.let { Text(it, style = IosType.footnote, color = c.textSecondary) }
    }
    if (confirm && ui.current != null) {
        // Merging changes the person's project: always asked, never « Toujours ».
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.v026_copy_merge_title, ui.agentName), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.textPrimary) },
            text = { Text(stringResource(R.string.v026_copy_merge_body), style = IosType.callout, color = c.textSecondary) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { confirm = false; onMerge() }, modifier = Modifier.testTag(AGENT_COPY_CONFIRM_TAG)) {
                    Text(stringResource(R.string.v026_copy_merge), color = accent)
                }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.v026_copy_later), color = c.textPrimary) } },
            containerColor = c.surface,
        )
    }
}


@Composable
private fun ActionText(label: String, enabled: Boolean, color: androidx.compose.ui.graphics.Color, tag: String? = null, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Text(
        label, style = IosType.callout.copy(fontWeight = FontWeight.W600), color = if (enabled) color else c.textTertiary,
        modifier = Modifier.heightIn(min = 48.dp).let { m -> if (tag != null) m.testTag(tag) else m }
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 8.dp, vertical = 14.dp),
    )
}
