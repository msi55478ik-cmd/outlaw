package com.jarves.mh.ui.myagents

import com.jarves.mh.ui.theme.composerDisc
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.AgentGlyph
import com.jarves.mh.outlaw.agents.AgentHue
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.ui.agents.Mascot
import com.jarves.mh.ui.agents.MascotMood
import com.jarves.mh.ui.agents.MascotGazeHost
import com.jarves.mh.ui.agents.palette
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosColors
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.design.ios.LargeTitleScaffold
import com.jarves.mh.ui.design.ios.OutlawTab
import com.jarves.mh.ui.design.ios.OutlawTabBar
import com.jarves.mh.ui.motion.LocalReducedMotion
import com.jarves.mh.ui.motion.OutlawSprings
import com.jarves.mh.ui.motion.motionSpec
import com.jarves.mh.ui.theme.OutlawTheme

const val MY_AGENTS_TAG = "v2-my-agents"
const val AGENT_DETAIL_TAG = "v2-agent-detail"
const val AGENT_ROW_TAG = "v2-agent-row"
const val AGENT_CREATE_TAG = "v2-agent-create"

/** The three tabs of the Agents space (Guest's Muse reference: Chat · Tâches · Créer). */
/** CREATE is a page opened from the + menu (brief R4: one entry per destination), not a bottom-bar tab. */
enum class AgentsTab { CHAT, TASKS, CREATE, TEAM }

data class AgentRowUi(
    val agent: PersonalAgent,
    /** The last task's title, or null when the agent has done nothing yet. */
    val lastLine: String?,
    /** A task of this agent is running right now (in the background or on screen). */
    val running: Boolean,
    /** « 14:02 », « hier » … already formatted. */
    val whenLabel: String?,
    /** 2.0.0-beta2 agents B: a one-line preview of the agent's last answer (null = none read yet: [lastLine] shows). */
    val preview: String? = null,
    /** The agent's last answer waits on the person (an open question or a proposed action). */
    val waiting: Boolean = false,
    /** When the last task started (for « il y a 5 min »); null = never. */
    val at: Long? = null,
    /** 0.2.0 N2: the agent did something on its own since the person last opened it. */
    val unread: Boolean = false,
    /** 0.2.2 item 3: what the running agent does now ([com.jarves.mh.ui.v022.LiveStatus]); null = thinking. */
    val step: com.jarves.mh.ui.v022.LiveStatus.Step? = null,
)

data class AgentTaskRowUi(
    val agent: PersonalAgent,
    val projectId: String,
    val chatId: String,
    val title: String,
    val running: Boolean,
    val whenLabel: String,
    /** 0.2.0: when it started (epoch ms; 0 = unknown), for « depuis 2 min » on the running card. */
    val startedAt: Long = 0L,
)

data class MyAgentsUi(
    val rows: List<AgentRowUi> = emptyList(),
    val tasks: List<AgentTaskRowUi> = emptyList(),
    val tab: AgentsTab = AgentsTab.CHAT,
    /** 2.0.0-beta2 agents B: the person's groups of agents. */
    val groups: List<AgentGroupRowUi> = emptyList(),
    /** 2.2: the engines an agent may run on (the creator's « Modèle »). */
    val engines: List<com.jarves.mh.outlaw.agents.EngineFacts> = emptyList(),
    /** 2.2 (code critic B1 R2 M3): the chats of agents the person deleted (archived), under « Archivés ». */
    val archived: List<AgentTaskRowUi> = emptyList(),
    /** F5 (AUDIT A P1 #27): the archived agents themselves (one with no chat included), each with « Restaurer ». */
    val archivedAgents: List<com.jarves.mh.outlaw.agents.PersonalAgent> = emptyList(),
)

class MyAgentsActions(
    /** 2.2 « Créer un agent » (Manus): name, what it does, its look, its model. Null = the beta2 creator. */
    val onCreateAgent: ((name: String, role: String, look: AgentLook, engine: com.jarves.mh.outlaw.agents.AgentEngineChoice) -> Unit)? = null,
    /** 0.2.0 Éclore EC1: « + › Agent » is a short guided conversation; null = straight to the form (previews). */
    val onHatch: ((com.jarves.mh.outlaw.agents.HatchProposal) -> Unit)? = null,
    val onBack: () -> Unit = {},
    val onTab: (AgentsTab) -> Unit = {},
    val onOpenAgent: (String) -> Unit = {},
    val onOpenTask: (projectId: String, chatId: String) -> Unit = { _, _ -> },
    val onCreate: (name: String, role: String, glyph: AgentGlyph, hue: AgentHue, mascot: AgentMascot?) -> Unit = { _, _, _, _, _ -> },
    /** 2.0.0-beta2 agents B: the creator with the shape and colour rows (null = [onCreate] with the mascot only). */
    val onCreateLook: ((name: String, role: String, title: String, look: AgentLook) -> Unit)? = null,
    /** « Discuter » on the main agent's card: its latest chat, else its page. */
    val onDiscuss: (String) -> Unit = onOpenAgent,
    /** Hide an agent from the list, or show it again. */
    val onSetHidden: (id: String, hidden: Boolean) -> Unit = { _, _ -> },
    /** 0.2.0 N1: long press › Épingler / Désépingler (null = no menu). */
    val onSetPinned: ((id: String, pinned: Boolean) -> Unit)? = null,
    /** 0.2.0 Y1: the rest of the long-press menu — Dupliquer · Sections · Renommer · Supprimer (null = Épingler only). */
    val agentMenu: AgentMenuActions? = null,
    /** A group of agents (null = « Créer un groupe »). */
    val onOpenGroup: (String?) -> Unit = {},
    /** 0.2.5 item 9 (Paperclip): the team's goal and tickets in Équipe; null = none. */
    val team: TeamWorkUi? = null,
    /** F5 (AUDIT A P1 #27): « Restaurer » an archived agent (null = no button). */
    val onRestoreAgent: ((String) -> Unit)? = null,
)

fun AgentGlyph.icon(): ImageVector = when (this) {
    AgentGlyph.BOT -> OutlawIcons.Bot
    AgentGlyph.HAMMER -> OutlawIcons.Hammer
    AgentGlyph.FLASK -> OutlawIcons.Flask
    AgentGlyph.EYE -> OutlawIcons.Eye
    AgentGlyph.MAIL -> OutlawIcons.Mail
    AgentGlyph.BRAIN -> OutlawIcons.Brain
    AgentGlyph.SHIELD -> OutlawIcons.Shield
    AgentGlyph.TERMINAL -> OutlawIcons.Terminal
    AgentGlyph.BINARY -> OutlawIcons.Binary
}

/** The avatar gradient of a hue: the light and the deep end of the same iOS system colour (white glyph on both). */
fun AgentHue.gradient(dark: Boolean): List<Color> = when (this) {
    AgentHue.INDIGO -> listOf(Color(0xFF7D7AFF), IosTileColors.indigo(dark))
    AgentHue.BLUE -> listOf(Color(0xFF5AC8FA), IosTileColors.blue(dark))
    AgentHue.TEAL -> listOf(Color(0xFF7FE0EE), Color(0xFF1C9DB4))
    AgentHue.EMERALD -> listOf(Color(0xFF5BE3A7), Color(0xFF13885E))
    AgentHue.AMBER -> listOf(Color(0xFFFFD27A), Color(0xFFE08A00))
    AgentHue.CORAL -> listOf(Color(0xFFFF9C8A), Color(0xFFE5483B))
    AgentHue.PINK -> listOf(Color(0xFFFF8FB1), Color(0xFFE02A62))
    AgentHue.GRAPHITE -> listOf(Color(0xFF9A9AA2), Color(0xFF4A4A52))
    AgentHue.VIOLET -> listOf(Color(0xFFB794F6), Color(0xFF6D28D9))
    AgentHue.SKY -> listOf(Color(0xFF7DD3FC), Color(0xFF0369A1))
}

/**
 * 2.2.0-beta2: the colour an agent's chat uses for the person's bubble — the deep end of the agent's own tint (the colour
 * Guest chose over its mascot or shape), or null when it has none (the chat then uses the theme accent).
 */
fun agentShellColour(agent: PersonalAgent, dark: Boolean): Color? =
    agent.tint?.let { t -> runCatching { AgentHue.valueOf(t) }.getOrNull() }?.bubbleBase(dark)

/**
 * The colour a hue gives the person's bubble before the AA darkening: its deep end, except AMBER (critic R4 N3). Its
 * deep end #E08A00 darkens to a mustard brown at 4.8:1 whatever the method (« bulle jaune peu lisible », Guest), so the
 * bubble uses a hand-picked deep amber-orange instead, #B45309 (5.0:1 with white, chosen by eye on the hue strip).
 */
fun AgentHue.bubbleBase(dark: Boolean): Color = when (this) {
    AgentHue.AMBER -> AMBER_BUBBLE
    else -> gradient(dark).last()
}

internal val AMBER_BUBBLE = Color(0xFFB45309)

fun glyphOf(agent: PersonalAgent): AgentGlyph = runCatching { AgentGlyph.valueOf(agent.glyph) }.getOrDefault(AgentGlyph.BOT)
fun hueOf(agent: PersonalAgent): AgentHue = runCatching { AgentHue.valueOf(agent.hue) }.getOrDefault(AgentHue.INDIGO)

/** A round gradient avatar with the agent's outlined glyph; [running] adds the green « working » dot. */
@Composable
fun AgentAvatar(glyph: AgentGlyph, hue: AgentHue, size: Dp, modifier: Modifier = Modifier, running: Boolean = false) {
    val c = OutlawTheme.colors
    Box(modifier.size(size)) {
        Box(
            // Design loop r3 (judge r0 + r1: « ronds en dégradé », Grok Bot's flat avatars): one flat colour, the agent's own.
            Modifier.size(size).clip(CircleShape).background(hue.bubbleBase(c.isDark)),
            contentAlignment = Alignment.Center,
        ) { Icon(glyph.icon(), contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.48f)) }
        if (running) {
            val dot = size * 0.30f
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .offset(x = 1.dp, y = 1.dp)
                    .size(dot)
                    .clip(CircleShape)
                    .background(IosColors.groupedCell(c))
                    .padding(2.5.dp)
                    .clip(CircleShape)
                    .background(com.jarves.mh.ui.theme.Spatial.accent(c.isDark)),
            )
        }
    }
}

/** Design loop r13: a glyph disc's share of its avatar box — the clay faces' ink (≈ 43 of 52 dp). */
const val AGENT_DISC_OPTICAL: Float = 0.82f

/**
 * An agent's avatar (2.0.0-beta2): its clay mascot when it has one (alive: breathing, eyes, blinks; a « working » bob
 * while a task of it runs), else the gradient avatar with its glyph (custom agents made without a mascot).
 */
@Composable
fun AgentAvatar(agent: PersonalAgent, size: Dp, modifier: Modifier = Modifier, running: Boolean = false, state: com.jarves.mh.ui.agents.AgentMotion.State? = null, blinks: Boolean = state != null) {
    val look = AgentLook.of(agent)
    val mascot = look.mascot
    when {
        // OUTLAW 0.2.2 B2: a full-colour emoji avatar (never tinted), everywhere the agent shows.
        // OUTLAW 0.2.2 B3: a photo avatar, in a circle.
        look.photo != null -> PhotoAvatar(look.photo, size, modifier, running, contentDescription = agent.name)
        look.emoji != null -> EmojiAvatar(look.emoji, size, modifier, running, contentDescription = agent.name)
        // 2.2: a shape-and-face avatar (« Changer l’avatar »), with its outfit; alive (blink, face per state) when [state] is given.
        look.face != null -> Box(modifier.size(size)) {
            if (state != null) com.jarves.mh.ui.agents.AnimatedFlatAvatar(look.face, size, state, outfit = look.outfit, contentDescription = agent.name, blinks = blinks)
            else com.jarves.mh.ui.agents.FlatAvatar(look.face, size, outfit = look.outfit, contentDescription = agent.name)
            if (running) RunningDot(size * 0.26f, Modifier.align(Alignment.BottomEnd))
        }
        mascot != null && look.tint == null -> MascotAvatar(mascot, size, modifier, running, mood = state?.let { com.jarves.mh.ui.agents.AgentMotion.moodFor(it) }, outfit = look.outfit, blinkWhenReduced = false)
        // 2.0.0-beta2 agents B: a recoloured mascot or a simple clay shape (creator's colour and shape rows).
        mascot != null || look.shape != null || look.retro -> Box(modifier.size(size)) {
            AgentLookFigure(look, size)
            if (running) RunningDot(size * 0.26f, Modifier.align(Alignment.BottomEnd))
        }
        // Design loop r13 (judges r12 + r12b, agent_list: glyph discs 52 dp from x 16 beside faces whose ink is ≈ 43 dp from x 23):
        // the disc is drawn at the faces' ink size, centred in the same box, so one column of avatars has one size and one edge.
        else -> Box(modifier.size(size), contentAlignment = androidx.compose.ui.Alignment.Center) {
            AgentAvatar(glyphOf(agent), hueOf(agent), size * AGENT_DISC_OPTICAL, Modifier, running)
        }
    }
}

@Composable
internal fun RunningDot(dot: Dp, modifier: Modifier) {
    val c = OutlawTheme.colors
    // Design loop r1 (judge r0: the green « en ligne » dot was off palette): the working dot is the app's one blue.
    Box(modifier.size(dot).clip(CircleShape).background(IosColors.groupedCell(c)).padding(2.dp).clip(CircleShape).background(com.jarves.mh.ui.theme.Spatial.accent(c.isDark)))
}

/** A mascot as an avatar: the mascot itself (no disc), and the green « working » dot while it runs. */
@Composable
fun MascotAvatar(
    mascot: AgentMascot,
    size: Dp,
    modifier: Modifier = Modifier,
    running: Boolean = false,
    mood: MascotMood? = null,
    outfit: com.jarves.mh.outlaw.agents.AgentOutfit = com.jarves.mh.outlaw.agents.AgentOutfit(),
    blinkWhenReduced: Boolean = true,
) {
    val c = OutlawTheme.colors
    Box(modifier.size(size)) {
        Mascot(mascot, size, mood = mood ?: if (running) MascotMood.WORKING else MascotMood.IDLE, contentDescription = mascot.displayName, outfit = outfit, blinkWhenReduced = blinkWhenReduced)
        if (running) {
            val dot = size * 0.26f
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(dot)
                    .clip(CircleShape)
                    .background(IosColors.groupedCell(c))
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(com.jarves.mh.ui.theme.Spatial.accent(c.isDark)),
            )
        }
    }
}

/** 0.2.3: which part of the Agents space the next opening shows (the drawer's « Tâches » asks for [AgentsTab.TASKS]). */
object MyAgentsEntry {
    var request by androidx.compose.runtime.mutableStateOf<AgentsTab?>(null)
    /** The asked tab, once; null when nothing was asked. */
    fun consume(): AgentsTab? = request.also { request = null }
}

/**
 * The Agents space (2.0, Guest 2026-10-24: « Agents » in the drawer, named agents with an avatar and their own memory,
 * running in the background, action cards, bottom bar Chat / Tâches / Créer): large titles, inset-grouped lists, the
 * floating Liquid Glass tab bar.
 */
@Composable
fun MyAgentsScreen(ui: MyAgentsUi, actions: MyAgentsActions, modifier: Modifier = Modifier) {
    androidx.activity.compose.BackHandler(onBack = actions.onBack)
    // 0.2.3 (Guest 12:14, x-refs/guest-1214/1): no bottom bar Chat / Tâches any more. The tasks open from the ☰ drawer
    // (« Tâches », [MyAgentsEntry]); the list's own « + » creates an agent.
    val bar: @Composable () -> Unit = {}
    val reduced = LocalReducedMotion.current
    MascotGazeHost {
    AnimatedContent(
        targetState = ui.tab,
        transitionSpec = { fadeIn(if (reduced) OutlawSprings.crossfadeReduced() else OutlawSprings.fade()) togetherWith fadeOut(if (reduced) OutlawSprings.crossfadeReduced() else OutlawSprings.fade()) },
        label = "agents-tab",
        modifier = modifier.testTag(MY_AGENTS_TAG),
    ) { tab ->
        when (tab) {
            // 2.2 (Guest 09:50Z / 09:56Z): the flat list (Manus structure, Grok strip) and the full-screen creator.
            AgentsTab.CHAT -> AgentsListTab(ui, actions, bar)
            AgentsTab.TASKS -> AgentsTasksTab(ui, actions, bar)
            // 0.2.3 (Guest 6:58 AM, Clawboo): the team — who leads, who works, who waits on the person.
            AgentsTab.TEAM -> TeamScreen(
                TeamBoard.of(ui.rows),
                onBack = { actions.onTab(AgentsTab.CHAT) },
                onOpenAgent = actions.onDiscuss,
                onOpenRoom = { actions.onOpenGroup(ui.groups.firstOrNull()?.group?.id) },
                work = actions.team,
            )
            AgentsTab.CREATE -> {
                val create = actions.onCreateAgent
                val hatch = actions.onHatch
                // 0.2.0 EC1: the guided conversation first; « Tout régler moi-même » opens the full form.
                var manual by rememberSaveable { mutableStateOf(false) }
                if (hatch != null && !manual) {
                    val all = ui.rows.map { it.agent }
                    HatchScreen(
                        taken = all.map { it.name }.toSet(),
                        takenFaces = all.mapNotNull { it.faceLook },
                        onCancel = { actions.onTab(AgentsTab.CHAT) },
                        onManual = { manual = true },
                        onCreate = hatch,
                    )
                } else if (create != null) AgentCreateScreen(ui.engines, onCancel = { manual = false; actions.onTab(AgentsTab.CHAT) }, onCreate = create)
                else AgentsCreateTab(actions, bar)
            }
        }
    }
    }
}

@Composable
internal fun BackLink(onBack: () -> Unit) = com.jarves.mh.ui.engines.RoundBackButton(stringResource(R.string.v2_agents_back), onBack = onBack)

@Composable
internal fun AgentsEmptyState(onCreate: () -> Unit) {
    val c = OutlawTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.width(170.dp).height(80.dp)) {
            Mascot(AgentMascot.MARINER, 58.dp, Modifier.align(Alignment.CenterStart).graphicsLayer { rotationZ = -8f })
            Mascot(AgentMascot.JULES, 74.dp, Modifier.align(Alignment.Center))
            Mascot(AgentMascot.OPAL, 58.dp, Modifier.align(Alignment.CenterEnd).graphicsLayer { rotationZ = 8f })
        }
        Spacer(Modifier.height(22.dp))
        Text(stringResource(R.string.v2_agents_empty_title), style = IosType.title2, color = c.textPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.height(22.dp))
        PrimaryButton(stringResource(R.string.v2_agents_create_first), onCreate, Modifier.widthIn(min = 220.dp))
    }
}

@Composable
private fun AgentsTasksTab(ui: MyAgentsUi, actions: MyAgentsActions, bar: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    LargeTitleScaffold(
        title = stringResource(R.string.v2_agents_tab_tasks),
        grouped = true,
        navigation = { BackLink(actions.onBack) },
        bottomBar = bar,
    ) {
        val running = ui.tasks.filter { it.running }
        val done = ui.tasks.filterNot { it.running }
        if (ui.tasks.isEmpty()) {
            item(key = "none") {
                Text(
                    stringResource(R.string.v2_agents_no_task),
                    style = IosType.callout,
                    color = c.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
                )
            }
        }
        if (running.isNotEmpty()) item(key = "running") {
            InsetGroupedSection(header = stringResource(R.string.v2_agents_running_header)) { TaskRows(running, actions) }
        }
        if (done.isNotEmpty()) item(key = "done") {
            InsetGroupedSection(header = stringResource(R.string.v2_agents_done_header)) { TaskRows(done, actions) }
        }
    }
}

@Composable
private fun TaskRows(rows: List<AgentTaskRowUi>, actions: MyAgentsActions) {
    val c = OutlawTheme.colors
    rows.forEachIndexed { i, t ->
        InsetGroupedRow(
            title = t.title,
            value = t.agent.name + com.jarves.mh.ui.design.joinSeparator() + t.whenLabel,
            leading = { AgentAvatar(t.agent, 32.dp) },
            trailing = {
                Box(Modifier.size(8.dp).clip(CircleShape).background(if (t.running) IosTileColors.green(c.isDark) else c.textTertiary.copy(alpha = 0.5f)))
            },
            chevron = true,
            divider = i < rows.lastIndex,
            onClick = { actions.onOpenTask(t.projectId, t.chatId) },
        )
    }
}

/**
 * 2.0.0-beta2: the six mascots and the job each one does by default (Guest's « Utilise ces mascotte »): the three
 * first templates (Relecteur, Testeur, Veilleur) plus Chercheur, Designer and Docs. The seeded agents and the
 * creator's « Partir de » use the same table.
 */
data class MascotSpec(val mascot: AgentMascot, val specialtyRes: Int, val roleRes: Int, val glyph: AgentGlyph, val hue: AgentHue)

val MASCOT_SPECS: List<MascotSpec> = listOf(
    MascotSpec(AgentMascot.JULES, R.string.v2_agent_tpl_review_name, R.string.v2_agent_tpl_review_role, AgentGlyph.EYE, AgentHue.BLUE),
    MascotSpec(AgentMascot.MARINER, R.string.v2b2_agent_tpl_research_name, R.string.v2b2_agent_tpl_research_role, AgentGlyph.BRAIN, AgentHue.CORAL),
    MascotSpec(AgentMascot.ASTRA, R.string.v2_agent_tpl_tests_name, R.string.v2_agent_tpl_tests_role, AgentGlyph.FLASK, AgentHue.EMERALD),
    MascotSpec(AgentMascot.OPAL, R.string.v2_agent_tpl_watch_name, R.string.v2_agent_tpl_watch_role, AgentGlyph.SHIELD, AgentHue.AMBER),
    MascotSpec(AgentMascot.STITCH, R.string.v2b2_agent_tpl_design_name, R.string.v2b2_agent_tpl_design_role, AgentGlyph.BOT, AgentHue.INDIGO),
    MascotSpec(AgentMascot.WHISK, R.string.v2b2_agent_tpl_docs_name, R.string.v2b2_agent_tpl_docs_role, AgentGlyph.MAIL, AgentHue.TEAL),
)

/**
 * B4.3 (Guest 2026-10-29 « un bot de rétro ingénierie connecté aux vrais outils et aux meilleurs repos »): the ready-made
 * agents without a mascot (a glyph avatar), seeded with the six through the same table ([PersonalAgentStore.seedDefaults]),
 * each with its Cerveau pinned. Rétro-ingénierie: the retro-ingenierie-autorisee pack, so its page lists that pack's
 * tools (radare2, apktool, androguard, capa, YARA…) and repos (jadx, Apktool, capa-rules, OWASP MASTG…). Defensive only.
 */
data class ReadyMadeSpec(val key: String, val nameRes: Int, val roleRes: Int, val glyph: AgentGlyph, val hue: AgentHue, val brain: String)

val READY_MADE_SPECS: List<ReadyMadeSpec> = listOf(
    ReadyMadeSpec("RETRO", R.string.f43_agent_retro_name, R.string.f43_agent_retro_role, AgentGlyph.BINARY, AgentHue.GRAPHITE, "retro-ingenierie-autorisee"),
)

const val MASCOT_PICKER_TAG = "v2b2-mascot-picker"

@Composable
private fun AgentsCreateTab(actions: MyAgentsActions, bar: @Composable () -> Unit) {
    val c = OutlawTheme.colors
    var name by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf("") }
    var title by rememberSaveable { mutableStateOf("") }
    var mascotName by rememberSaveable { mutableStateOf<String?>(AgentMascot.JULES.name) }
    var shapeName by rememberSaveable { mutableStateOf<String?>(null) }
    var tintName by rememberSaveable { mutableStateOf<String?>(null) }
    val look = AgentLook(AgentMascot.of(mascotName), com.jarves.mh.outlaw.agents.AgentShape.of(shapeName), tintName?.let { t -> AgentHue.entries.firstOrNull { it.name == t } })
    val setLook: (AgentLook) -> Unit = { l -> mascotName = l.mascot?.name; shapeName = l.shape?.name; tintName = l.tint?.name }
    val tplNames = MASCOT_SPECS.map { stringResource(it.specialtyRes) }
    val tplRoles = MASCOT_SPECS.map { stringResource(it.roleRes) }
    LargeTitleScaffold(
        title = stringResource(R.string.v2_agents_create_title),
        grouped = true,
        navigation = { BackLink(actions.onBack) },
        bottomBar = bar,
    ) {
        item(key = "preview") {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.size(96.dp), contentAlignment = Alignment.Center) { AgentLookFigure(look, 96.dp) }
                Spacer(Modifier.height(10.dp))
                Text(name.ifBlank { stringResource(R.string.v2_agent_name_hint) }, style = IosType.title3, color = if (name.isBlank()) c.textTertiary else c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (title.isNotBlank()) Text(title, style = IosType.footnote, color = c.textSecondary, maxLines = 1)
            }
        }
        item(key = "templates") {
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Text(stringResource(R.string.ab2_create_suggestions), style = IosType.footnote, color = c.textSecondary, modifier = Modifier.padding(start = IosMetrics.layoutMargin + 16.dp, bottom = 6.dp))
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = IosMetrics.layoutMargin),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    MASCOT_SPECS.forEachIndexed { i, t ->
                        Column(
                            Modifier
                                .width(150.dp)
                                .clip(ContinuousCornerShape(IosMetrics.groupedRadius))
                                .background(IosColors.groupedCell(c))
                                .clickable(role = Role.Button) { name = t.mascot.displayName; role = tplRoles[i]; title = tplNames[i]; setLook(AgentLook(t.mascot, null, null)) }
                                .padding(12.dp),
                        ) {
                            Mascot(t.mascot, 40.dp, animate = false, seed = i)
                            Spacer(Modifier.height(8.dp))
                            Text(t.mascot.displayName, style = IosType.headline, color = c.textPrimary, maxLines = 1)
                            Text(tplNames[i], style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary, maxLines = 1)
                            Spacer(Modifier.height(4.dp))
                            Text(tplRoles[i], style = IosType.footnote, color = c.textSecondary, maxLines = 3, minLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        item(key = "form") {
            InsetGroupedSection(header = stringResource(R.string.v2_agents_identity)) {
                FieldRow(stringResource(R.string.v2_agent_name_label), name, stringResource(R.string.v2_agent_name_hint), singleLine = true) { name = it.take(40) }
                Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
                FieldRow(stringResource(R.string.ab2_title_label), title, stringResource(R.string.ab2_title_hint), singleLine = true) { title = it.take(24) }
                Box(Modifier.padding(start = 16.dp).fillMaxWidth().height(0.5.dp).background(c.border))
                FieldRow(stringResource(R.string.v2_agent_role_label), role, stringResource(R.string.v2_agent_role_hint), singleLine = false) { role = it.take(600) }
            }
        }
        item(key = "mascot") {
            InsetGroupedSection(header = stringResource(R.string.ab2_look_header)) { AgentLookPicker(look, setLook) }
        }
        item(key = "create") {
            PrimaryButton(
                stringResource(R.string.v2_agents_create_button),
                onClick = {
                    if (name.isNotBlank()) {
                        val l = look
                        val withLook = actions.onCreateLook
                        if (withLook != null) withLook(name, role, title, l)
                        else actions.onCreate(name, role, AgentGlyph.BOT, l.tint ?: MASCOT_SPECS.firstOrNull { it.mascot == l.mascot }?.hue ?: AgentHue.INDIGO, l.mascot)
                        name = ""; role = ""; title = ""
                    }
                },
                enabled = name.isNotBlank(),
                modifier = Modifier.padding(horizontal = IosMetrics.layoutMargin, vertical = 12.dp).fillMaxWidth().testTag(AGENT_CREATE_TAG),
            )
        }
    }
}

@Composable
private fun FieldRow(label: String, value: String, hint: String, singleLine: Boolean, onChange: (String) -> Unit) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(label, style = IosType.footnote, color = c.textSecondary)
        Spacer(Modifier.height(2.dp))
        Box {
            if (value.isEmpty()) Text(hint, style = IosType.body, color = c.textTertiary, maxLines = if (singleLine) 1 else 3)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = singleLine,
                minLines = if (singleLine) 1 else 3,
                textStyle = IosType.body.copy(color = c.textPrimary),
                cursorBrush = SolidColor(c.textPrimary),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** One agent's page: who it is, its memory (plain text, editable), its tasks, and « give it a task » at the bottom. */
const val AGENT_PAGE_MORE_TAG = "v022g-agent-page-more"
const val AGENT_PAGE_DELETE_TAG = "f22-agent-page-delete"
const val AGENT_PAGE_DELETE_CONFIRM_TAG = "f22-agent-page-delete-confirm"

data class AgentDetailUi(
    val agent: PersonalAgent,
    val memory: String,
    val tasks: List<AgentTaskRowUi>,
    val running: Boolean,
    /** 2.0.0-beta2 agents B: its routines (scheduled tasks), read from the app's schedules. */
    val routines: List<AgentRoutineUi> = emptyList(),
    /** 0.2.0 D4: the connectors it can use (shown on its Permissions tab). */
    val connectors: List<AgentConnectorUi> = emptyList(),
    /** 0.2.0 T1: its goals and what it follows (the « Objectifs » tab shows only when there are some). */
    val goals: List<com.jarves.mh.outlaw.agents.AgentGoal> = emptyList(),
    /** 0.2.0 AD2–AD4: its Bibliothèque, its last memory tidy, the facts all agents share (null = not shown). */
    val library: List<com.jarves.mh.outlaw.agents.LibraryItem> = emptyList(),
    val tidy: Pair<Long, Int>? = null,
    val facts: com.jarves.mh.outlaw.agents.SharedFacts.Facts? = null,
)

class AgentDetailActions(
    val onBack: () -> Unit = {},
    /** F5 (AUDIT A P1 #10): null = the task left; else why it did not (shown under the field, the text kept). */
    val onRun: (String) -> String? = { null },
    val onSaveMemory: (String) -> Unit = {},
    /** Gauntlet R3 (code S3): the agent's Mémoire read at the moment of « Oublier » (null: the page's copy). */
    val readMemory: (() -> String)? = null,
    /** 0.2.0 A6: « Âme » saved from the Mémoire tab (its personality; the next brief carries it). */
    val onSavePersonality: (String) -> Unit = {},
    val onDelete: () -> Unit = {},
    val onOpenTask: (projectId: String, chatId: String) -> Unit = { _, _ -> },
    /** 2.0.0-beta2 agents B: the ⋯ button opens the agent's settings (null = no button). */
    val onSettings: (() -> Unit)? = null,
    /** Its routines: add (null = no scheduler here: with no routine the section is not shown), Actif, Tester, Supprimer. */
    val routineActions: AgentRoutineActions = AgentRoutineActions(),
    /** 0.2.0 D3: the running task's « Arrêter » — the chat's own stop (null = no button). */
    val onStop: (() -> Unit)? = null,
    /** 0.2.0 Z5: « Partager l’agent » (a file with its look, role and never-list — never a secret; null = no row). */
    val onShare: (() -> Unit)? = null,
    /** 0.2.0 AD3/AD4: the shared first name; pin / open a Bibliothèque item. */
    val onFirstName: (String) -> Unit = {},
    val onLibraryPin: (com.jarves.mh.outlaw.agents.LibraryItem, Boolean) -> Unit = { _, _ -> },
    val onLibraryOpen: (com.jarves.mh.outlaw.agents.LibraryItem) -> Unit = {},
    /** 0.2.0 T1: the person ticks a goal done (or not). */
    val onGoalDone: (com.jarves.mh.outlaw.agents.AgentGoal, Boolean) -> Unit = { _, _ -> },
)

/** 0.2.0 Z5: the agent page's « Partager l’agent » row. */
const val AGENT_SHARE_TAG = "v020-agent-share"

@Composable
fun AgentDetailScreen(ui: AgentDetailUi, actions: AgentDetailActions, modifier: Modifier = Modifier, brain: AgentBrainRows? = null, initialTab: AgentPageTab = AgentPageTab.ACTIVITY, initialPage: AgentTab025? = null) {
    val c = OutlawTheme.colors
    androidx.activity.compose.BackHandler(onBack = actions.onBack)
    // F5 (AUDIT A P2 #47) / v25: the Mémoire is edited in its own sheet (AgentMemoryCard), which keeps an edit across a rotation.
    var task by rememberSaveable(ui.agent.id) { mutableStateOf("") }
    var taskError by rememberSaveable(ui.agent.id) { mutableStateOf<String?>(null) }
    var newRoutine by rememberSaveable(ui.agent.id) { mutableStateOf(false) }
    var confirmDelete by rememberSaveable(ui.agent.id) { mutableStateOf(false) }
    var dropCopies by rememberSaveable(ui.agent.id) { mutableStateOf(false) }
    // 0.2.0 D2-D4: the open tab, « Arrêté par toi » after a stop from here, and the connector whose access is being removed.
    // 0.2.5 item 4 (Bluey): the five tabs; an old tab asked by a caller lands on the one that now holds it.
    var page by rememberSaveable(ui.agent.id) {
        mutableStateOf(initialPage ?: when (initialTab) {
            AgentPageTab.ACTIVITY, AgentPageTab.GOALS -> AgentTab025.ACTIVITY
            AgentPageTab.PERMISSIONS -> AgentTab025.APPROVALS
            AgentPageTab.SCHEDULED -> AgentTab025.SCHEDULED
            AgentPageTab.MEMORY -> AgentTab025.IDENTITY
        })
    }
    var identityEditor by rememberSaveable(ui.agent.id) { mutableStateOf<IdentityEditor?>(null) }
    var browserOpen by rememberSaveable(ui.agent.id) { mutableStateOf(false) }
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val approvals = remember(ui.agent.id, page, ui.tasks) {
        if (page != AgentTab025.APPROVALS) emptyList() else AgentPage025.approvals(appContext.filesDir, ui.tasks.map { it.projectId })
    }
    var stoppedByYou by remember(ui.agent.id) { mutableStateOf(false) }
    var removeAsk by remember(ui.agent.id) { mutableStateOf<AgentConnectorUi?>(null) }
    var composerPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // 2.0.0-beta2: the mascot glances down at the task list when a new task of it appears there.
    val gaze = remember { com.jarves.mh.ui.agents.MascotGaze() }
    val seen = remember(ui.agent.id) { intArrayOf(ui.tasks.size) }
    val conf = androidx.compose.ui.platform.LocalConfiguration.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    androidx.compose.runtime.LaunchedEffect(ui.tasks.size) {
        if (ui.tasks.size > seen[0]) with(density) { gaze.glance(androidx.compose.ui.geometry.Offset(conf.screenWidthDp.dp.toPx() / 2f, conf.screenHeightDp.dp.toPx() * 0.7f)) }
        seen[0] = ui.tasks.size
    }
    MascotGazeHost(gaze = gaze) {
    LargeTitleScaffold(
        // 0.2.5 (Bluey): no title in the bar — ✕ on the start side, ⋯ and share on the end side; the name sits under the avatar.
        title = "",
        grouped = true,
        largeTitle = false,
        navigation = { AgentPage025RoundButton(OutlawIcons.Close, stringResource(R.string.v025_page_close), P25_CLOSE_TAG, actions.onBack) },
        actions = {
            // OUTLAW 0.2.2 (x-refs/a-agents/sesame-profile-01.jpg): « Modifier », then ⋯ with « Partager » and « Supprimer
            // l’agent » (danger) — deleting is never the page's main content.
            var more by remember { mutableStateOf(false) }
            Box {
                androidx.compose.material3.IconButton(onClick = { more = true }, modifier = Modifier.requiredSize(48.dp).testTag(AGENT_PAGE_MORE_TAG)) {
                    Icon(OutlawIcons.MoreHorizontal, stringResource(R.string.v022g_more), tint = c.textPrimary)
                }
                androidx.compose.material3.DropdownMenu(expanded = more, onDismissRequest = { more = false }, containerColor = c.surface) {
                    actions.onShare?.let { share ->
                        androidx.compose.material3.DropdownMenuItem(
                            text = { Text(stringResource(R.string.v020_share_agent), style = IosType.body, color = c.textPrimary) },
                            onClick = { more = false; share() },
                            modifier = Modifier.testTag(AGENT_SHARE_TAG),
                        )
                    }
                    androidx.compose.material3.DropdownMenuItem(
                        text = { Text(stringResource(R.string.v2_agent_delete), style = IosType.body, color = c.danger) },
                        onClick = { more = false; confirmDelete = true },
                        modifier = Modifier.testTag(AGENT_PAGE_DELETE_TAG),
                    )
                }
            }
            actions.onShare?.let { share -> AgentPage025RoundButton(OutlawIcons.Share, stringResource(R.string.v025_page_share), P25_SHARE_TAG, share) }
        },
        bottomBar = {
            Column(Modifier.onSizeChanged { composerPx = it.height }) {
                taskError?.let { why ->
                    Text(
                        why,
                        style = IosType.footnote,
                        color = c.danger,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }.testTag(AGENT_TASK_ERROR_TAG),
                    )
                }
                AgentTaskComposer(task, stringResource(R.string.v2_agent_task_hint, ui.agent.name), onChange = { task = it; taskError = null }) {
                    if (task.isNotBlank()) {
                        val why = actions.onRun(task)
                        if (why == null) task = "" else taskError = why
                    }
                }
            }
        },
        modifier = modifier.testTag(AGENT_DETAIL_TAG),
    ) {
        // 0.2.5 item 4 (Bluey): round avatar with its pencil, the name, « en ligne »; then the pill of five icon tabs.
        item(key = "id") { AgentPage025Header(ui.agent, ui.running, onClose = actions.onBack, onShare = actions.onShare, onEdit = actions.onSettings, buttons = false) }
        item(key = "tabs") { AgentPage025Tabs(page) { page = it } }
        when (page) {
            AgentTab025.ACTIVITY -> {
                item(key = "activity") {
                    val lines = remember(ui.tasks) { AgentActivity.lines(ui.tasks) }
                    // threebot m-bot.webp: the agent and its subagents, a state dot each.
                    AgentLineage025(ui.agent, ui.running)
                    // The running task shows once: as the card with its ■ below when it can be stopped from here.
                    val stoppable = ui.running && actions.onStop != null
                    AgentActivity025(if (stoppable) lines.filterNot { it.running } else lines, onOpen = actions.onOpenTask)
                    // The running task's stop stays one tap away (the chat's own stop).
                    if (ui.running && actions.onStop != null) AgentActivitySection(
                        lines.filter { it.running },
                        stoppedByYou = stoppedByYou && !ui.running,
                        onStop = actions.onStop?.let { stop -> { stop(); stoppedByYou = true } },
                        onOpen = actions.onOpenTask,
                        agent = ui.agent,
                    )
                }
                // 0.2.0 T1/T2 « Objectifs » and L1 receipts now live under Activité.
                if (ui.goals.isNotEmpty()) item(key = "goals") {
                    AgentGoalsSection(ui.goals, onDone = actions.onGoalDone, onAdvance = { g -> actions.onRun(com.jarves.mh.outlaw.agents.AgentGoalStore.planPrompt(g)) })
                }
                item(key = "purchases") { AgentPurchasesSection(ui.agent.id) }
            }
            AgentTab025.APPROVALS -> {
                item(key = "approvals") { AgentApprovals025(approvals) }
                // What it may use (connectors, « jamais »), its budget and its mailbox: the standing side of its approvals.
                item(key = "permissions") { AgentPermissionsSection(ui.connectors, never = ui.agent.never) { k -> removeAsk = k } }
                item(key = "budget") { AgentBudgetSection(ui.agent.id) }
                // 0.2.5 ROOT STEER 1: its own daily AI budget (checked before each call; paused past it, « continuer ? »).
                item(key = "day-budget") { AgentDayBudgetSection(ui.agent.id) }
                item(key = "mailbox") { com.jarves.mh.ui.connect.AgentMailboxSection(ui.agent.id, agentName = ui.agent.name) }
            }
            AgentTab025.COMPUTER -> {
                item(key = "computer") { AgentComputer025(ui.agent, onOpenBrowser = { browserOpen = true }) }
                // 0.2.5 item 10a (Omarchy): the agent's scope — its project folder and the sites it may reach.
                item(key = "scope") {
                    val pid = latestProjectOf(ui.agent)
                    AgentScopeSection(pid, pid?.let { p -> runCatching { com.jarves.mh.ui.UxLive.projectRoot(p)?.name }.getOrNull() })
                    // 0.2.6 item 1: its own copy of that project (compare, merge on a yes).
                    AgentCopySection(ui.agent, pid)
                }
            }
            AgentTab025.SCHEDULED -> item(key = "routines") {
                AgentScheduled025(ui.routines, actions = actions.routineActions, onNew = actions.routineActions.onAdd?.let { { newRoutine = true } })
            }
            AgentTab025.IDENTITY -> {
                item(key = "identity") {
                    AgentIdentity025(
                        ui.agent,
                        onModify = { actions.onSettings?.invoke() },
                        onOpenSoul = { identityEditor = IdentityEditor.SOUL },
                        onOpenMemory = { identityEditor = IdentityEditor.MEMORY },
                    )
                }
                // The full soul / memory views (Liste / Graphe, « Oublier »), the Cerveau and the memory extras, under the cards.
                item(key = "memory") {
                    AgentIdentityTab(ui.agent.id, ui.agent.name, ui.agent.personality, ui.memory, actions.onSavePersonality, actions.onSaveMemory, readMemory = actions.readMemory ?: { ui.memory }, openEditor = identityEditor, onEditorClosed = { identityEditor = null }, showSoul = false)
                }
                if (brain != null) item(key = "brain") { AgentBrainSection(brain) }
                item(key = "memory-extras") {
                    AgentMemoryExtras(
                        ui.agent.id, ui.memory, actions.onSaveMemory, ui.library,
                        onPin = actions.onLibraryPin, onOpenItem = actions.onLibraryOpen, tidy = ui.tidy, facts = ui.facts, onFirstName = actions.onFirstName,
                    )
                }
            }
        }
        // v25: the list ends above the floating « Une tâche pour … » bar (its measured height), never under it.
        item(key = "composer-clearance") { Spacer(Modifier.height(with(density) { composerPx.toDp() })) }
    }
    // The one Supprimer (it was also in the chat header's mascot menu): it archives the agent, after this confirmation.
    if (confirmDelete) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmDelete = false },
            modifier = Modifier.padding(horizontal = 24.dp).widthIn(max = 420.dp),
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
            icon = { Icon(OutlawIcons.Archive, contentDescription = null, tint = c.textSecondary) },
            title = { Text(stringResource(R.string.f22h_delete_title, ui.agent.name), style = androidx.compose.material3.MaterialTheme.typography.titleMedium, color = c.textPrimary) },
            text = {
                // 0.2.6 item 1: an agent with a copy of a project — deleting it always asks about the copy (off = kept).
                val copies = remember(ui.agent.id) { AgentCopyHub.store?.of(ui.agent.id).orEmpty() }
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.f5_agent_delete_body), style = IosType.callout, color = c.textSecondary)
                    if (copies.isNotEmpty()) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.v026_copy_delete_too), style = IosType.callout, color = c.textPrimary, modifier = Modifier.weight(1f))
                        com.jarves.mh.ui.design.ios.OutlawSwitch(checked = dropCopies, onCheckedChange = { dropCopies = it }, modifier = Modifier.testTag(AGENT_COPY_DELETE_TAG))
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { confirmDelete = false; if (dropCopies) AgentCopyHub.removeAll(ui.agent.id); actions.onDelete() }, modifier = Modifier.testTag(AGENT_PAGE_DELETE_CONFIRM_TAG)) {
                    Text(stringResource(R.string.f22h_menu_delete), color = c.danger)
                }
            },
            dismissButton = { androidx.compose.material3.TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.f22c_cancel), color = c.textPrimary) } },
            containerColor = c.surface,
        )
    }
    // 0.2.5 item 4: « Ouvrir le navigateur ↗ » — the agent's browser full screen (« Prendre / Rendre la main », Stop).
    if (browserOpen) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { browserOpen = false },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            com.jarves.mh.ui.chat.LiveBrowserScreen(ui.agent.name, onBack = { browserOpen = false }, modifier = Modifier.fillMaxSize(), onStop = actions.onStop)
        }
    }
    // 0.2.0 D4: « Retirer l’accès » asks first, in the Connecteurs' own words (RemoveConfirmDialog).
    removeAsk?.let { k ->
        val run = k.remove
        if (run != null) com.jarves.mh.ui.connect.RemoveConfirmDialog(
            com.jarves.mh.ui.connect.RemoveAsk(k.name, com.jarves.mh.ui.connect.RemoveAsk.Kind.KEY, run),
            onConfirm = { removeAsk = null; run() },
            onCancel = { removeAsk = null },
        )
    }
    val add = actions.routineActions.onAdd
    if (newRoutine && add != null) {
        com.jarves.mh.ui.design.ios.OutlawSheet(onDismiss = { newRoutine = false }, mediumDetent = false) {
            AgentRoutineForm(
                onCreate = { n, i, h, m, r, d -> add(n, i, h, m, r, d).also { err -> if (err == null) newRoutine = false } },
                onCancel = { newRoutine = false },
                onCreateMail = actions.routineActions.onAddMail?.let { addMail ->
                    { n: String, i: String, h: Int, m: Int, r: com.jarves.mh.outlaw.run.ScheduleRepeat, d: Int, w: String -> addMail(n, i, h, m, r, d, w).also { err -> if (err == null) newRoutine = false } }
                },
            )
        }
    }
    }
}

const val AGENT_TASK_ERROR_TAG = "f5_agent_task_error"
const val AGENT_TASK_FIELD_TAG = "f5_agent_task_field"

@Composable
internal fun AgentTaskComposer(value: String, hint: String, onChange: (String) -> Unit, onSend: () -> Unit) {
    val c = OutlawTheme.colors
    Box(
        Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        com.jarves.mh.ui.glass.GlassSurface(
            kind = com.jarves.mh.ui.glass.GlassKind.TOP_CLUSTER,
            shape = ContinuousCornerShape(26.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 18.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // 0.2.6 polish: the field itself is the 48 dp target (it was a 21 dp line inside the pill) and says what it is for.
                Box(Modifier.weight(1f).padding(vertical = 2.dp), contentAlignment = Alignment.CenterStart) {
                    if (value.isEmpty()) Text(hint, style = IosType.body, color = c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicTextField(
                        value, onChange, textStyle = IosType.body.copy(color = c.textPrimary), cursorBrush = SolidColor(c.textPrimary), maxLines = 5,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics { contentDescription = hint }.testTag(AGENT_TASK_FIELD_TAG),
                        decorationBox = { inner -> Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { inner() } },
                    )
                }
                val enabled = value.isNotBlank()
                val send = stringResource(R.string.v2_agent_send)
                // F5 (AUDIT A P2 #48): a 48 dp target around the 40 dp disc.
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .clickable(enabled = enabled, role = Role.Button, onClickLabel = send, onClick = onSend),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(if (enabled) c.composerDisc() else c.textPrimary.copy(alpha = 0.12f)), // 0.2.2 0c: emerald, never a black button
                        contentAlignment = Alignment.Center,
                    ) { Icon(OutlawIcons.ArrowUp, contentDescription = send, tint = if (enabled) c.onSend else c.textTertiary, modifier = Modifier.size(20.dp)) }
                }
            }
        }
    }
}

