package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.outlaw.agents.Hatch
import com.jarves.mh.outlaw.agents.HatchAnswers
import com.jarves.mh.outlaw.agents.HatchProposal
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.obsidian.ObsidianFinesse
import com.jarves.mh.ui.theme.OutlawTheme

const val HATCH_SCREEN_TAG = "v020-hatch"
const val HATCH_CARD_TAG = "v020-hatch-card"
const val HATCH_CREATE_TAG = "v020-hatch-create"
const val HATCH_LATER_TAG = "v020-hatch-later"
const val HATCH_MANUAL_TAG = "v020-hatch-manual"
const val HATCH_NEVER_TAG = "v020-hatch-never"

/**
 * What creates an agent from a proposal, in the open app (null in previews): returns the new agent's id, or null when
 * nothing was created. Called only from a « Créer » tap — never automatically (Éclore EC1 / EC3).
 */
val LocalAgentCreator = staticCompositionLocalOf<((HatchProposal) -> String?)?> { null }

/** A proposal's look as an agent, for the avatar preview (never saved). */
internal fun HatchProposal.preview(): PersonalAgent = PersonalAgent(id = "hatch-preview", name = name, role = role, face = face.encode(), title = title, never = never)

/**
 * OUTLAW 0.2.0 EC1 « Éclore » : « + › Agent » is a short conversation — three questions in normal bubbles (what it is
 * for, what it must never do, which folders or tools), then the proposal card (name, avatar, never-list, rights) with
 * « Créer » and « Pas maintenant ». Nothing is created before « Créer »; « Tout régler moi-même » opens the full form.
 * No starter cards, no suggestion pills: the person types.
 */
@Composable
fun HatchScreen(
    taken: Set<String>,
    takenFaces: Collection<com.jarves.mh.outlaw.agents.AgentFace>,
    onCancel: () -> Unit,
    onManual: () -> Unit,
    onCreate: (HatchProposal) -> Unit,
    modifier: Modifier = Modifier,
    /** Previews and goldens: answers already given. */
    initialAnswers: List<String> = emptyList(),
) {
    val c = OutlawTheme.colors
    var answers by rememberSaveable { mutableStateOf(ArrayList(initialAnswers) as List<String>) }
    var draft by rememberSaveable { mutableStateOf("") }
    val questions = listOf(R.string.v020_hatch_q1, R.string.v020_hatch_q2, R.string.v020_hatch_q3)
    val done = answers.size >= Hatch.QUESTIONS
    val proposal = remember(answers, taken) {
        if (!done) null else Hatch.propose(HatchAnswers(answers[0], answers[1], answers[2]), taken, takenFaces)
    }
    val list = rememberLazyListState()
    LaunchedEffect(answers.size) { list.animateScrollToItem((answers.size * 2 + 2).coerceAtLeast(0)) }
    androidx.activity.compose.BackHandler(onBack = onCancel)
    Scaffold(
        containerColor = c.background,
        topBar = {
            Row(Modifier.fillMaxWidth().background(c.background).statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.padding(start = 4.dp)) { BackLink(onCancel) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onManual, modifier = Modifier.heightIn(min = 48.dp).testTag(HATCH_MANUAL_TAG)) {
                    Text(stringResource(R.string.v020_hatch_manual), style = IosType.subheadline, color = c.textSecondary)
                }
            }
        },
        bottomBar = {
            if (!done) {
                AgentTaskComposer(draft, stringResource(R.string.f22h_composer_hint), onChange = { draft = it }) {
                    if (draft.isNotBlank()) { answers = ArrayList(answers + draft.trim()); draft = "" }
                }
            }
        },
        modifier = modifier.testTag(HATCH_SCREEN_TAG),
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = pad.calculateTopPadding() + 8.dp, bottom = pad.calculateBottomPadding() + 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title") {
                Text(stringResource(R.string.v020_hatch_title), style = IosType.title2, color = c.textPrimary, modifier = Modifier.padding(horizontal = 4.dp).semantics { heading() })
            }
            for (i in 0 until minOf(answers.size + 1, Hatch.QUESTIONS)) {
                item(key = "q$i") { HatchBubble(stringResource(questions[i]), mine = false) }
                // 0.2.0 Z1: ready-made trades under the first question — only in this sheet (never on an empty chat).
                if (i == 0 && answers.isEmpty()) item(key = "trades") { HatchTrades { answers = ArrayList(listOf(it)) } }
                if (i < answers.size) item(key = "a$i") { HatchBubble(answers[i], mine = true) }
            }
            if (proposal != null) {
                item(key = "ready") { HatchBubble(stringResource(R.string.v020_hatch_ready), mine = false) }
                item(key = "card") {
                    HatchProposalCard(proposal, header = null, state = HatchCardState.PENDING, onCreate = { onCreate(proposal) }, onLater = onCancel)
                }
            }
        }
    }
}

@Composable
private fun HatchBubble(text: String, mine: Boolean) {
    val c = OutlawTheme.colors
    Box(Modifier.fillMaxWidth(), contentAlignment = if (mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Text(
            text,
            style = IosType.body,
            // The person's bubble: emerald with white text in light, dark text on the lighter dark-mode emerald (AA both ways).
            color = if (mine) (if (c.isDark) c.background else Color.White) else c.textPrimary,
            modifier = Modifier
                .widthIn(max = 280.dp)
                .clip(RoundedCornerShape(ObsidianFinesse.agentChatBubbleRadius))
                .background(if (mine) c.success else ObsidianFinesse.agentBubbleFill())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

enum class HatchCardState { PENDING, CREATED, DECLINED }

/**
 * The proposal card (EC1 summary, EC3 an agent's proposal): avatar 64 dp, name and tag, what it is for, « Ne fait jamais »
 * and its lines, what it may use, the rights line (asked each time), then « Pas maintenant » / « Créer » at 50/50, 48 dp.
 * Once answered the buttons give way to one line (« Créé · Léa » / « Pas créé »), so it never asks twice.
 */
@Composable
fun HatchProposalCard(
    proposal: HatchProposal,
    header: String?,
    state: HatchCardState,
    onCreate: () -> Unit,
    onLater: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val c = OutlawTheme.colors
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(ObsidianFinesse.agentChatBubbleRadius))
            .background(ObsidianFinesse.agentBubbleFill())
            .padding(16.dp)
            .testTag(HATCH_CARD_TAG),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        header?.let { Text(it, style = IosType.footnote, color = c.textSecondary) }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AgentAvatar(proposal.preview(), 64.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(proposal.name, style = IosType.title3.copy(fontWeight = FontWeight.W600), color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                if (proposal.title.isNotBlank()) Text(proposal.title, style = IosType.footnote, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (proposal.purpose.isNotBlank()) Text(proposal.purpose, style = IosType.body, color = c.textPrimary, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (proposal.never.isNotEmpty()) {
            Column(Modifier.testTag(HATCH_NEVER_TAG), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(stringResource(R.string.v020_hatch_never), style = IosType.footnote.copy(fontWeight = FontWeight.W600), color = c.textSecondary)
                proposal.never.forEach { line -> NeverLine(line) }
            }
        }
        if (proposal.access.isNotBlank()) Text(stringResource(R.string.v020_hatch_access, proposal.access), style = IosType.footnote, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.ShieldCheck, null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.v020_hatch_rights), style = IosType.footnote, color = c.textSecondary)
        }
        when (state) {
            HatchCardState.PENDING -> Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    onClick = onLater,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(HATCH_LATER_TAG),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = c.background, contentColor = c.textPrimary),
                ) { Text(stringResource(R.string.v020_hatch_later), maxLines = 1) }
                Button(
                    onClick = onCreate,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag(HATCH_CREATE_TAG),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 8.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = c.success, contentColor = if (c.isDark) c.background else Color.White),
                ) { Text(stringResource(R.string.v020_hatch_create), maxLines = 1) }
            }
            HatchCardState.CREATED -> Text(stringResource(R.string.v020_hatch_created, proposal.name), style = IosType.footnote, color = c.textSecondary)
            HatchCardState.DECLINED -> Text(stringResource(R.string.v020_hatch_declined), style = IosType.footnote, color = c.textSecondary)
        }
    }
}

@Composable
internal fun NeverLine(line: String) {
    val c = OutlawTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(OutlawIcons.Close, null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(8.dp))
        Text(line, style = IosType.subheadline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * EC3: an agent's ```outlaw-action``` {"kind":"agent"} block in its chat — the same card, headed « Jules propose un nouvel
 * agent ». « Créer » goes through [LocalAgentCreator] (the person's tap, never automatic); the answer is kept like any
 * card's, so it never asks twice.
 */
@Composable
fun HatchActionCard(action: com.jarves.mh.outlaw.agents.AgentAction, cardScope: String) {
    val creator = LocalAgentCreator.current
    val chatAgent = LocalChatAgent.current
    val answers = com.jarves.mh.ui.f5.LocalCardAnswers.current
    val handler = LocalAgentActionHandler.current
    val key = remember(action, cardScope) { com.jarves.mh.ui.f5.CardAnswerStore.actionKey(action, cardScope) }
    val proposal = remember(action) { Hatch.fromAction(action, emptySet()) } ?: return
    var state by rememberSaveable(key) {
        mutableIntStateOf(
            when (answers?.get(key)) {
                com.jarves.mh.ui.f5.CardAnswerStore.SENT -> 1
                com.jarves.mh.ui.f5.CardAnswerStore.LATER -> 2
                else -> 0
            },
        )
    }
    HatchProposalCard(
        proposal,
        header = stringResource(R.string.v020_hatch_proposes, chatAgent?.name ?: stringResource(R.string.app_name)),
        state = HatchCardState.entries[state],
        onCreate = {
            if (creator?.invoke(proposal) != null) {
                state = 1
                answers?.put(key, com.jarves.mh.ui.f5.CardAnswerStore.SENT)
                handler?.invoke(action, true)
            }
        },
        onLater = {
            state = 2
            answers?.put(key, com.jarves.mh.ui.f5.CardAnswerStore.LATER)
            handler?.invoke(action, false)
        },
        modifier = Modifier.padding(vertical = 4.dp),
    )
}

const val HATCH_TRADE_TAG = "v020-hatch-trade-"

/** 0.2.0 Z1: the trades « Nouvel agent » proposes; a tap answers the first question with the trade's job. */
private val TRADES = listOf(
    "mail" to (R.string.v020_trade_mail to R.string.v020_trade_mail_job),
    "orders" to (R.string.v020_trade_orders to R.string.v020_trade_orders_job),
    "prices" to (R.string.v020_trade_prices to R.string.v020_trade_prices_job),
    "invoices" to (R.string.v020_trade_invoices to R.string.v020_trade_invoices_job),
    "agenda" to (R.string.v020_trade_agenda to R.string.v020_trade_agenda_job),
    "research" to (R.string.v020_trade_research to R.string.v020_trade_research_job),
)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun HatchTrades(onPick: (String) -> Unit) {
    val c = OutlawTheme.colors
    androidx.compose.foundation.layout.FlowRow(
        Modifier.fillMaxWidth().padding(start = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TRADES.forEach { (key, ids) ->
            val job = stringResource(ids.second)
            Box(
                Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(50))
                    .background(c.textPrimary.copy(alpha = 0.06f))
                    .clickable(role = androidx.compose.ui.semantics.Role.Button) { onPick(job) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag(HATCH_TRADE_TAG + key),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(ids.first), style = IosType.subheadline, color = c.textPrimary) }
        }
    }
}
