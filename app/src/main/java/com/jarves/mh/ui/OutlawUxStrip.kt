package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import com.jarves.mh.R
import com.jarves.mh.outlaw.ux.BudgetGuard
import com.jarves.mh.outlaw.ux.BudgetMeter
import com.jarves.mh.outlaw.ux.Commands
import com.jarves.mh.outlaw.ux.Mentions
import com.jarves.mh.outlaw.ux.TodoItem
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.theme.OutlawSizes
import com.jarves.mh.ui.theme.OutlawSpacing
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import androidx.compose.runtime.setValue

/** H8: the process's live native-harness budget guard (set once by OutlawEngineWiring), read by the chat's meter. */
internal object UxLive {
    val budget = MutableStateFlow<BudgetGuard?>(null)

    /** RV-H8 MUST 1: the person's per-project caps (set by OutlawEngineWiring); null = no cap setting on this screen. */
    val caps = MutableStateFlow<com.jarves.mh.outlaw.ux.BudgetCapStore?>(null)

    /** 0.2.5 ROOT STEER 1: each agent's daily budget (set by OutlawEngineWiring); null = not on this screen. */
    val agentBudget = MutableStateFlow<com.jarves.mh.outlaw.ux.AgentDailyBudget?>(null)

    /** The project's workspace root on the phone (for @mentions and project commands); set by OutlawEngineWiring. */
    @Volatile var projectRoot: (String) -> java.io.File? = { null }

    /** The engine's own OutlawUx (its RepoExtensions holds the plugin approvals) and the RunHost journal. */
    @Volatile var ux: com.jarves.mh.outlaw.ux.OutlawUx? = null
    @Volatile var journal: com.jarves.mh.outlaw.run.FileRunJournal? = null
}

/**
 * H8 « Fil » hooks above the composer for the « Outlaw » engine: the live todo checklist (« outlaw.todo »), the
 * end-of-run recap (« outlaw.recap »), suggested replies (« outlaw.suggestions », a tap sends it like a typed message)
 * and the per-project budget meter, whose « Continuer » is the only way a parked run goes past its cap.
 */
@Composable
internal fun OutlawUxSection(
    projectId: String?,
    todo: List<TodoItem>,
    suggestions: List<String>,
    recap: String?,
    isRunning: Boolean,
    onSuggestion: (String) -> Unit,
) {
    val guard by UxLive.budget.collectAsState()
    val meter = guard?.let { g -> g.meters.collectAsState().value[projectId ?: ""] }
    val store by UxLive.caps.collectAsState()
    val caps = store?.let { st -> st.caps.collectAsState().value[projectId ?: ""] }
    var editCaps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val resume = stringResource(R.string.uxh_budget_resume)
    OutlawUxStrip(
        todo, suggestions, recap, meter, isRunning, onSuggestion,
        // RV-H8 MUST 1: « Continuer » = one more cap's worth AND the parked run goes on (its history is the chat's).
        onContinue = { if (projectId != null) { guard?.continueOnce(projectId); onSuggestion(resume) } },
        caps = caps,
        onEditCaps = if (projectId != null && store != null) ({ editCaps = true }) else null,
    )
    val st = store
    if (editCaps && projectId != null && st != null) {
        OutlawBudgetCapEditor(st.get(projectId), onSave = { st.set(projectId, it) }, onClose = { editCaps = false })
    }
}

/**
 * RV-H8 MUST 1 — the per-project cap (thousands of tokens, dollars, megabytes); blank = no cap on that axis. Inline in
 * the Fil (above the composer) and in « Outils du projet », so the keyboard opens over the chat as for the composer.
 */
@Composable
internal fun OutlawBudgetCapEditor(current: com.jarves.mh.outlaw.ux.BudgetCaps, onSave: (com.jarves.mh.outlaw.ux.BudgetCaps) -> Unit, onClose: () -> Unit) {
    fun plain(d: Double) = if (d == kotlin.math.floor(d)) d.toLong().toString() else d.toString()
    var tokens by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(current.maxTokens?.let { plain(it / 1000.0) }.orEmpty()) }
    var cost by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(current.maxCostMicros?.let { plain(it / 1_000_000.0) }.orEmpty()) }
    var mb by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(current.maxMegabytes?.let { plain(it) }.orEmpty()) }
    val decimal = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Decimal)
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(bottom = OutlawSpacing.x2).testTag("outlaw_ux_cap_editor"),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
    ) {
        Text(stringResource(R.string.uxh_budget_cap_title), style = OutlawType.labelLarge, color = c.textPrimary)
        com.jarves.mh.ui.design.OutlawTextField(tokens, { tokens = it }, Modifier.fillMaxWidth().testTag("outlaw_ux_cap_tokens"),
            label = stringResource(R.string.uxh_budget_cap_tokens), keyboardOptions = decimal)
        com.jarves.mh.ui.design.OutlawTextField(cost, { cost = it }, Modifier.fillMaxWidth().testTag("outlaw_ux_cap_cost"),
            label = stringResource(R.string.uxh_budget_cap_cost), keyboardOptions = decimal)
        com.jarves.mh.ui.design.OutlawTextField(mb, { mb = it }, Modifier.fillMaxWidth().testTag("outlaw_ux_cap_mb"),
            label = stringResource(R.string.uxh_budget_cap_mb), keyboardOptions = decimal)
        Row(horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2), modifier = Modifier.fillMaxWidth()) {
            OutlawButton(stringResource(R.string.l03_cancel), onClose, Modifier.weight(1f), kind = com.jarves.mh.ui.design.ButtonKind.Secondary)
            OutlawButton(stringResource(R.string.uxh_budget_cap_save), {
                onSave(com.jarves.mh.outlaw.ux.BudgetCaps.parse(tokens, cost, mb))
                onClose()
            }, Modifier.weight(1f).testTag("outlaw_ux_cap_save"))
        }
    }
}

/**
 * RV-H8 MUST 2 — the built-ins the chat performs itself for the « Outlaw » engine, whether picked in the palette or
 * typed and sent: /compact, /undo, /model. /cost (and anything else) still goes to the engine, which answers it.
 */
internal object OutlawComposerActions {
    fun actionOf(text: String): Commands.Action? =
        (Commands.resolve(text, Commands.BUILTINS) as? Commands.Resolved.Act)?.action?.takeIf { it != Commands.Action.COST }

    /** The newest user message whose restore point still exists (what « Annuler » on that message restores). */
    fun latestCheckpoint(messages: List<com.jarves.mh.model.ChatMessage>): String? =
        messages.lastOrNull { it.fromUser && it.checkpointId != null && !it.checkpointExpired }?.id
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OutlawUxStrip(
    todo: List<TodoItem>,
    suggestions: List<String>,
    recap: String?,
    meter: BudgetMeter?,
    isRunning: Boolean,
    onSuggestion: (String) -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier,
    caps: com.jarves.mh.outlaw.ux.BudgetCaps? = null,
    onEditCaps: (() -> Unit)? = null,
) {
    val capped = caps != null && !caps.none
    val showMeter = (meter != null && (meter.parked || meter.tokens > 0)) || capped
    val showRecap = !isRunning && !recap.isNullOrBlank()
    val showChips = !isRunning && suggestions.isNotEmpty()
    if (todo.isEmpty() && !showMeter && !showRecap && !showChips) return
    val c = OutlawTheme.colors
    Column(
        modifier.fillMaxWidth().padding(bottom = OutlawSpacing.x2).testTag("outlaw_ux_strip"),
        verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1),
    ) {
        if (todo.isNotEmpty()) {
            Text(
                stringResource(R.string.uxh_todo_title, todo.count { !it.open }, todo.size),
                style = OutlawType.labelLarge,
                color = c.textSecondary,
                modifier = Modifier.testTag("outlaw_ux_todo"),
            )
            todo.take(8).forEach { item ->
                val mark = when (item.state) {
                    TodoItem.State.DONE -> "✓"
                    TodoItem.State.IN_PROGRESS -> "▸"
                    TodoItem.State.PENDING -> "○"
                }
                Text(
                    "$mark ${item.text}",
                    style = OutlawType.bodySmall,
                    color = if (item.open) c.textPrimary else c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (showRecap) {
            Text(
                stringResource(R.string.uxh_recap_title) + com.jarves.mh.ui.design.joinSeparator() + recap.orEmpty(),
                style = OutlawType.bodySmall,
                color = c.textSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("outlaw_ux_recap"),
            )
        }
        if (showMeter) (meter ?: BudgetMeter()).let { m ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.testTag("outlaw_ux_meter")) {
                Text(
                    if (m.parked) stringResource(R.string.uxh_budget_reached) else m.line(),
                    style = OutlawType.bodySmall,
                    color = if (m.parked) c.textPrimary else c.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                if (onEditCaps != null) {
                    androidx.compose.material3.TextButton(onClick = onEditCaps, modifier = Modifier.testTag("outlaw_ux_cap")) {
                        Text(stringResource(if (capped) R.string.uxh_budget_cap_set else R.string.uxh_budget_cap), style = OutlawType.bodySmall)
                    }
                }
                if (m.parked) {
                    OutlawButton(stringResource(R.string.uxh_budget_continue), onContinue, Modifier.testTag("outlaw_ux_continue"))
                }
            }
        }
        if (showChips) {
            val label = stringResource(R.string.uxh_suggestions_label)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
                verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x1),
                modifier = Modifier.testTag("outlaw_ux_suggestions"),
            ) {
                suggestions.take(4).forEach { s ->
                    androidx.compose.foundation.layout.Box(
                        Modifier
                            .heightIn(min = OutlawSizes.touchMin)
                            .clickable(role = Role.Button, onClickLabel = label) { onSuggestion(s) }
                            .testTag("outlaw_ux_chip"),
                        contentAlignment = Alignment.Center,
                    ) { OutlawChip(s, selected = false, enabled = true) }
                }
            }
        }
    }
}

/**
 * H8: the composer's « / » and « @ » palettes for the « Outlaw » engine — built-in, project (`.outlaw/commands`,
 * `.claude/commands`), saved-prompt and recipe commands from Commands.list, files and folders of the project from
 * Mentions.complete (read on the phone, off the main thread). A pick only edits the draft; nothing is sent by it.
 */
@Composable
internal fun OutlawComposerPalette(
    prompt: String,
    projectId: String?,
    onPick: (String) -> Unit,
    onModel: () -> Unit,
    onTools: () -> Unit = {},
    /** RV-H8 MUST 2: /compact and /undo run at once (true = done; false = insert the text as before). */
    onAction: (Commands.Action) -> Boolean = { false },
) {
    val token = prompt.substringAfterLast(' ').substringAfterLast('\n')
    val slash = prompt.startsWith("/") && !prompt.contains(' ')
    val mention = !slash && token.startsWith("@")
    val items by androidx.compose.runtime.produceState<Pair<List<Commands.SlashCommand>, List<String>>>(
        emptyList<Commands.SlashCommand>() to emptyList(),
        prompt,
        projectId,
    ) {
        value = if (!slash && !mention) {
            emptyList<Commands.SlashCommand>() to emptyList()
        } else {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val root = projectId?.let { runCatching { UxLive.projectRoot(it) }.getOrNull() }
                if (slash) {
                    Commands.complete(Commands.list(root), prompt).take(8) to emptyList()
                } else {
                    emptyList<Commands.SlashCommand>() to (root?.let { Mentions.complete(it, token, 8) }.orEmpty())
                }
            }
        }
    }
    val (commands, paths) = items
    val typed = prompt.removePrefix("/").lowercase()
    val showTools = slash && projectId != null && ("outils".startsWith(typed) || "tools".startsWith(typed))
    if (commands.isEmpty() && paths.isEmpty() && !showTools) return
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(bottom = OutlawSpacing.x2).testTag(if (slash) "outlaw_palette_commands" else "outlaw_palette_mentions")) {
        if (showTools) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = OutlawSizes.touchMin).clickable(role = Role.Button) { onTools() }.testTag("outlaw_palette_tools"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("/outils", style = OutlawType.bodySmall, color = c.textPrimary)
                Text("  " + stringResource(R.string.uxh_tools_cmd), style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        commands.forEach { cmd ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = OutlawSizes.touchMin)
                    .clickable(role = Role.Button) {
                        val act = cmd.action
                        when {
                            act == Commands.Action.MODEL -> onModel()
                            act != null && act != Commands.Action.COST && onAction(act) -> onPick("")
                            else -> onPick("/" + cmd.name + " ")
                        }
                    }
                    .testTag("outlaw_palette_cmd_" + cmd.name),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("/" + cmd.name, style = OutlawType.bodySmall, color = c.textPrimary)
                Text(
                    "  " + cmd.description,
                    style = OutlawType.bodySmall,
                    color = c.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        paths.forEach { p ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = OutlawSizes.touchMin)
                    .clickable(role = Role.Button) { onPick(prompt.dropLast(token.length) + "@" + p.removePrefix("@") + " ") }
                    .testTag("outlaw_palette_path"),
                verticalAlignment = Alignment.CenterVertically,
            ) { Text("@" + p.removePrefix("@"), style = OutlawType.bodySmall, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** H8: what the project's tools dialog loads off the main thread. */
internal data class UxToolsData(
    val root: java.io.File? = null,
    val plugins: List<com.jarves.mh.outlaw.ux.RepoExtensions.Plugin> = emptyList(),
    val imports: List<com.jarves.mh.outlaw.ux.AgentImport.Candidate> = emptyList(),
    val latestRunId: String? = null,
    val latestEngine: String = "",
    val latestTitle: String = "",
)

/**
 * H8 « Outils du projet » (palette « /outils »): « Faire une skill de ça » (Skillify, from the last request, its work
 * rows and answer), repository plugins approved per exact manifest (RepoExtensions.approve / revoke — the engine's own
 * instance), rules left by other agents copied in (AgentImport, never overwriting), and the session export / import
 * (SessionExport on the RunHost journal; an imported session is read-only and shown here).
 */
@Composable
internal fun OutlawProjectToolsDialog(
    projectId: String,
    messages: List<com.jarves.mh.model.ChatMessage>,
    onClose: () -> Unit,
    /** RV-H8 MUST 4: a Cahier's ready task is sent like a typed message. */
    onSend: (String) -> Unit = {},
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var status by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var refresh by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(0) }
    var imported by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<com.jarves.mh.outlaw.ux.SessionExport.Imported?>(null) }
    val data by androidx.compose.runtime.produceState(UxToolsData(), projectId, refresh) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { loadUxTools(projectId) }
    }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri ->
        val runId = data.latestRunId
        if (uri != null && runId != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching {
                val journal = UxLive.journal ?: error("no journal")
                val tmp = java.io.File(context.cacheDir, "outlaw-export" + com.jarves.mh.outlaw.ux.SessionExport.EXTENSION)
                val f = com.jarves.mh.outlaw.ux.SessionExport.export(journal, runId, tmp, data.latestEngine, data.latestTitle)
                context.contentResolver.openOutputStream(uri)?.use { out -> f.inputStream().use { it.copyTo(out) } } ?: error("no stream")
                f.delete()
            }.isSuccess
            status = context.getString(if (ok) R.string.uxh_export_done else R.string.uxh_export_none)
        }
    }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val got = runCatching {
                val journal = UxLive.journal ?: error("no journal")
                val tmp = java.io.File(context.cacheDir, "outlaw-import" + com.jarves.mh.outlaw.ux.SessionExport.EXTENSION)
                context.contentResolver.openInputStream(uri)?.use { input -> tmp.outputStream().use { input.copyTo(it) } } ?: error("no stream")
                com.jarves.mh.outlaw.ux.SessionExport.import(tmp, journal, "import-" + java.util.UUID.randomUUID()).also { tmp.delete() }
            }.getOrNull()
            imported = got
            if (got == null) status = context.getString(R.string.uxh_import_failed)
        }
    }
    val c = OutlawTheme.colors
    androidx.compose.ui.window.Dialog(onDismissRequest = onClose) {
        Column(
            Modifier
                .fillMaxWidth()
                .background(c.surfaceRaised, androidx.compose.foundation.shape.RoundedCornerShape(OutlawTheme.radius.lg))
                .padding(OutlawSpacing.x3)
                .verticalScroll(androidx.compose.foundation.rememberScrollState())
                .testTag("outlaw_ux_tools"),
            verticalArrangement = Arrangement.spacedBy(OutlawSpacing.x2),
        ) {
            Text(stringResource(R.string.uxh_tools_title), style = OutlawType.titleMedium, color = c.textPrimary)
            val root = data.root
            val lastUser = messages.lastOrNull { it.fromUser && it.text.isNotBlank() }
            val lastAgent = messages.lastOrNull { !it.fromUser && !it.welcome }
            if (root != null && lastUser != null) {
                OutlawButton(stringResource(R.string.uxh_skillify), {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val name = lastUser.text.lineSequence().first().take(40)
                        val steps = lastAgent?.workItems.orEmpty().map { (it.title + " " + it.detail).trim() }
                        val text = com.jarves.mh.outlaw.ux.Skillify.draft(name, lastUser.text, steps, lastAgent?.text.orEmpty())
                        val path = runCatching { com.jarves.mh.outlaw.ux.Skillify.write(root, name, text) }.getOrNull()
                        status = path?.let { context.getString(R.string.uxh_skill_done, it) } ?: context.getString(R.string.uxh_import_failed)
                    }
                }, Modifier.fillMaxWidth().testTag("outlaw_ux_skillify"))
            }
            // RV-H8 MUST 4: the Cahiers (.outlaw/specs) and their ready tasks; « /spec <fonctionnalité> » drafts a new one.
            val specs by androidx.compose.runtime.produceState(emptyList<com.jarves.mh.outlaw.ux.SpecWorkflow.Spec>(), root, refresh) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    root?.let { r -> runCatching { com.jarves.mh.outlaw.ux.SpecWorkflow.list(r) }.getOrNull() }.orEmpty()
                }
            }
            Text(stringResource(R.string.uxh_specs), style = OutlawType.labelLarge, color = c.textSecondary)
            if (specs.isEmpty()) Text(stringResource(R.string.uxh_specs_none), style = OutlawType.bodySmall, color = c.textSecondary)
            specs.forEach { spec ->
                Text(
                    stringResource(R.string.uxh_spec_progress, spec.feature, spec.progress),
                    style = OutlawType.bodySmall,
                    color = c.textPrimary,
                    modifier = Modifier.testTag("outlaw_ux_spec_" + spec.dir.name),
                )
                spec.ready.take(3).forEach { task ->
                    OutlawButton(stringResource(R.string.uxh_spec_run, task.number, task.text), {
                        onSend(com.jarves.mh.outlaw.ux.SpecWorkflow.taskPrompt(spec, task))
                        onClose()
                    }, Modifier.fillMaxWidth().testTag("outlaw_ux_spec_task_" + spec.dir.name + "_" + task.number))
                }
            }
            val capStore = UxLive.caps.collectAsState().value
            var editCaps by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
            if (capStore != null) {
                OutlawButton(stringResource(R.string.uxh_budget_cap_title), { editCaps = true }, Modifier.fillMaxWidth().testTag("outlaw_ux_tools_cap"))
                if (editCaps) OutlawBudgetCapEditor(capStore.get(projectId), onSave = { capStore.set(projectId, it) }, onClose = { editCaps = false })
            }
            Text(stringResource(R.string.uxh_plugins), style = OutlawType.labelLarge, color = c.textSecondary)
            if (data.plugins.isEmpty()) Text(stringResource(R.string.uxh_plugins_none), style = OutlawType.bodySmall, color = c.textSecondary)
            data.plugins.forEach { p ->
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().testTag("outlaw_ux_plugin_" + p.name)) {
                    Text(p.name, style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.weight(1f))
                    OutlawButton(stringResource(if (p.approved) R.string.uxh_plugin_revoke else R.string.uxh_plugin_allow), {
                        val ext = UxLive.ux?.extensions
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { if (p.approved) ext?.revoke(p.name) else ext?.approve(p) }
                            refresh++
                        }
                    })
                }
            }
            if (root != null && data.imports.isNotEmpty()) {
                Text(data.imports.joinToString(com.jarves.mh.ui.design.joinSeparator()) { it.what }, style = OutlawType.bodySmall, color = c.textSecondary)
                OutlawButton(stringResource(R.string.uxh_import_rules), {
                    scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                        val done = runCatching { com.jarves.mh.outlaw.ux.AgentImport.apply(root, data.imports) }.getOrDefault(emptyList())
                        status = context.getString(R.string.uxh_import_done, done.size)
                        refresh++
                    }
                }, Modifier.fillMaxWidth().testTag("outlaw_ux_agent_import"))
            }
            if (data.latestRunId != null) {
                OutlawButton(stringResource(R.string.uxh_export), {
                    exportLauncher.launch("outlaw-session" + com.jarves.mh.outlaw.ux.SessionExport.EXTENSION)
                }, Modifier.fillMaxWidth().testTag("outlaw_ux_export"))
            }
            OutlawButton(stringResource(R.string.uxh_import_session), { importLauncher.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth().testTag("outlaw_ux_import"))
            status?.let { Text(it, style = OutlawType.bodySmall, color = c.textPrimary, modifier = Modifier.testTag("outlaw_ux_tools_status")) }
            imported?.let { s ->
                Text(s.title, style = OutlawType.labelLarge, color = c.textPrimary)
                s.transcript.take(40).forEach { m ->
                    val line = when (m) {
                        is com.jarves.mh.outlaw.core.ModelMessage.User -> "› " + m.text
                        is com.jarves.mh.outlaw.core.ModelMessage.Assistant -> m.text
                        else -> ""
                    }
                    if (line.isNotBlank()) Text(line, style = OutlawType.bodySmall, color = c.textSecondary, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
            OutlawButton(stringResource(R.string.uxh_close), onClose, Modifier.fillMaxWidth())
        }
    }
}

/** Off the main thread: the project's root, plugins, importable rules and newest journal run. */
internal fun loadUxTools(projectId: String): UxToolsData {
    val root = runCatching { UxLive.projectRoot(projectId) }.getOrNull()
    val ext = UxLive.ux?.extensions
    val journal = UxLive.journal
    val latest = runCatching {
        journal?.loadNow().orEmpty().filter { it.spec.projectId == projectId }.maxByOrNull { journal?.dir(it.spec.runId)?.lastModified() ?: 0L }
    }.getOrNull()
    return UxToolsData(
        root = root,
        plugins = if (root != null && ext != null) runCatching { ext.plugins(root) }.getOrDefault(emptyList()) else emptyList(),
        imports = root?.let { runCatching { com.jarves.mh.outlaw.ux.AgentImport.detect(it) }.getOrDefault(emptyList()) }.orEmpty(),
        latestRunId = latest?.spec?.runId,
        latestEngine = latest?.spec?.engine?.toString().orEmpty(),
        // v21 (hf2 critic S4): an agent routine's run carries the brief the engine got; the title is what was asked.
        latestTitle = latest?.spec?.prompt?.let { p -> runCatching { com.jarves.mh.outlaw.agents.AgentBrief.splitComposed(p)?.second }.getOrNull() ?: p }
            ?.lineSequence()?.firstOrNull()?.take(60).orEmpty(),
    )
}
