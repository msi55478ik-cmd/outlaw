package com.jarves.mh.ui.v021.turn

import com.jarves.mh.ui.theme.composerDisc
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.jarves.mh.R
import com.jarves.mh.ui.MarkdownText
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.v021.RunningItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONObject

/**
 * OUTLAW 0.2.1 n°6 (Antigravity's sub-agents): agy's stream-json steps that spawn sub-agents carry `subagent_info`
 * {subagents:[{type_name, role, conversation_id, log_uri}]} (ag-more/docs/cli_headless.md). This file reads those
 * lines (the bridge hands every line to [SubAgentHub.onAgyLine]), keeps each sub-agent's state and steps, and draws
 * its card and its own full-screen thread with its own input. UNVERIFIED on a phone: whether agy's headless stream
 * also carries the sub-agent's own steps (lines with its conversation_id) — when it does they appear live in its
 * thread; when it does not, the thread shows its role, state and what the person wrote to it.
 */
enum class SubAgentState { RUNNING, WAITING, DONE, STOPPED }

enum class SubStepKind { READ, COMMAND, EDIT, SEARCH, OTHER }

@Immutable
data class SubStep(val index: Int, val kind: SubStepKind, val detail: String, val done: Boolean, val failed: Boolean = false)

@Immutable
data class SubAgentUi(
    val id: String,
    /** agy's name for it (`type_name`): what « @name » addresses. Never shown raw for the built-in ones. */
    val typeName: String,
    val role: String,
    val state: SubAgentState = SubAgentState.RUNNING,
    val steps: List<SubStep> = emptyList(),
    val text: String = "",
    /** What the person wrote to it from its thread, oldest first. */
    val sent: List<String> = emptyList(),
) {
    val active: Boolean get() = state == SubAgentState.RUNNING || state == SubAgentState.WAITING
}

/** One parsed agy line, as far as sub-agents are concerned. */
sealed interface SubAgentLine {
    data class Init(val conversationId: String) : SubAgentLine
    data class Spawned(val parentConversation: String, val agents: List<SubAgentUi>) : SubAgentLine
    data class Step(val conversationId: String, val index: Int, val type: String, val active: Boolean, val tool: String?, val detail: String, val text: String?, val failed: Boolean) : SubAgentLine
    data class Result(val conversationId: String) : SubAgentLine
}

object SubAgentParser {
    fun parse(line: String): SubAgentLine? {
        val t = line.trim()
        if (!t.startsWith("{") || !t.contains("\"event\"")) return null
        return runCatching {
            val o = JSONObject(t)
            when (o.optString("event")) {
                "init" -> o.optString("conversation_id").takeIf { it.isNotBlank() }?.let { SubAgentLine.Init(it) }
                "result" -> SubAgentLine.Result(o.optJSONObject("result")?.optString("conversation_id").orEmpty().ifBlank { o.optString("conversation_id") })
                "step_update" -> step(o.optJSONObject("step_update") ?: return null)
                else -> null
            }
        }.getOrNull()
    }

    private fun step(s: JSONObject): SubAgentLine? {
        val conv = s.optString("conversation_id")
        s.optJSONObject("subagent_info")?.optJSONArray("subagents")?.let { arr ->
            val agents = (0 until arr.length()).mapNotNull { i ->
                val a = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = a.optString("conversation_id").trim().takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                SubAgentUi(id = id.take(80), typeName = a.optString("type_name").trim().ifEmpty { "self" }.take(60), role = a.optString("role").trim().take(400))
            }
            if (agents.isNotEmpty()) return SubAgentLine.Spawned(conv, agents)
        }
        val info = s.optJSONObject("tool_info")
        val tool = s.optString("tool_name").ifBlank { info?.optString("name").orEmpty() }.takeIf { it.isNotBlank() }
        val params = info?.optJSONObject("parameters")
        val detail = params?.let { p ->
            listOf("CommandLine", "command", "AbsolutePath", "TargetFile", "path", "Query", "query", "Url", "url")
                .firstNotNullOfOrNull { k -> p.optString(k).takeIf { it.isNotBlank() } }
                ?: p.keys().asSequence().firstNotNullOfOrNull { k -> (p.opt(k) as? String)?.takeIf { it.isNotBlank() } }
        }.orEmpty().replace(Regex("\\s+"), " ").take(160)
        return SubAgentLine.Step(
            conversationId = conv, index = s.optInt("step_index", -1), type = s.optString("step_type"),
            active = s.optString("state").equals("ACTIVE", ignoreCase = true), tool = tool, detail = detail,
            text = s.optString("text_delta").takeIf { s.has("text_delta") },
            failed = info?.has("error") == true || s.optString("state").equals("ERROR", ignoreCase = true),
        )
    }

    fun kindOf(tool: String?): SubStepKind {
        val t = tool.orEmpty().lowercase()
        return when {
            t.contains("command") || t == "bash" || t == "shell" -> SubStepKind.COMMAND
            t.contains("write") || t.contains("replace") || t.contains("edit") -> SubStepKind.EDIT
            t.contains("grep") || t.contains("search") || t.contains("find") -> SubStepKind.SEARCH
            t.contains("view") || t.contains("read") || t.contains("list") -> SubStepKind.READ
            else -> SubStepKind.OTHER
        }
    }
}

/** Every chat's sub-agents (by the chat's key, the project id), fed from the bridge's thread, read by the UI. */
object SubAgentHub {
    private const val MAX_STEPS = 200
    private const val MAX_TEXT = 20_000

    private data class Chat(val main: String? = null, val agents: List<SubAgentUi> = emptyList())

    private val chats = MutableStateFlow<Map<String, Chat>>(emptyMap())
    private val views = HashMap<String, MutableStateFlow<List<SubAgentUi>>>()

    /** The sub-agents of chat [key], newest last. */
    fun flow(key: String): StateFlow<List<SubAgentUi>> = synchronized(views) { views.getOrPut(key) { MutableStateFlow(chats.value[key]?.agents.orEmpty()) } }.asStateFlow()

    fun current(key: String): List<SubAgentUi> = chats.value[key]?.agents.orEmpty()

    private fun edit(key: String, f: (Chat) -> Chat) {
        chats.update { all -> all + (key to f(all[key] ?: Chat())) }
        val now = chats.value[key]?.agents.orEmpty()
        synchronized(views) { views.getOrPut(key) { MutableStateFlow(now) } }.value = now
    }

    private fun Chat.mapAgent(id: String, f: (SubAgentUi) -> SubAgentUi) = copy(agents = agents.map { if (it.id == id) f(it) else it })

    /** Each agy stdout line of chat [key]'s session (call it beside the bridge's own parse; cheap when it is not ours). */
    fun onAgyLine(key: String, line: String) {
        if (!line.contains("subagent_info") && !line.contains("\"init\"") && !line.contains("\"result\"") && current(key).isEmpty()) return
        when (val l = SubAgentParser.parse(line) ?: return) {
            is SubAgentLine.Init -> edit(key) { it.copy(main = l.conversationId) }
            is SubAgentLine.Spawned -> edit(key) { chat ->
                val known = chat.agents.map { it.id }.toSet()
                val revived = chat.agents.map { a -> if (l.agents.any { it.id == a.id } && !a.active) a.copy(state = SubAgentState.RUNNING) else a }
                chat.copy(agents = revived + l.agents.filter { it.id !in known })
            }
            is SubAgentLine.Step -> {
                if (current(key).none { it.id == l.conversationId }) return
                edit(key) { chat ->
                    chat.mapAgent(l.conversationId) { a ->
                        when {
                            l.type == "agent_response" && l.text != null -> a.copy(text = (a.text + l.text).takeLast(MAX_TEXT), state = if (a.state == SubAgentState.STOPPED) a.state else SubAgentState.RUNNING)
                            l.tool != null -> {
                                val step = SubStep(l.index, SubAgentParser.kindOf(l.tool), l.detail, done = !l.active, failed = l.failed)
                                val steps = if (a.steps.any { it.index == l.index && l.index >= 0 }) a.steps.map { if (it.index == l.index) step else it } else a.steps + step
                                a.copy(steps = steps.takeLast(MAX_STEPS))
                            }
                            else -> a
                        }
                    }
                }
            }
            is SubAgentLine.Result -> edit(key) { chat ->
                if (l.conversationId.isNotEmpty() && chat.main != null && l.conversationId != chat.main) {
                    chat.mapAgent(l.conversationId) { if (it.active) it.copy(state = SubAgentState.DONE) else it }
                } else chat.copy(agents = chat.agents.map { if (it.active) it.copy(state = SubAgentState.DONE) else it })
            }
        }
    }

    /** The whole turn ended (stopped, failed or done): nothing keeps running under it. */
    fun onTurnEnd(key: String) = edit(key) { chat -> chat.copy(agents = chat.agents.map { if (it.active) it.copy(state = SubAgentState.DONE) else it }) }

    /** A step of sub-agent [id] waits for the person's approval (true) or not any more (false). */
    fun setWaiting(key: String, id: String, waiting: Boolean) = edit(key) { chat ->
        chat.mapAgent(id) { a -> if (waiting && a.active) a.copy(state = SubAgentState.WAITING) else if (!waiting && a.state == SubAgentState.WAITING) a.copy(state = SubAgentState.RUNNING) else a }
    }

    fun markStopped(key: String, id: String) = edit(key) { it.mapAgent(id) { a -> if (a.active) a.copy(state = SubAgentState.STOPPED) else a } }

    fun noteSent(key: String, id: String, text: String) = edit(key) { it.mapAgent(id) { a -> a.copy(sent = (a.sent + text.trim()).takeLast(50)) } }

    /** A new chat session (or a chat cleared): forget its sub-agents. */
    fun clear(key: String) = edit(key) { Chat() }

    fun resetAll() { chats.value = emptyMap(); synchronized(views) { views.values.forEach { it.value = emptyList() } } }
}

/** The exact words sent to agy. agy 1.4.x: a prompt that starts with « @<name> » goes to that running sub-agent. */
object SubAgentText {
    fun message(sub: SubAgentUi, text: String): String = "@${sub.typeName} ${text.trim()}"

    /** Stop: the main agent ends it with its own sub-agent tool (agy has no stop line in headless mode). */
    fun stop(context: android.content.Context, sub: SubAgentUi): String = context.getString(R.string.v021t_sub_stop_message, sub.typeName)

    /** When the person's message [text] is addressed to one of [subs], that sub-agent (the thread shows « Tu as écrit à … »). */
    fun addressee(text: String, subs: List<SubAgentUi>): SubAgentUi? {
        val t = text.trimStart()
        if (!t.startsWith("@")) return null
        val name = t.drop(1).takeWhile { !it.isWhitespace() }
        return subs.lastOrNull { it.typeName.equals(name, ignoreCase = true) }
    }

    /** The message without its « @name » head, for the sub-agent's own thread. */
    fun body(text: String): String = text.trimStart().drop(1).dropWhile { !it.isWhitespace() }.trim()
}

/** The person-facing name: built-in sub-agents get words, custom ones keep the name they were given. */
@Composable
fun subAgentName(sub: SubAgentUi): String = when (sub.typeName.lowercase()) {
    "research" -> stringResource(R.string.v021t_sub_research)
    "browser" -> stringResource(R.string.v021t_sub_browser)
    "self", "" -> stringResource(R.string.v021t_sub_self)
    else -> sub.typeName.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
}

private fun subAgentNamePlain(context: android.content.Context, sub: SubAgentUi): String = when (sub.typeName.lowercase()) {
    "research" -> context.getString(R.string.v021t_sub_research)
    "browser" -> context.getString(R.string.v021t_sub_browser)
    "self", "" -> context.getString(R.string.v021t_sub_self)
    else -> sub.typeName.replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }
}

/** For the « N tâches en cours » drawer (LocalRunningItems): each sub-agent still at work, with its Stop. */
fun subAgentRunningItems(context: android.content.Context, subs: List<SubAgentUi>, onStop: (SubAgentUi) -> Unit): List<RunningItem> =
    subs.filter { it.active }.map { sub -> RunningItem(id = "sub:" + sub.id, label = subAgentNamePlain(context, sub), onStop = { onStop(sub) }) }

const val SUBAGENT_CARD_TAG = "v021t_subagent_card_"
const val SUBAGENT_STOP_TAG = "v021t_subagent_stop_"
const val SUBAGENT_SCREEN_TAG = "v021t_subagent_screen"
const val SUBAGENT_INPUT_TAG = "v021t_subagent_input"
const val SUBAGENT_SEND_TAG = "v021t_subagent_send"
const val WROTE_TO_TAG = "v021t_wrote_to"

@Composable
private fun stateWords(state: SubAgentState): String = stringResource(
    when (state) {
        SubAgentState.RUNNING -> R.string.v021t_sub_running
        SubAgentState.WAITING -> R.string.v021t_sub_waiting
        SubAgentState.DONE -> R.string.v021t_sub_done
        SubAgentState.STOPPED -> R.string.v021t_sub_stopped
    },
)

@Composable
private fun StateDot(state: SubAgentState) {
    val c = OutlawTheme.colors
    when (state) {
        SubAgentState.RUNNING -> com.jarves.mh.ui.RunningSpinner(14.dp)
        SubAgentState.WAITING -> Surface(shape = CircleShape, color = c.needsYouDot, modifier = Modifier.size(10.dp)) {}
        SubAgentState.DONE -> Icon(OutlawIcons.CheckCircle, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(16.dp))
        SubAgentState.STOPPED -> Icon(OutlawIcons.StopSquare, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
    }
}

/** One sub-agent in the thread: name, what it does, its state, Stop while it works; a tap opens its thread. */
@Composable
fun SubAgentCard(sub: SubAgentUi, onOpen: () -> Unit, onStop: (() -> Unit)?) {
    val c = OutlawTheme.colors
    val name = subAgentName(sub)
    val state = stateWords(sub.state)
    val openA11y = stringResource(R.string.v021t_sub_open, name)
    Surface(
        onClick = onOpen, shape = RoundedCornerShape(14.dp), color = c.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, if (sub.state == SubAgentState.WAITING) c.pendingBorder else c.border),
        modifier = Modifier.fillMaxWidth().testTag(SUBAGENT_CARD_TAG + sub.id).semantics { role = Role.Button; contentDescription = openA11y; stateDescription = state },
    ) {
        Row(Modifier.padding(start = 14.dp, end = 4.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = RoundedCornerShape(10.dp), color = c.surfaceRaised, modifier = Modifier.size(36.dp)) {
                Box(contentAlignment = Alignment.Center) { Icon(OutlawIcons.Bot, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp)) }
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StateDot(sub.state)
                    Text(state, style = MaterialTheme.typography.bodySmall, color = if (sub.state == SubAgentState.WAITING) c.accentText else c.textSecondary, maxLines = 1)
                }
                // 0.2.1 integration: the role on its own line (two at most), so a phone-width thread does not cut it short.
                if (sub.role.isNotEmpty()) Text(
                    sub.role, style = MaterialTheme.typography.bodySmall, color = c.textSecondary,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            if (onStop != null && sub.active) {
                val stopA11y = stringResource(R.string.v021t_sub_stop_named, name)
                TextButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp).testTag(SUBAGENT_STOP_TAG + sub.id).semantics { contentDescription = stopA11y }) {
                    Text(stringResource(R.string.v021t_sub_stop), color = c.accentText)
                }
            } else {
                Icon(OutlawIcons.ChevronRight, contentDescription = null, tint = c.textSecondary, modifier = Modifier.padding(end = 10.dp).size(18.dp))
            }
        }
    }
}

/**
 * The chat's sub-agents as cards, each opening its own thread. [onSend] gets the exact agy text (« @name … »);
 * [onStop] the words for the main agent. Both null in a read-only chat (the cards still open, nothing to press).
 */
@Composable
fun SubAgentCards(subs: List<SubAgentUi>, onSend: ((SubAgentUi, String) -> Unit)?, onStop: ((SubAgentUi) -> Unit)?) {
    if (subs.isEmpty()) return
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        subs.forEach { sub -> SubAgentCard(sub, onOpen = { openId = sub.id }, onStop = onStop?.let { s -> { s(sub) } }) }
    }
    val open = subs.firstOrNull { it.id == openId }
    if (open != null) {
        Dialog(onDismissRequest = { openId = null }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
            SubAgentThreadScreen(open, onSend = onSend?.let { s -> { text: String -> s(open, text) } }, onStop = onStop?.let { s -> { s(open) } }, onClose = { openId = null })
        }
    }
}

/** A sub-agent's own thread: its steps as they come, its words, what you wrote to it, and its own input. */
@Composable
fun SubAgentThreadScreen(sub: SubAgentUi, onSend: ((String) -> Unit)?, onStop: (() -> Unit)?, onClose: () -> Unit) {
    val c = OutlawTheme.colors
    val name = subAgentName(sub)
    var draft by rememberSaveable(sub.id) { mutableStateOf("") }
    val list = rememberLazyListState()
    val rows = sub.steps.size + (if (sub.text.isNotBlank()) 1 else 0) + sub.sent.size
    LaunchedEffect(rows) { val last = list.layoutInfo.totalItemsCount - 1; if (rows > 0 && last > 0) list.animateScrollToItem(last) }
    Surface(color = c.background, modifier = Modifier.fillMaxSize().testTag(SUBAGENT_SCREEN_TAG)) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(OutlawIcons.ChevronLeft, contentDescription = stringResource(R.string.v021t_back), tint = c.textPrimary) }
                Column(Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StateDot(sub.state)
                        Text(stateWords(sub.state), style = MaterialTheme.typography.bodySmall, color = c.textSecondary)
                    }
                }
                if (onStop != null && sub.active) {
                    val stopA11y = stringResource(R.string.v021t_sub_stop_named, name)
                    TextButton(onClick = onStop, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = stopA11y }) {
                        Text(stringResource(R.string.v021t_sub_stop), color = c.accentText)
                    }
                }
            }
            HorizontalDivider(color = c.border)
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (sub.role.isNotEmpty()) item {
                    Text(sub.role, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp))
                }
                items(sub.steps, key = { "s" + it.index + it.detail.hashCode() }) { step -> SubStepRow(step) }
                if (sub.text.isNotBlank()) item { MarkdownText(sub.text, color = c.textPrimary) }
                items(sub.sent) { text -> SentBubble(text) }
                if (sub.steps.isEmpty() && sub.text.isBlank() && sub.active) item {
                    Text(stringResource(R.string.v021t_sub_starting, name), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                }
            }
            if (onSend != null) {
                HorizontalDivider(color = c.border)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = draft, onValueChange = { draft = it.take(4_000) },
                        placeholder = { Text(stringResource(R.string.v021t_sub_input, name), color = c.textSecondary, maxLines = 1) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        shape = RoundedCornerShape(22.dp), maxLines = 5,
                        modifier = Modifier.weight(1f).testTag(SUBAGENT_INPUT_TAG),
                    )
                    val canSend = draft.isNotBlank()
                    val sendA11y = stringResource(R.string.v021t_sub_send, name)
                    if (canSend) {
                        IconButton(
                            onClick = { onSend(draft.trim()); draft = "" },
                            modifier = Modifier.padding(start = 6.dp).size(48.dp).testTag(SUBAGENT_SEND_TAG).semantics { contentDescription = sendA11y },
                        ) {
                            Surface(shape = CircleShape, color = c.composerDisc(), modifier = Modifier.size(40.dp)) {
                                Box(contentAlignment = Alignment.Center) { Icon(OutlawIcons.ArrowUp, contentDescription = null, tint = c.onSend, modifier = Modifier.size(20.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubStepRow(step: SubStep) {
    val c = OutlawTheme.colors
    val icon = when (step.kind) {
        SubStepKind.READ -> OutlawIcons.FileText
        SubStepKind.COMMAND -> OutlawIcons.Terminal
        SubStepKind.EDIT -> OutlawIcons.Pencil
        SubStepKind.SEARCH -> OutlawIcons.Search
        SubStepKind.OTHER -> OutlawIcons.Dot
    }
    val verb = stringResource(
        when (step.kind) {
            SubStepKind.READ -> R.string.v021t_step_read
            SubStepKind.COMMAND -> R.string.v021t_step_command
            SubStepKind.EDIT -> R.string.v021t_step_edit
            SubStepKind.SEARCH -> R.string.v021t_step_search
            SubStepKind.OTHER -> R.string.v021t_step_other
        },
    )
    Row(Modifier.fillMaxWidth().heightIn(min = 32.dp).semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = if (step.failed) c.danger else c.textSecondary, modifier = Modifier.size(16.dp))
        Text(verb, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.padding(start = 8.dp))
        if (step.detail.isNotEmpty()) Text(
            step.detail, style = MaterialTheme.typography.bodySmall.ltrPath(), color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        ) else Box(Modifier.weight(1f))
        if (!step.done) com.jarves.mh.ui.RunningSpinner(12.dp, strokeWidth = 1.5.dp)
    }
}

@Composable
private fun SentBubble(text: String) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        Surface(shape = RoundedCornerShape(16.dp), color = c.surfaceRaised) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

/** In the main thread, in place of a message the person sent to a sub-agent: « Tu as écrit à Recherche ». */
@Composable
fun WroteToLine(sub: SubAgentUi, onOpen: (() -> Unit)? = null) {
    val c = OutlawTheme.colors
    val words = stringResource(R.string.v021t_sub_wrote, subAgentName(sub))
    val row: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(OutlawIcons.Reply, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(14.dp))
            Text(words, style = MaterialTheme.typography.bodySmall, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
        }
    }
    Box(Modifier.fillMaxWidth().testTag(WROTE_TO_TAG), contentAlignment = Alignment.Center) {
        if (onOpen != null) Surface(onClick = onOpen, color = Color.Transparent, modifier = Modifier.heightIn(min = 48.dp)) { Box(contentAlignment = Alignment.Center) { row() } } else row()
    }
}
