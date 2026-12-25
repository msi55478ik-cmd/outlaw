package com.jarves.mh.ui.connect

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import kotlinx.coroutines.async
import com.jarves.mh.outlaw.agents.AgentAction
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.connect.AgentMailbox
import com.jarves.mh.outlaw.connect.ConnectorEnv
import com.jarves.mh.outlaw.connect.ConnectorId
import com.jarves.mh.outlaw.connect.MailAccount
import com.jarves.mh.outlaw.connect.MailCard
import com.jarves.mh.outlaw.connect.MimeText
import com.jarves.mh.outlaw.connect.OutgoingMail
import com.jarves.mh.outlaw.vault.VaultMask
import com.jarves.mh.ui.design.ios.InsetGroupedRow
import com.jarves.mh.ui.design.ios.InsetGroupedSection
import com.jarves.mh.ui.design.ios.IosType
import com.jarves.mh.ui.theme.OutlawTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The app opens Connecteurs (optionally on one connector) from anywhere (agent settings, the « Associer » card). */
val LocalOpenConnectors = staticCompositionLocalOf<((ConnectorId?) -> Unit)?> { null }

/**
 * v22-mcp R4 (critic R3 S-1): opens Connecteurs from an agent's page (F2: its name, as the page shows it), so the page's back link names that agent's
 * page, where back really returns, not « Discussion ». The agent's « Boîte mail » section routes its rows through it.
 */
val LocalOpenConnectorsFromAgent = staticCompositionLocalOf<((agentName: String) -> Unit)?> { null }

/** What the mailbox section shows (built off the main thread; previews pass it directly). */
data class AgentMailboxUi(val accounts: List<MailAccount> = emptyList(), val box: AgentMailbox? = null)

/**
 * Réglages de l’agent › « Boîte mail » (Guest 08:55Z « on doit pouvoir leur donner des boîtes mail »): which connected
 * mailbox the agent reads, triages and drafts in, and its signature. Auto-send is « Bientôt » (beta2 gauntlet M2): every
 * send is an « Envoyer / Pas maintenant » card that waits for the person's tap.
 */
@Composable
fun AgentMailboxSection(agentId: String, preview: AgentMailboxUi? = null, agentName: String = "") {
    val context = LocalContext.current
    val env = remember { if (preview == null) runCatching { ConnectorEnv.forApp(context) }.getOrNull() else null }
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var ui by remember(agentId) { mutableStateOf(preview ?: AgentMailboxUi()) }
    LaunchedEffect(agentId, reload) {
        if (env != null) ui = withContext(Dispatchers.IO) { AgentMailboxUi(env.store.mailAccounts(), env.store.agentMailbox(agentId)) }
    }
    fun save(box: AgentMailbox?) {
        ui = ui.copy(box = box)
        val e = env ?: return
        scope.launch { withContext(Dispatchers.IO) { e.store.setAgentMailbox(box, agentId) }; reload++ }
    }
    // v22-mcp R4 (critic R3 S-1): from here Connecteurs is opened FROM this agent (its back link names the agent's page).
    val fromAgent = LocalOpenConnectorsFromAgent.current
    val open = fromAgent?.let { f -> { _: ConnectorId? -> f(agentName) } } ?: LocalOpenConnectors.current
    // beta2 gauntlet M2: auto-send is gone (« Bientôt »); a mailbox saved from here never carries it.
    androidx.compose.runtime.CompositionLocalProvider(LocalOpenConnectors provides open) {
    AgentMailboxContent(ui, onPick = { acc -> save(acc?.let { AgentMailbox(agentId, it.id, ui.box?.signature.orEmpty(), autoSend = false) }) },
        onSignature = { sig -> ui.box?.let { save(it.copy(signature = sig, autoSend = false)) } })
    }
}

@Composable
fun AgentMailboxContent(ui: AgentMailboxUi, onPick: (MailAccount?) -> Unit, onSignature: (String) -> Unit) {
    val c = OutlawTheme.colors
    val openConnectors = LocalOpenConnectors.current
    var menu by remember { mutableStateOf(false) }
    val current = ui.accounts.firstOrNull { it.id == ui.box?.accountId }
    InsetGroupedSection(header = stringResource(R.string.cb2_agent_mail_header)) {
        if (ui.accounts.isEmpty()) {
            InsetGroupedRow(
                // Design critic B1 R3 MUST 1: no instruction under the row; the row itself opens Connecteurs (chevron).
                title = stringResource(R.string.cb2_agent_mail_none),
                leading = { ConnectorTile(ConnectorId.MAIL) },
                chevron = openConnectors != null,
                divider = false,
                onClick = openConnectors?.let { o -> { o(ConnectorId.MAIL) } },
                modifier = Modifier.testTag("agent_mail_connect"),
            )
            return@InsetGroupedSection
        }
        Box {
            InsetGroupedRow(
                title = stringResource(R.string.cb2_agent_mail_box),
                value = current?.address ?: stringResource(R.string.cb2_agent_mail_off),
                leading = { ConnectorTile(ConnectorId.MAIL, preset = current?.provider) },
                chevron = true,
                divider = current != null,
                onClick = { menu = true },
                modifier = Modifier.testTag("agent_mail_box"),
            )
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.cb2_agent_mail_off)) }, onClick = { menu = false; onPick(null) })
                ui.accounts.forEach { a -> DropdownMenuItem(text = { Text(a.address) }, onClick = { menu = false; onPick(a) }) }
            }
        }
        if (current != null) {
            // F5 (AUDIT A #45): a signature being typed survives a rotation.
            var sig by androidx.compose.runtime.saveable.rememberSaveable(ui.box?.accountId) { mutableStateOf(ui.box?.signature.orEmpty()) }
            Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                if (sig.isEmpty()) Text(stringResource(R.string.cb2_agent_mail_signature_hint), style = IosType.callout, color = c.textTertiary)
                BasicTextField(
                    value = sig,
                    onValueChange = { sig = it.take(600) },
                    textStyle = IosType.callout.copy(color = c.textPrimary),
                    cursorBrush = SolidColor(c.textPrimary),
                    modifier = Modifier.fillMaxWidth().testTag("agent_mail_signature"),
                )
            }
            if (sig != ui.box?.signature.orEmpty()) InsetGroupedRow(title = stringResource(R.string.cb2_agent_mail_signature_save), onClick = { onSignature(sig) }, divider = false)
            // F5 (AUDIT A P1 #9): the « Envoi automatique · Bientôt » row is gone — no switch, no action, auto-send never exists.
        }
    }
}

/** The outcome of an email card's « Envoyer », in plain words for the chat. */
sealed interface MailSendResult {
    data class Sent(val from: String, val to: String) : MailSendResult
    /**
     * The mailbox refused or could not be reached. [reason] is the scrubbed technical text (for « Détails » and the
     * agent's note); [kind] picks the plain sentence the card shows in the person's language (v21, beta2 design R2 S2).
     */
    data class Failed(val reason: String, val kind: MailFailKind = MailFailKind.OTHER) : MailSendResult
    /** v21 (beta2 R2 code S2): the minted draft is more than a day old; the agent must draft it again. Nothing sent. */
    object Expired : MailSendResult
    /** This card was already sent once (recomposition, a second tap): nothing sent again. */
    object AlreadySent : MailSendResult
    /** The person answered « Pas maintenant » to this card: it never sends (beta2 gauntlet M2). */
    object Declined : MailSendResult
    /** Not a card the app's `mail_draft` minted for these exact words (an agent wrote or altered it): never sent. */
    object NotDrafted : MailSendResult
    /** Another tap on the same card is still sending: this one sends nothing. */
    object InFlight : MailSendResult
    /** A recipient is not a plain e-mail address: nothing sent (the card says so in the person's language). */
    object BadRecipient : MailSendResult
    /** A minted card whose agent has no mailbox (any more): nothing is sent; the agent is told to go on, never « Envoyé ». */
    object NoMailbox : MailSendResult
}

/**
 * What an email card shows when it composes (beta2 gauntlet M1/M2, R2 code M4): its mail already left, was declined,
 * is still sending in the app's scope (the card joins it), or failed last time (« Réessayer »).
 */
enum class MailCardMemory { NONE, SENT, DECLINED, SENDING, FAILED, UNKNOWN, EXPIRED }

/** v21 (beta2 design R2 S2): the few ways an SMTP send fails that the person can act on, each a sentence in 7 locales. */
enum class MailFailKind { AUTH, NETWORK, RECIPIENT, OTHER,
    /** Cut after the mail may have been handed over (a throw that is not an Exception): « Statut inconnu », not « Pas envoyé ». */
    UNKNOWN;
    companion object {
        private val AUTH_NAMES = setOf("AuthenticationFailedException")
        private val NETWORK_NAMES = setOf("MailConnectException", "SocketTimeoutException", "UnknownHostException", "ConnectException", "NoRouteToHostException", "SocketException", "SSLException", "SSLHandshakeException")
        private val RECIPIENT_NAMES = setOf("SendFailedException", "SMTPAddressFailedException", "AddressException")

        /** Walks the cause chain by class name (no dependency on the mail library's packages). */
        fun of(e: Throwable): MailFailKind {
            var t: Throwable? = e
            var depth = 0
            while (t != null && depth < 8) {
                val n = t.javaClass.simpleName
                when (n) {
                    in AUTH_NAMES -> return AUTH
                    in RECIPIENT_NAMES -> return RECIPIENT
                    in NETWORK_NAMES -> return NETWORK
                }
                t = t.cause; depth++
            }
            return OTHER
        }
    }
}

/**
 * The ONLY path that sends an agent's e-mail: the person's tap on « Envoyer » (or « Réessayer ») on a card the app's
 * own `mail_draft` tool minted. There is no auto-send in beta2 (gauntlet M2). Once per card: the ledger is written
 * only after the mailbox accepted the mail (gauntlet M1), so a failure can be retried; a declined card never sends.
 * From the agent's mailbox, with its signature. Blocking: call on IO.
 */
object AgentMailSender {
    private val inFlight = java.util.Collections.synchronizedSet(HashSet<String>())

    // beta2 gauntlet R2 (code M4): a send belongs to the process, not to the card — scrolling away, a rotation or a theme
    // change cancels only the card's wait; the card that composes again joins the same send (or reads how it ended).
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
    private val running = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<MailSendResult>>()
    private val failures = java.util.concurrent.ConcurrentHashMap<String, MailSendResult.Failed>()

    /**
     * Starts [work] (the blocking [send]) once per [key] in the app's scope, or hands back the send already running;
     * [after] runs in that scope with the outcome (the agent's note), whether or not a card still waits.
     */
    fun launch(key: String, work: () -> MailSendResult, after: suspend (MailSendResult) -> Unit = {}): kotlinx.coroutines.Deferred<MailSendResult> {
        val d = running.computeIfAbsent(key) {
            scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                // v21 critic R1 S1: send() turns every Exception into a Failed itself; what reaches here is an Error thrown
                // possibly after the mailbox took the mail — its outcome is unknown, never « Pas envoyé ».
                val r = runCatching(work).getOrElse { e -> MailSendResult.Failed(VaultMask.scrub(e.message ?: e.javaClass.simpleName).take(200), MailFailKind.UNKNOWN) }
                if (r is MailSendResult.Failed) failures[key] = r else failures.remove(key)
                running.remove(key)
                runCatching { after(r) }
                r
            }
        }
        d.start()
        return d
    }

    /** The scrubbed reason the last send of this card failed (for a card that composes again), or null. */
    fun lastFailure(action: AgentAction, chatId: String?): MailSendResult.Failed? = failures[key(action, chatId)]

    /**
     * The once-only ledger key of a card. v21 (beta2 R2 code S2): a minted card is keyed by its draft nonce, so the
     * same block replayed in another chat (a memory note, a delegation) is the same card — already sent or declined
     * there, it never sends again. The words' fingerprint is part of the key, so a card that borrows a real nonce with
     * other words (forged) never reads as that card (« Envoyé à … » would be a lie). A card without a nonce keeps
     * beta2's chat + words key.
     */
    fun key(action: AgentAction, chatId: String?): String =
        action.draft?.takeIf { it.isNotBlank() }?.let { "draft:$it:" + MailCard.fingerprint(action.to.orEmpty(), action.title, action.body) }
            ?: legacyKey(action, chatId)

    /** beta2's key (chat + to + subject + body): still read, so a card sent or declined in beta2 stays so. */
    private fun legacyKey(action: AgentAction, chatId: String?): String = MailCard.sendKey(chatId, action.to.orEmpty(), action.title, action.body)

    private fun isSent(env: ConnectorEnv, action: AgentAction, chatId: String?): Boolean =
        env.store.isSent(key(action, chatId)) || env.store.isSent(legacyKey(action, chatId))

    private fun isDeclined(env: ConnectorEnv, action: AgentAction, chatId: String?): Boolean =
        env.store.isDeclined(key(action, chatId)) || env.store.isDeclined(legacyKey(action, chatId))

    /** What the card should show when it composes again (a reopened chat, a restart). */
    fun memory(env: ConnectorEnv, action: AgentAction, chatId: String?): MailCardMemory {
        if (!isMail(action)) return MailCardMemory.NONE
        val k = key(action, chatId)
        return when {
            running.containsKey(k) -> MailCardMemory.SENDING
            isSent(env, action, chatId) -> MailCardMemory.SENT
            isDeclined(env, action, chatId) -> MailCardMemory.DECLINED
            // v21 (beta2 R2 code S5): handed to the mailbox, then the process died (or the send was cut by an Error, or
            // its outcome could not be written) — checked before an in-session failure, which clears the marker itself.
            env.store.isAttempted(k) -> MailCardMemory.UNKNOWN
            failures.containsKey(k) -> MailCardMemory.FAILED
            // v21 critic R1 S4: an unsent minted draft past its 24 h says so on sight, not only once tapped.
            action.draft?.let { env.store.isDraftExpired(it) } == true -> MailCardMemory.EXPIRED
            else -> MailCardMemory.NONE
        }
    }

    /** « Pas maintenant »: written to disk, so this card never sends (in any chat it is replayed into). */
    fun decline(env: ConnectorEnv, action: AgentAction, chatId: String?) {
        if (isMail(action)) env.store.markDeclined(key(action, chatId))
    }

    fun isMail(action: AgentAction): Boolean = action.kind == "email" || action.kind == "mail"

    fun send(
        env: ConnectorEnv,
        agent: PersonalAgent?,
        action: AgentAction,
        chatId: String?,
        deliver: (MailAccount, OutgoingMail) -> Unit = { acc, mail -> env.mail.send(acc, mail) },
    ): MailSendResult {
        if (!isMail(action)) return MailSendResult.NoMailbox
        // R2 (code M1): the draft check comes first — an unminted or altered card never sends and never says « Envoyé »,
        // mailbox or not.
        val nonce = action.draft
        val key = key(action, chatId)
        // A card already answered stays answered, even once its draft has expired.
        if (nonce != null && isSent(env, action, chatId)) return MailSendResult.AlreadySent
        if (nonce != null && isDeclined(env, action, chatId)) return MailSendResult.Declined
        if (nonce != null && env.store.isDraftExpired(nonce)) return MailSendResult.Expired
        if (nonce == null || env.store.draftFingerprint(nonce) != MailCard.fingerprint(action.to.orEmpty(), action.title, action.body)) {
            return MailSendResult.NotDrafted
        }
        val a = agent ?: return MailSendResult.NoMailbox
        val box = env.store.agentMailbox(a.id) ?: return MailSendResult.NoMailbox
        val acc = env.store.mailAccount(box.accountId) ?: return MailSendResult.NoMailbox
        val to = action.to?.split(',', ';')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        if (to.isEmpty() || to.any { runCatching { MimeText.bare(it) }.getOrNull() != it }) return MailSendResult.BadRecipient
        if (!inFlight.add(key)) return MailSendResult.InFlight
        return try {
            // R2 (code S3): a tap that passed the first check while another send was finishing must not send again.
            if (isSent(env, action, chatId)) return MailSendResult.AlreadySent
            // v21 (R2 code S5): the marker goes to disk BEFORE the mailbox sees the mail; a process death from here on
            // leaves it, and the card comes back as « Statut inconnu », never as a fresh « Envoyer ».
            // v21 critic R1 M1: fail closed — a marker that cannot be written means nothing is handed to the mailbox.
            if (runCatching { env.store.markAttempt(key) }.isFailure) {
                return MailSendResult.Failed("could not write the send ledger", MailFailKind.OTHER)
            }
            try {
                deliver(acc, OutgoingMail(acc.address, acc.displayName.ifBlank { a.name }, to, action.title, MailCard.withSignature(action.body, box.signature)))
            } catch (e: Exception) {
                runCatching { env.store.clearAttempt(key) }
                return MailSendResult.Failed(VaultMask.scrub(e.message ?: e.javaClass.simpleName).take(200), MailFailKind.of(e))
            }
            // R2 (code S4): the mailbox took it — a ledger write that fails must not offer « Réessayer » (a second mail).
            // v21 critic R1 M1: the attempt marker is cleared only once « sent » is on disk; if that write fails the marker
            // stays, and after a restart the card reads « Statut inconnu », never a fresh « Envoyer ».
            if (runCatching { env.store.markSent(key) }.isSuccess) runCatching { env.store.clearAttempt(key) }
            MailSendResult.Sent(acc.address, to.joinToString(", "))
        } finally {
            inFlight.remove(key)
        }
    }
}

/**
 * What an email card asks of the open chat (null outside a chat or in previews): [memory] on compose, [send] on the
 * person's tap (« Envoyer » / « Réessayer »), [decline] on « Pas maintenant ». Each runs off the main thread.
 */
interface MailCardHost {
    suspend fun memory(action: AgentAction): MailCardMemory
    suspend fun send(action: AgentAction): MailSendResult
    suspend fun decline(action: AgentAction)
    /** Why the last send of this card failed, for a card that composes again showing « Réessayer ». */
    suspend fun lastFailure(action: AgentAction): MailSendResult.Failed? = null
}

val LocalMailCardHost = staticCompositionLocalOf<MailCardHost?> { null }
