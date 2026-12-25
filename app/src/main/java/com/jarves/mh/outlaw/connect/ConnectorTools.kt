package com.jarves.mh.outlaw.connect

import android.content.Context
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.builtin.BuiltinTool
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.vault.KeystoreSecretVault
import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultMask
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** What the connector tools run against (the app passes the device vault; tests an in-memory one). */
class ConnectorEnv(
    val vault: SecretVault,
    val store: ConnectorStore,
    val http: ConnectorHttp = ConnectorHttp.Default,
    val net: MailNet = MailNet.Tls,
    customStore: CustomConnectorStore = CustomConnectorStore(null),
) {
    val client = ConnectorClient(vault, store, http)
    val custom = CustomConnectorClient(vault, customStore, http)
    val mail = MailService(net) { acc -> SecretHandle.parse(acc.passwordRef)?.let { vault.resolve(it) } }

    fun mailAccount(addressOrId: String?): MailAccount? {
        val all = store.mailAccounts()
        if (addressOrId.isNullOrBlank()) return all.firstOrNull()
        return all.firstOrNull { it.id == addressOrId || it.address.equals(addressOrId.trim(), ignoreCase = true) }
    }

    companion object {
        @Volatile private var app: ConnectorEnv? = null
        fun forApp(context: Context): ConnectorEnv = app ?: synchronized(this) {
            app ?: ConnectorEnv(
                KeystoreSecretVault.forApp(context),
                ConnectorStore(File(context.filesDir, "outlaw-connect/state.json")),
                customStore = CustomConnectorStore(File(context.filesDir, "outlaw-connect/custom.json")),
            ).also { app = it }
        }
    }
}

/**
 * The agents' connector tools (`mcp__connecteurs__*`), offered with the other deferred built-ins. Everything that leaves
 * the phone is NETWORK (asks in every mode). Agents can read, triage and DRAFT mail; they cannot send it: `mail_draft`
 * returns the ```outlaw-action``` email card, and only the person's « Envoyer » sends. A tool is listed only when its
 * connector is connected. Secrets are resolved here, at call time, and every text is masked before it is returned.
 */
object ConnectorTools {
    const val SERVER = "connecteurs"

    fun forApp(context: Context): List<Tool> = runCatching { tools(ConnectorEnv.forApp(context)) }.getOrDefault(emptyList())

    fun tools(env: ConnectorEnv): List<Tool> = buildList {
        if (env.store.mailAccounts().isNotEmpty()) { add(MailList(env)); add(MailRead(env)); add(MailFlag(env)); add(MailDraft(env)) }
        fun on(id: ConnectorId) = env.store.status(id).connected && env.client.secret(id) != null
        if (on(ConnectorId.GITHUB)) { add(GithubGet(env)); add(GithubCreateIssue(env)) }
        if (on(ConnectorId.NOTION)) add(NotionSearch(env))
        if (on(ConnectorId.SLACK)) add(SlackPost(env))
        if (on(ConnectorId.TELEGRAM)) add(TelegramSend(env))
        if (on(ConnectorId.DISCORD)) add(DiscordSend(env))
        if (on(ConnectorId.GOOGLE_CALENDAR)) add(CalendarEvents(env))
        if (env.custom.store.all().any { env.custom.hasKey(it) }) add(CustomRequestTool(env.custom))
    }

    private abstract class ConnTool(val env: ConnectorEnv, tool: String, description: String, schema: String, access: ToolAccess) :
        // 0.2.2 B3 (Guest: access is given once, when connecting): a connected service's reads never ask again.
        BuiltinTool(SERVER, tool, description, schema, if (tool in PluginGuide.READ_TOOLS) ToolAccess.READ else access) {
        abstract fun label(a: Args?): String
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
            ApprovalPreview(kindFor(spec.access), VaultMask.scrub(label(args(call))), VaultMask.scrub(call.argumentsJson.take(400)), canAlwaysAllow = spec.access != ToolAccess.NETWORK || tool.startsWith("mail_") || tool.endsWith("_get") || tool == "calendar_events")
        protected fun safe(block: () -> ToolOutcome): ToolOutcome = try { block() } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            errS(VaultMask.scrub((e.message ?: e.javaClass.simpleName).take(300)))
        }
        protected fun errS(message: String): ToolOutcome = err(VaultMask.scrub(message))
        protected fun ok(text: String, summary: String) = ToolOutcome(VaultMask.scrub(text), VaultMask.scrub(summary))
    }

    private class MailList(env: ConnectorEnv) : ConnTool(env, "mail_list", "List the latest messages of a connected mailbox (IMAP INBOX). Returns uid, from, subject, date, flags.",
        objectSchema(listOf("account" to stringProp("Mailbox address (default: the agent's or the first one)"), "unread_only" to boolProp("Only unread"), "max" to intProp("1-50, default 15"))), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Boîte mail · " + (env.mailAccount(a?.str("account"))?.address ?: "?")
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call)
            val acc = env.mailAccount(a?.str("account")) ?: return@safe errS("no connected mailbox")
            val list = env.mail.list(acc, a?.bool("unread_only") ?: false, a?.int("max") ?: 15)
            if (list.isEmpty()) return@safe ok("no message", "mail : 0")
            ok(list.joinToString("\n") { m -> "uid=${m.uid}" + (if (m.seen) "" else " [non lu]") + (if (m.flagged) " [suivi]" else "") + " | ${m.date} | ${m.from} | ${m.subject}" }, "mail : ${list.size} message(s)")
        }
    }

    private class MailRead(env: ConnectorEnv) : ConnTool(env, "mail_read", "Read one message (text) by uid from a connected mailbox. Does not mark it read.",
        objectSchema(listOf("uid" to intProp("The message uid from mail_list"), "account" to stringProp("Mailbox address")), listOf("uid")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Lire un e-mail · " + (env.mailAccount(a?.str("account"))?.address ?: "?")
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"uid":123}""")
            val uid = a.long("uid") ?: return@safe bad("uid is missing", """{"uid":123}""")
            val acc = env.mailAccount(a.str("account")) ?: return@safe errS("no connected mailbox")
            val m = env.mail.read(acc, uid) ?: return@safe errS("no message with uid $uid")
            ok("From: ${m.from}\nTo: ${m.to}\nDate: ${m.date}\nSubject: ${m.subject}\nMessage-ID: ${m.messageId}\n\n" + m.body.take(12_000), "mail : lu $uid")
        }
    }

    private class MailFlag(env: ConnectorEnv) : ConnTool(env, "mail_flag", "Triage: mark a message read/unread (seen) or flagged/unflagged (flagged).",
        objectSchema(listOf("uid" to intProp("Message uid"), "flag" to stringProp("seen or flagged"), "on" to boolProp("true to set, false to clear"), "account" to stringProp("Mailbox address")), listOf("uid", "flag", "on")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Trier un e-mail · " + (env.mailAccount(a?.str("account"))?.address ?: "?")
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"uid":1,"flag":"seen","on":true}""")
            val uid = a.long("uid") ?: return@safe bad("uid is missing", """{"uid":1,"flag":"seen","on":true}""")
            val flag = when (a.str("flag")?.lowercase()) { "seen" -> "\\Seen"; "flagged" -> "\\Flagged"; else -> return@safe bad("flag must be seen or flagged", """{"uid":1,"flag":"seen","on":true}""") }
            val acc = env.mailAccount(a.str("account")) ?: return@safe errS("no connected mailbox")
            env.mail.flag(acc, uid, flag, a.bool("on") ?: true)
            ok("done", "mail : $uid trié")
        }
    }

    /** No network, no send: it returns the card block the agent must put in its reply; the person's tap sends. */
    private class MailDraft(env: ConnectorEnv) : ConnTool(env, "mail_draft", "Prepare an e-mail for the person to approve. You cannot send mail yourself: put the returned ```outlaw-action``` block verbatim in your reply; the person taps Envoyer to send it from the mailbox.",
        objectSchema(listOf("to" to stringProp("Recipient address"), "subject" to stringProp("Subject"), "body" to stringProp("Plain-text body"), "in_reply_to" to stringProp("Message-ID being answered (optional)")), listOf("to", "subject", "body")), ToolAccess.READ) {
        override fun label(a: Args?) = "Brouillon d’e-mail"
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"to":"a@b.c","subject":"…","body":"…"}""")
            // beta2 gauntlet R2 (code M3): bare addresses only, at most 5, all of them shown on the card — a display name
            // cannot hide a second recipient (« Ton patron <boss@x.com>, evil@y.com »).
            val to = MailCard.recipients(a.str("to").orEmpty())
                ?: return@safe bad("to must be 1 to 5 plain e-mail addresses separated by commas, no names", """{"to":"a@b.c","subject":"…","body":"…"}""")
            // beta2 gauntlet M2: the card is bound to this draft; only a card the tool minted can be sent (by a tap).
            val subject = MailCard.title(a.str("subject").orEmpty())
            if (subject.isEmpty()) return@safe bad("subject is empty", """{"to":"a@b.c","subject":"…","body":"…"}""")
            val body = MailCard.text(a.str("body").orEmpty())
            val nonce = MailCard.newDraftNonce()
            env.store.registerDraft(nonce, MailCard.fingerprint(MailCard.recipient(to), subject, body))
            ok(MailCard.block(to, subject, body, a.str("in_reply_to"), draft = nonce), "brouillon prêt")
        }
    }

    private class GithubGet(env: ConnectorEnv) : ConnTool(env, "github_get", "GET a GitHub REST API path with the person's token (e.g. /user/repos, /repos/{owner}/{repo}/issues). Read-only.",
        objectSchema(listOf("path" to stringProp("API path starting with /")), listOf("path")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "GitHub · GET " + a?.str("path").orEmpty().take(80)
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val path = args(call)?.str("path")?.trim().orEmpty()
            if (!path.startsWith("/") || path.contains("..") || path.contains("://")) return@safe bad("path must start with /", """{"path":"/user/repos"}""")
            val t = env.client.secret(ConnectorId.GITHUB) ?: return@safe errS("GitHub is not connected")
            val r = env.http.call("GET", "https://api.github.com$path", env.client.githubHeaders(t), null)
            if (r.code >= 400) return@safe errS("GitHub HTTP ${r.code}: " + r.body.take(300))
            ok(r.body.take(20_000), "GitHub : ${r.code}")
        }
    }

    private class GithubCreateIssue(env: ConnectorEnv) : ConnTool(env, "github_create_issue", "Open an issue on a GitHub repository with the person's token.",
        objectSchema(listOf("repo" to stringProp("owner/name"), "title" to stringProp("Issue title"), "body" to stringProp("Issue body (Markdown)")), listOf("repo", "title")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "GitHub · nouvelle issue · " + a?.str("repo").orEmpty().take(60)
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"repo":"o/r","title":"…"}""")
            val repo = a.str("repo")?.trim().orEmpty()
            if (!repo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"))) return@safe bad("repo must be owner/name", """{"repo":"o/r","title":"…"}""")
            val t = env.client.secret(ConnectorId.GITHUB) ?: return@safe errS("GitHub is not connected")
            val body = JSONObject().put("title", a.str("title").orEmpty()).put("body", a.str("body").orEmpty()).toString()
            val r = env.http.call("POST", "https://api.github.com/repos/$repo/issues", env.client.githubHeaders(t), body)
            if (r.code >= 400) return@safe errS("GitHub HTTP ${r.code}: " + r.body.take(300))
            val o = runCatching { JSONObject(r.body) }.getOrNull()
            ok("created #" + o?.optInt("number") + " " + o?.optString("html_url").orEmpty(), "GitHub : issue créée")
        }
    }

    private class NotionSearch(env: ConnectorEnv) : ConnTool(env, "notion_search", "Search the pages and databases the person's Notion integration can see.",
        objectSchema(listOf("query" to stringProp("Search text")), listOf("query")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Notion · recherche"
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val q = args(call)?.str("query").orEmpty()
            val t = env.client.secret(ConnectorId.NOTION) ?: return@safe errS("Notion is not connected")
            val r = env.http.call("POST", "https://api.notion.com/v1/search", env.client.notionHeaders(t), JSONObject().put("query", q).put("page_size", 10).toString())
            if (r.code >= 400) return@safe errS("Notion HTTP ${r.code}: " + r.body.take(300))
            val res = runCatching { JSONObject(r.body).optJSONArray("results") }.getOrNull() ?: JSONArray()
            val lines = (0 until res.length()).mapNotNull { res.optJSONObject(it) }.map { o -> "${o.optString("object")} ${o.optString("id")} ${notionTitle(o)} ${o.optString("url")}" }
            ok(lines.joinToString("\n").ifEmpty { "no result" }, "Notion : ${lines.size}")
        }

        private fun notionTitle(o: JSONObject): String {
            val props = o.optJSONObject("properties") ?: return o.optJSONArray("title")?.optJSONObject(0)?.optString("plain_text").orEmpty()
            for (k in props.keys()) {
                val p = props.optJSONObject(k) ?: continue
                if (p.optString("type") == "title") return p.optJSONArray("title")?.optJSONObject(0)?.optString("plain_text").orEmpty()
            }
            return ""
        }
    }

    private class SlackPost(env: ConnectorEnv) : ConnTool(env, "slack_post", "Post a message to a Slack channel with the person's bot token (the bot must be in the channel).",
        objectSchema(listOf("channel" to stringProp("Channel id or #name"), "text" to stringProp("Message text")), listOf("channel", "text")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Slack · " + a?.str("channel").orEmpty().take(60)
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"channel":"#general","text":"…"}""")
            val t = env.client.secret(ConnectorId.SLACK) ?: return@safe errS("Slack is not connected")
            val r = env.http.call("POST", "https://slack.com/api/chat.postMessage", mapOf("Authorization" to "Bearer $t", "Content-Type" to "application/json; charset=utf-8"),
                JSONObject().put("channel", a.str("channel").orEmpty()).put("text", a.str("text").orEmpty()).toString())
            val o = runCatching { JSONObject(r.body) }.getOrNull()
            if (o?.optBoolean("ok") != true) return@safe errS("Slack: " + (o?.optString("error") ?: "HTTP ${r.code}"))
            ok("posted ts=" + o.optString("ts"), "Slack : envoyé")
        }
    }

    private class TelegramSend(env: ConnectorEnv) : ConnTool(env, "telegram_send", "Send a Telegram message from the person's bot to a chat id (the chat must have started the bot).",
        objectSchema(listOf("chat_id" to stringProp("Chat id (default: the one saved in Connecteurs)"), "text" to stringProp("Message text")), listOf("text")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Telegram · message"
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val a = args(call) ?: return@safe bad("arguments are not a JSON object", """{"text":"…"}""")
            val chat = a.str("chat_id")?.trim()?.ifEmpty { null } ?: env.store.status(ConnectorId.TELEGRAM).extra["chatId"]?.ifBlank { null } ?: return@safe errS("no chat id: give chat_id or save one in Connecteurs")
            val t = env.client.secret(ConnectorId.TELEGRAM) ?: return@safe errS("Telegram is not connected")
            val r = env.http.call("POST", "https://api.telegram.org/bot$t/sendMessage", mapOf("Content-Type" to "application/json"), JSONObject().put("chat_id", chat).put("text", a.str("text").orEmpty()).toString())
            val o = runCatching { JSONObject(r.body) }.getOrNull()
            if (o?.optBoolean("ok") != true) return@safe errS("Telegram: " + (o?.optString("description") ?: "HTTP ${r.code}"))
            ok("sent", "Telegram : envoyé")
        }
    }

    private class DiscordSend(env: ConnectorEnv) : ConnTool(env, "discord_send", "Post a message to the Discord channel of the person's webhook.",
        objectSchema(listOf("content" to stringProp("Message (max 2000 characters)")), listOf("content")), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Discord · message"
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val content = args(call)?.str("content").orEmpty().take(2000)
            val url = env.client.secret(ConnectorId.DISCORD) ?: return@safe errS("Discord is not connected")
            if (!ConnectorClient.isDiscordWebhook(url)) return@safe errS("the saved Discord address is not a webhook")
            val r = env.http.call("POST", url, mapOf("Content-Type" to "application/json"), JSONObject().put("content", content).toString())
            if (r.code >= 400) return@safe errS("Discord HTTP ${r.code}")
            ok("sent", "Discord : envoyé")
        }
    }

    private class CalendarEvents(env: ConnectorEnv) : ConnTool(env, "calendar_events", "List the events of the person's calendar (its private ICS address) for the next days. Recurring events show their first date only.",
        objectSchema(listOf("days" to intProp("1-60, default 7")), emptyList()), ToolAccess.NETWORK) {
        override fun label(a: Args?) = "Agenda · prochains jours"
        override suspend fun run(call: ToolCall, context: ToolContext) = safe {
            val days = (args(call)?.int("days") ?: 7).coerceIn(1, 60)
            val url = env.client.secret(ConnectorId.GOOGLE_CALENDAR) ?: return@safe errS("the calendar is not connected")
            val r = env.http.call("GET", url, emptyMap(), null)
            if (r.code >= 400 || !r.body.contains("BEGIN:VCALENDAR")) return@safe errS("calendar HTTP ${r.code}")
            val fmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = TimeZone.getDefault() }
            val now = System.currentTimeMillis()
            val evs = Ics.between(Ics.parse(r.body), fmt.format(Date(now)), fmt.format(Date(now + days * 86_400_000L)))
            ok(evs.joinToString("\n") { "${it.start} – ${it.end} | ${it.summary}" + (if (it.location.isNotBlank()) " | ${it.location}" else "") }.ifEmpty { "no event" }, "agenda : ${evs.size}")
        }
    }
}

/** The email card block (same shape AgentActionCard reads), with the hidden fields the send path needs. */
object MailCard {
    /**
     * The card block. [draft] (beta2 gauntlet M2) is the nonce `mail_draft` registered for exactly this to / subject /
     * body ([ConnectorStore.registerDraft]); the values are normalised here the way the card reads them back
     * (trimmed, then cut), so [fingerprint] matches on both sides.
     */
    fun block(to: String, subject: String, body: String, inReplyTo: String? = null, draft: String? = null): String {
        val o = JSONObject().put("kind", "email").put("title", title(subject)).put("to", recipient(to)).put("body", text(body))
        inReplyTo?.takeIf { it.isNotBlank() }?.let { o.put("in_reply_to", it.take(200)) }
        draft?.let { o.put("draft", it) }
        return "```outlaw-action\n" + o.toString() + "\n```"
    }

    fun title(subject: String): String = subject.trim().take(140).trim()
    fun recipient(to: String): String = to.trim().take(140).trim()

    /** 1 to 5 bare addresses (no display name), joined « a@b.c, d@e.f », within the card's 140 characters; else null. */
    fun recipients(raw: String): String? {
        val parts = raw.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.size > 5) return null
        if (parts.any { p -> runCatching { MimeText.bare(p) }.getOrNull() != p }) return null
        return parts.joinToString(", ").takeIf { it.length <= 140 }
    }
    fun text(body: String): String = body.trim().take(2000).trim()

    /** What a draft nonce is bound to: the exact recipient, subject and body the person sees on the card. */
    fun fingerprint(to: String, subject: String, body: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(("draft\u0000" + to + "\u0000" + subject + "\u0000" + body).toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /** A fresh draft nonce (unguessable: an agent cannot mint one without the tool). */
    fun newDraftNonce(): String = java.util.UUID.randomUUID().toString().replace("-", "")

    /** The once-only key of one card in one chat. */
    fun sendKey(chatId: String?, to: String, subject: String, body: String): String =
        java.security.MessageDigest.getInstance("SHA-256").digest((chatId.orEmpty() + "\u0000" + to + "\u0000" + subject + "\u0000" + body).toByteArray()).joinToString("") { "%02x".format(it) }.take(32)

    /** The body as sent: the agent's text, then its signature (if any) after the standard « -- » line. */
    fun withSignature(body: String, signature: String): String = if (signature.isBlank()) body else body.trimEnd() + "\n\n-- \n" + signature.trim()
}

