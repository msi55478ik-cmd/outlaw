package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.jarves.mh.R
import com.jarves.mh.outlaw.brain.VecuCase
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.obsidian.MIN_TOUCH
import com.jarves.mh.ui.obsidian.ObsidianType
import com.jarves.mh.ui.theme.OutlawTheme

const val BRAIN_ROW_TAG = "f7-brain-row"
const val VECU_ROW_TAG = "f7-vecu-row"
const val BRAIN_PICKER_TAG = "f7-brain-picker"
const val BRAIN_PICK_ROW_TAG = "f7-brain-pick"
const val VECU_LIST_TAG = "f7-vecu-list"
const val VECU_DELETE_TAG = "f7-vecu-delete"
const val SOUVENIRS_ROW_TAG = "v25-souvenirs-row"
const val SOUVENIRS_LIST_TAG = "v25-souvenirs-list"
const val SOUVENIR_HIDE_TAG = "v25-souvenir-hide"
const val LEARNING_SWITCH_TAG = "v25-learning-switch"
const val SOUVENIR_CARD_TAG = "v25-souvenir-card"
const val AGENT_TOOLS_TAG = "b43-agent-tools"
const val AGENT_REPOS_TAG = "b43-agent-repos"
const val AGENT_TOOLBOX_ACTION_TAG = "b43-toolbox-action"
const val AGENT_TOOLBOX_SHEET_TAG = "v25-toolbox-sheet"

/** B4.3: one tool of the agent's Cerveau, its state from a real check in Linux ([AgentToolbox.states]). */
data class ToolboxRow(
    val id: String,
    val name: String,
    val installed: Boolean,
    /** The installed version, when the check read one. */
    val version: String? = null,
    val busy: Boolean = false,
    /** The exit code of the last failed install or clone (shown as « Échec », the code kept for the record). */
    val failed: Int? = null,
    /** v25: what it is for, in words (from the pack: « Couteau suisse d’images »), shown instead of the package name. */
    val label: String? = null,
) {
    companion object {
        /** The head of a pack tool's role, as a short name: up to its first « : », « ( », « , » or « . », 42 chars at most. */
        fun labelOf(role: String): String? {
            // 0.2.2 A3-9 (Guest's audit: raw package names on the agent page): a role that opens on the command itself
            // (« `rsvg-convert` : rendre un SVG en PNG… ») is named by what it does, not by the command.
            val colon = role.indexOf(':')
            val text = if (colon > 0 && '`' in role.substring(0, colon) && role.substring(colon + 1).isNotBlank()) role.substring(colon + 1) else role
            val head = text.replace("`", "").split(':', '(', ',', '.', ';').first().trim().replaceFirstChar { it.uppercaseChar() }
            if (head.length < 3) return null
            return if (head.length <= 42) head else head.take(42).substringBeforeLast(' ').trimEnd() + "…"
        }
    }
}

/**
 * F7 « Cerveau » on an agent's page: two rows, titles plus live values only — « Cerveau » with the pack given to the
 * agent (or « Aucun »), « Vécu » with the number of verified cases it kept. Each opens its sheet: the pack picker, the
 * Vécu list (each case deletable). Nothing here says the agent « knows » anything: it names a pack and counts cases.
 */
data class AgentBrainRows(
    /** The slugs of the shipped packs, in order. */
    val packs: List<String>,
    /** The slug given to this agent, or null (« Aucun »). */
    val selected: String?,
    val vecu: List<VecuCase>,
    val onPick: (String?) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    /** B4.3: the Cerveau's tools ([ToolboxRow.installed] from a real check) and repos ([ToolboxRow.version] = the clone's commit); empty while Linux is not installed. */
    val tools: List<ToolboxRow> = emptyList(),
    val repos: List<ToolboxRow> = emptyList(),
    /** B4.3: install (or update) one tool / clone (or update) one repo, through the approval card. */
    val onInstall: (String) -> Unit = {},
    val onClone: (String) -> Unit = {},
    /** v25: the agent's proven lessons (newest first), how many came this week, its « Apprendre de mes tâches » switch. */
    val lessons: List<com.jarves.mh.outlaw.brain.Lesson> = emptyList(),
    val newThisWeek: Int = 0,
    val learning: Boolean = true,
    val onLearning: (Boolean) -> Unit = {},
    val onForget: (String) -> Unit = {},
    /** v25: its Cerveau's invented life (the souvenirs the person hid left out); [onHideSouvenir] takes a souvenir's id. */
    val souvenirs: List<com.jarves.mh.outlaw.brain.Souvenir> = emptyList(),
    val onHideSouvenir: (String) -> Unit = {},
)

/**
 * The rows' state for [agent]: the shipped packs and its Vécu, read off the UI thread when the page opens (the newest
 * task chats are scanned for verified fixes first, so a fix confirmed since the last visit is counted). [onPick] saves
 * the chosen pack on the agent; a deleted case leaves the file at once and the list re-reads it.
 */
@Composable
internal fun rememberAgentBrainRows(
    agent: com.jarves.mh.outlaw.agents.PersonalAgent,
    /** B4H2: the page's own re-read (its Mémoire) when opening it seeded the agent's Cerveau. */
    onSeeded: () -> Unit = {},
    /** B4.3: Linux and the approval broker, for the toolbox (null: no Outils / Repos rows). */
    toolBackends: com.jarves.mh.ui.ToolsController? = null,
    onPick: (String?) -> Unit,
): AgentBrainRows {
    val context = androidx.compose.ui.platform.LocalContext.current
    val store = remember { com.jarves.mh.outlaw.brain.AgentBrain.store(context.filesDir) }
    var packs by remember { mutableStateOf(emptyList<com.jarves.mh.outlaw.brain.ExpertPack>()) }
    var vecu by remember(agent.id) { mutableStateOf(emptyList<VecuCase>()) }
    val lessonStore = remember { com.jarves.mh.outlaw.brain.AgentBrain.lessons(context.filesDir) }
    var mind by remember(agent.id) { mutableStateOf(AgentMind()) }
    var reads by remember(agent.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    // B4H2: a changed Cerveau re-reads the Vécu (its seeded cases were swapped).
    androidx.compose.runtime.LaunchedEffect(agent.id, agent.brain, reads) {
        val (p, v, seeded) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val p = com.jarves.mh.outlaw.brain.ExpertPacks.load(context)
            // B4H2: an agent whose Cerveau came before this build (or whose seeding did not run yet) is seeded now.
            val seeded = com.jarves.mh.outlaw.brain.AgentBrain.seed(context, agentStore(context.filesDir), agent).memoryChanged
            if (reads == 0) com.jarves.mh.outlaw.brain.AgentBrain.learn(context.filesDir, agent, store, lessonStore)
            mind = AgentMind.read(context, lessonStore, agent)
            Triple(p, store.list(agent.id), seeded)
        }
        packs = p; vecu = v
        if (seeded) onSeeded()
    }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    // B4.3: the toolbox — real checks in Linux (one call for all the tools, the clones read on disk), re-read after
    // every action. Installing and cloning reach the network: each goes through the approval card, never silently.
    val pack = packs.firstOrNull { it.slug == agent.brain }
    var linux by remember { mutableStateOf(false) }
    var states by remember(agent.id, agent.brain) { mutableStateOf(emptyMap<String, com.jarves.mh.outlaw.brain.AgentToolbox.ToolState>()) }
    var cloned by remember(agent.id, agent.brain) { mutableStateOf(emptyMap<String, String?>()) }
    var busy by remember(agent.id) { mutableStateOf(emptySet<String>()) }
    var failed by remember(agent.id) { mutableStateOf(emptyMap<String, Int>()) }
    var checks by remember(agent.id) { androidx.compose.runtime.mutableIntStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(agent.id, pack, checks) {
        val exec = toolBackends?.linuxExec ?: return@LaunchedEffect
        val p = pack ?: return@LaunchedEffect
        val read = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            if (!exec.available()) return@withContext null
            val home = exec.guestHome()
            val s = com.jarves.mh.outlaw.brain.AgentToolbox.states(exec, p.toolbox.tools)
            val c = p.toolbox.repos.associate { r -> r.id to home?.let { com.jarves.mh.outlaw.brain.AgentToolbox.clonedAt(com.jarves.mh.outlaw.brain.AgentToolbox.hostDir(it, agent.id), r) } }
            s to c
        }
        linux = read != null
        if (read != null) { states = read.first; cloned = read.second }
    }
    fun act(id: String, run: suspend (com.jarves.mh.tools.impl.LinuxExec, com.jarves.mh.outlaw.tool.ApprovalPort) -> com.jarves.mh.outlaw.brain.AgentToolbox.Outcome) {
        val backends = toolBackends ?: return
        if (id in busy) return
        busy = busy + id
        scope.launch {
            val port = backends.nativeApprovalPort()
            val out = if (port == null) com.jarves.mh.outlaw.brain.AgentToolbox.Outcome.Refused
            else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { run(backends.linuxExec, port) }
            failed = if (out is com.jarves.mh.outlaw.brain.AgentToolbox.Outcome.Failed) failed + (id to out.exitCode) else failed - id
            busy = busy - id
            checks++
        }
    }
    val res = context.resources
    return AgentBrainRows(
        packs = packs.map { it.slug },
        selected = agent.brain,
        vecu = vecu,
        tools = if (!linux || pack == null) emptyList() else pack.toolbox.tools.filter { com.jarves.mh.outlaw.brain.AgentToolbox.installScript(it) != null }.map { t ->
            val s = states[t.id]
            ToolboxRow(t.id, t.name, s?.installed == true, s?.version, t.id in busy, failed[t.id], ToolboxRow.labelOf(t.role))
        },
        repos = if (!linux || pack == null) emptyList() else pack.toolbox.repos.filter { com.jarves.mh.outlaw.brain.AgentToolbox.repoDir(it) != null }.map { r ->
            val sha = cloned[r.id]
            ToolboxRow(r.id, r.name, sha != null, sha, r.id in busy, failed[r.id], ToolboxRow.labelOf(r.why))
        },
        onInstall = { id ->
            pack?.toolbox?.tools?.firstOrNull { it.id == id }?.let { t ->
                act(id) { exec, port -> com.jarves.mh.outlaw.brain.AgentToolbox.install(exec, port, agent.id, t, res.getString(R.string.f43_ask_install, t.name, agent.name)) }
            }
        },
        onClone = { id ->
            pack?.toolbox?.repos?.firstOrNull { it.id == id }?.let { r ->
                act(id) { exec, port -> com.jarves.mh.outlaw.brain.AgentToolbox.clone(exec, port, agent.id, r, res.getString(R.string.f43_ask_clone, r.name, agent.name)) }
            }
        },
        onPick = onPick,
        onDelete = { id -> scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { store.delete(agent.id, id) }; reads++ } },
        lessons = mind.lessons,
        newThisWeek = mind.newThisWeek,
        learning = mind.learning,
        onLearning = { on -> scope.launch { mind = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lessonStore.setLearning(agent.id, on); AgentMind.read(context, lessonStore, agent) } } },
        onForget = { id -> scope.launch { mind = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lessonStore.forget(agent.id, id); AgentMind.read(context, lessonStore, agent) } } },
        souvenirs = mind.souvenirs,
        onHideSouvenir = { id ->
            agent.brain?.let { slug ->
                scope.launch { mind = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { lessonStore.hideSouvenir(agent.id, "$slug/$id"); AgentMind.read(context, lessonStore, agent) } }
            }
        },
    )
}

/** v25: what the agent's page reads of its mind, off the UI thread: lessons, this week's count, the switch, its souvenirs. */
internal data class AgentMind(
    val lessons: List<com.jarves.mh.outlaw.brain.Lesson> = emptyList(),
    val newThisWeek: Int = 0,
    val learning: Boolean = true,
    val souvenirs: List<com.jarves.mh.outlaw.brain.Souvenir> = emptyList(),
) {
    companion object {
        fun read(context: android.content.Context, lessons: com.jarves.mh.outlaw.brain.LessonStore, agent: com.jarves.mh.outlaw.agents.PersonalAgent): AgentMind {
            val slug = agent.brain
            val hidden = lessons.hiddenSouvenirs(agent.id)
            val lives = if (slug == null) emptyList() else com.jarves.mh.outlaw.brain.Souvenirs.load(context)[slug].orEmpty()
            return AgentMind(lessons.list(agent.id), lessons.learnedThisWeek(agent.id), lessons.learning(agent.id), lives.filter { "$slug/${it.id}" !in hidden })
        }
    }
}

/** The localized title of a shipped pack; an unknown slug shows as written (never blank). */
@Composable
fun brainPackTitle(slug: String): String = when (slug) {
    "analyste-donnees" -> stringResource(R.string.f7_pack_analyste_donnees)
    "android-kotlin" -> stringResource(R.string.f7_pack_android_kotlin)
    "audit-securite" -> stringResource(R.string.f7_pack_audit_securite)
    "chef-produit" -> stringResource(R.string.f7_pack_chef_produit)
    "chercheur" -> stringResource(R.string.f7_pack_chercheur)
    "debogueur" -> stringResource(R.string.f7_pack_debogueur)
    "designer-ui" -> stringResource(R.string.f7_pack_designer_ui)
    "developpeur-fullstack" -> stringResource(R.string.f7_pack_developpeur_fullstack)
    "redacteur" -> stringResource(R.string.f7_pack_redacteur)
    "relecteur-code" -> stringResource(R.string.f7_pack_relecteur_code)
    "retro-ingenierie-autorisee" -> stringResource(R.string.f7_pack_retro_ingenierie)
    else -> slug
}

@Composable
fun AgentBrainSection(rows: AgentBrainRows) {
    val c = OutlawTheme.colors
    var picker by rememberSaveable { mutableStateOf(false) }
    var list by rememberSaveable { mutableStateOf(false) }
    var lives by rememberSaveable { mutableStateOf(false) }
    var tools by rememberSaveable { mutableStateOf(false) }
    val value = rows.selected?.takeIf { it in rows.packs }?.let { brainPackTitle(it) } ?: stringResource(R.string.f7_brain_none)
    InsetGroupedSection {
        InsetGroupedRow(
            title = stringResource(R.string.f7_brain_title),
            trailing = { Text(value, style = IosType.body, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            chevron = true,
            onClick = { picker = true },
            stackTrailingAtLargeText = true,
            modifier = Modifier.testTag(BRAIN_ROW_TAG),
        )
        // v25: « Ce que j’ai appris » (its proven lessons and its own verified fixes) and « Souvenirs » (its invented life
        // and the real cases it opened with): titles and live counts only; each opens its sheet.
        val learned = rows.lessons.size + rows.vecu.count { it.seed == null }
        val lived = rows.souvenirs.size
        val hasLife = lived > 0 || rows.vecu.any { it.seed != null }
        val newLabel = if (rows.newThisWeek > 0) androidx.compose.ui.res.pluralStringResource(R.plurals.v25_learned_new, rows.newThisWeek, rows.newThisWeek) else null
        InsetGroupedRow(
            title = stringResource(R.string.v25_learned_title),
            trailing = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (rows.newThisWeek > 0) {
                        Text(
                            "\u2066+" + rows.newThisWeek + "\u2069", style = IosType.footnote, color = c.accentText, maxLines = 1,
                            modifier = Modifier.clip(CircleShape).background(c.accentContainer).padding(horizontal = 8.dp, vertical = 2.dp)
                                .semantics { newLabel?.let { contentDescription = it } },
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(learned.toString(), style = IosType.body, color = c.textSecondary, maxLines = 1)
                }
            },
            chevron = true,
            divider = hasLife,
            onClick = { list = true },
            modifier = Modifier.testTag(VECU_ROW_TAG),
        )
        if (hasLife) {
            InsetGroupedRow(
                title = stringResource(R.string.v25_souvenirs_title),
                trailing = { Text(lived.toString(), style = IosType.body, color = c.textSecondary, maxLines = 1) },
                chevron = true,
                divider = false,
                onClick = { lives = true },
                modifier = Modifier.testTag(SOUVENIRS_ROW_TAG),
            )
        }
    }
    // 0.2.0 audit A5: the trade's exam result under the section, as a footnote (only for a chosen brain).
    rows.selected?.takeIf { it in rows.packs }?.let { slug -> BrainExamLine(slug) }
    // v25 (Guest's agent-page review: « on dirait un gestionnaire de paquets »): one « Outils » row with what is installed,
    // opening the sheet where they are managed.
    val toolCount = rows.tools.size + rows.repos.size
    if (toolCount > 0) {
        InsetGroupedSection(modifier = Modifier.padding(top = 8.dp)) {
            InsetGroupedRow(
                title = stringResource(R.string.f43_tools),
                trailing = { Text((rows.tools + rows.repos).count { it.installed }.toString(), style = IosType.body, color = c.textSecondary, maxLines = 1) },
                chevron = true,
                divider = false,
                onClick = { tools = true },
                modifier = Modifier.testTag(AGENT_TOOLS_TAG),
            )
        }
    }
    if (picker) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { picker = false }) {
            BrainPickerContent(rows.packs, rows.selected) { picked -> rows.onPick(picked); picker = false }
        }
    }
    if (list) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { list = false }) {
            LearnedListContent(rows.lessons, rows.vecu.filter { it.seed == null }, rows.learning, onForget = rows.onForget, onDelete = rows.onDelete, onLearning = rows.onLearning)
        }
    }
    if (tools) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { tools = false }) { ToolboxContent(rows) }
    }
    if (lives) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { lives = false }) {
            SouvenirsContent(rows.souvenirs, rows.vecu.filter { it.seed != null }, onHide = rows.onHideSouvenir, onDelete = rows.onDelete)
        }
    }
}

/** « Cerveau »: « Aucun », then each shipped pack, as radio rows (v25: its rules are no longer listed on screen). */
@Composable
fun BrainPickerContent(
    packs: List<String>,
    selected: String?,
    modifier: Modifier = Modifier,
    onPick: (String?) -> Unit,
) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp).testTag(BRAIN_PICKER_TAG)) {
        Text(
            stringResource(R.string.f7_brain_title), style = ObsidianType.section, color = c.textPrimary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
        )
        val current = selected?.takeIf { it in packs }
        BrainPickRow(stringResource(R.string.f7_brain_none), current == null) { onPick(null) }
        packs.forEach { slug -> BrainPickRow(brainPackTitle(slug), current == slug) { onPick(slug) } }
    }
}

@Composable
private fun BrainPickRow(title: String, selected: Boolean, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp).testTag(BRAIN_PICK_ROW_TAG),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).border(if (selected) 6.dp else 1.5.dp, if (selected) c.textPrimary else c.textTertiary, CircleShape))
        Spacer(Modifier.width(14.dp))
        Text(title, style = ObsidianType.quietRow, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
    }
}

/** B4H2: one field of a Vécu case: its label as a quiet caption over its value. */
@Composable
private fun VecuField(label: String, value: String, maxLines: Int = 4) {
    val c = OutlawTheme.colors
    Text(label, style = ObsidianType.caption, color = c.textTertiary, modifier = Modifier.padding(top = 4.dp))
    Text(value, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** A 48 dp round delete / forget action with its label for TalkBack. */
@Composable
private fun ForgetAction(label: String, item: String, tag: String, onClick: () -> Unit) = ForgetButton(label, item, tag, onClick)

const val FORGET_CONFIRM_TAG = "v25-forget-confirm"

/**
 * v25: a 48 dp « Oublier » action named for TalkBack after its item; forgetting is for good (never learned again), so it
 * asks first (« Oublier ce souvenir ? », Oublier / Annuler).
 */
@Composable
fun ForgetButton(label: String, item: String, tag: String, onForget: () -> Unit) {
    val c = OutlawTheme.colors
    var ask by remember { mutableStateOf(false) }
    if (ask) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { ask = false },
            title = { Text(stringResource(R.string.v25_forget_confirm)) },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { ask = false; onForget() }, modifier = Modifier.heightIn(min = MIN_TOUCH).testTag(FORGET_CONFIRM_TAG)) {
                    Text(label, color = c.danger)
                }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { ask = false }, modifier = Modifier.heightIn(min = MIN_TOUCH)) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    Box(
        Modifier.size(MIN_TOUCH).clip(CircleShape).clickable(role = Role.Button) { ask = true }
            .semantics { contentDescription = "$label, ${item.take(80)}" }.testTag(tag),
        contentAlignment = Alignment.Center,
    ) { Icon(OutlawIcons.Trash, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(20.dp)) }
}

@Composable
private fun SheetHeading(text: String) {
    Text(
        text, style = ObsidianType.section, color = OutlawTheme.colors.textPrimary,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).semantics { heading() },
    )
}

@Composable
private fun SubHeading(text: String) {
    Text(
        text, style = ObsidianType.caption, color = OutlawTheme.colors.textSecondary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 4.dp).semantics { heading() },
    )
}

/**
 * v25 « Ce que j’ai appris »: the « Apprendre de mes tâches » switch first, then the agent's proven lessons (a fixed
 * mistake says so), then its own verified fixes, each forgettable; « Rien pour l’instant » when empty.
 */
@Composable
fun LearnedListContent(
    lessons: List<com.jarves.mh.outlaw.brain.Lesson>,
    cases: List<VecuCase>,
    learning: Boolean,
    modifier: Modifier = Modifier,
    onForget: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    onLearning: (Boolean) -> Unit = {},
) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp).testTag(VECU_LIST_TAG)) {
        SheetHeading(stringResource(R.string.v25_learned_title))
        Row(
            Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH)
                .toggleable(value = learning, role = Role.Switch, onValueChange = onLearning)
                .padding(horizontal = 20.dp, vertical = 8.dp).testTag(LEARNING_SWITCH_TAG),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.v25_learning_switch), style = ObsidianType.quietRow, color = c.textPrimary, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            com.jarves.mh.ui.design.ios.OutlawSwitch(checked = learning, onCheckedChange = null)
        }
        if (lessons.isEmpty() && cases.isEmpty()) {
            Text(stringResource(R.string.v25_learned_none), style = ObsidianType.quietRow, color = c.textSecondary, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
        }
        val forget = stringResource(R.string.v25_forget)
        lessons.forEach { l ->
            Row(Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
                    if (l.kind == com.jarves.mh.outlaw.brain.Lesson.KIND_ERREUR) {
                        Text(stringResource(R.string.v25_lesson_error), style = ObsidianType.caption, color = c.textTertiary)
                    }
                    Text(l.lecon, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis)
                    if (l.recit.isNotBlank()) {
                        Text(l.recit, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                ForgetAction(forget, l.lecon, VECU_DELETE_TAG) { onForget(l.id) }
            }
        }
        cases.asReversed().forEach { case -> VecuCaseRow(case, forget) { onDelete(case.id) } }
    }
}

/** One verified fix (the agent's own, or a real case its Cerveau opened with): its title, then the fix in one or two lines. */
@Composable
private fun VecuCaseRow(case: VecuCase, label: String, onDelete: () -> Unit) {
    val c = OutlawTheme.colors
    val title = case.title.ifBlank { case.problem }
    Row(Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textPrimary, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(case.fix, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        ForgetAction(label, title, VECU_DELETE_TAG, onDelete)
    }
}

/**
 * v25 « Souvenirs »: the agent's invented working life under « Vie inventée » — each memory its title, when · where and
 * the start of the story; a tap opens the whole story, what it took from it and the exception — then under « Cas réels »
 * the real cases its Cerveau opened with. Each can go.
 */
@Composable
fun SouvenirsContent(
    souvenirs: List<com.jarves.mh.outlaw.brain.Souvenir>,
    cases: List<VecuCase>,
    modifier: Modifier = Modifier,
    onHide: (String) -> Unit = {},
    onDelete: (String) -> Unit = {},
    /** The souvenir shown opened at first (for the review shots); a tap opens or closes any. */
    opened: String? = null,
) {
    val c = OutlawTheme.colors
    val forget = stringResource(R.string.v25_forget)
    var open by rememberSaveable { mutableStateOf(opened) }
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp).testTag(SOUVENIRS_LIST_TAG)) {
        SheetHeading(stringResource(R.string.v25_souvenirs_title))
        if (souvenirs.isNotEmpty()) SubHeading(stringResource(R.string.v25_invented_life))
        souvenirs.forEach { s ->
            val expanded = open == s.id
            Row(Modifier.fillMaxWidth().heightIn(min = MIN_TOUCH).padding(end = 4.dp), verticalAlignment = Alignment.Top) {
                Column(
                    Modifier.weight(1f).clickable { open = if (expanded) null else s.id }
                        .padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp).semantics(mergeDescendants = true) {}.testTag(SOUVENIR_CARD_TAG),
                ) {
                    Text(s.titre, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val where = listOf(s.quand, s.ou).filter { it.isNotBlank() }.joinToString(com.jarves.mh.ui.design.joinSeparator())
                    if (where.isNotEmpty()) Text(where, style = ObsidianType.caption.copy(textDirection = TextDirection.Content), color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        s.recit, style = ObsidianType.quietRow.copy(textDirection = TextDirection.Content), color = c.textSecondary,
                        maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp),
                    )
                    if (expanded) {
                        VecuField(stringResource(R.string.v25_souvenir_retained), s.lecon, maxLines = 6)
                        if (s.sauf.isNotBlank()) VecuField(stringResource(R.string.v25_souvenir_unless), s.sauf, maxLines = 4)
                    }
                }
                ForgetAction(forget, s.titre, SOUVENIR_HIDE_TAG) { onHide(s.id) }
            }
        }
        if (cases.isNotEmpty()) {
            SubHeading(stringResource(R.string.v25_real_cases))
            cases.forEach { case -> VecuCaseRow(case, forget) { onDelete(case.id) } }
        }
    }
}

/** v25: the agent's toolbox sheet — its tools, then its references, each with its one action (install, update, clone). */
@Composable
fun ToolboxContent(rows: AgentBrainRows, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp).testTag(AGENT_TOOLBOX_SHEET_TAG)) {
        SheetHeading(stringResource(R.string.f43_tools))
        if (rows.tools.isNotEmpty()) {
            InsetGroupedSection {
                rows.tools.forEachIndexed { i, t -> ToolboxItem(t, stringResource(if (t.installed) R.string.f43_update else R.string.f43_install), i < rows.tools.lastIndex) { rows.onInstall(t.id) } }
            }
        }
        if (rows.repos.isNotEmpty()) {
            InsetGroupedSection(header = stringResource(R.string.f43_repos), modifier = Modifier.testTag(AGENT_REPOS_TAG)) {
                rows.repos.forEachIndexed { i, r -> ToolboxItem(r, stringResource(if (r.installed) R.string.f43_update else R.string.f43_clone), i < rows.repos.lastIndex, clone = true) { rows.onClone(r.id) } }
            }
        }
    }
}

/**
 * B4.3: one tool or repo of the agent's toolbox — its name, its live state (the installed version or the clone's commit,
 * « Installé » when no version was read, the exit code of a failed run) and one 48 dp action: install / clone when it
 * is not there, update when it is. The action goes through the approval card; while it runs the icon is a still loader
 * (no animation) and the action waits.
 */
@Composable
private fun ToolboxItem(row: ToolboxRow, action: String, divider: Boolean, clone: Boolean = false, onClick: () -> Unit) {
    val c = OutlawTheme.colors
    val value = when {
        // v25 (Guest's agent-page review): no exit code, no version or commit — « Échec », « Installé ».
        row.failed != null -> stringResource(R.string.f43_failed)
        row.installed -> stringResource(R.string.f43_installed)
        // 0.2.2 A3-9: every row says whether it is there — « Pas installé » until the install or clone ran.
        row.busy -> null
        else -> stringResource(R.string.v022e_not_installed)
    }
    InsetGroupedRow(
        title = row.label ?: row.name,
        value = value,
        divider = divider,
        stackTrailingAtLargeText = true,
        trailing = {
            val icon = when {
                row.busy -> OutlawIcons.Loader
                row.installed -> OutlawIcons.RefreshCw
                clone -> OutlawIcons.GitBranch
                else -> OutlawIcons.Download
            }
            Box(
                Modifier
                    .size(MIN_TOUCH)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .clickable(enabled = !row.busy, role = Role.Button, onClickLabel = action, onClick = onClick)
                    .semantics { contentDescription = action + " " + row.name }
                    .testTag(AGENT_TOOLBOX_ACTION_TAG),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = if (row.busy) c.textSecondary else c.accent, modifier = Modifier.size(22.dp))
            }
        },
    )
}

const val BRAIN_EXAM_TAG = "v020-brain-exam"

/** « Examen du 31 oct. : 87/100 avec ce cerveau (81 sans). », or that the trade has not taken it yet. */
@Composable
fun BrainExamLine(slug: String) {
    val c = OutlawTheme.colors
    val exam = com.jarves.mh.outlaw.brain.BrainExams.of(slug)
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val text = if (exam != null) {
        val day = exam.on.format(java.time.format.DateTimeFormatter.ofPattern("d MMM", locale))
        stringResource(R.string.v020_exam_line, day, exam.score, exam.baseline)
    } else stringResource(R.string.v020_exam_none)
    Text(text, style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 6.dp).testTag(BRAIN_EXAM_TAG))
}
