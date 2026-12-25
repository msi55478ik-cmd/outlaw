package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.vault.SecretHandle
import com.jarves.mh.outlaw.vault.SecretVault
import com.jarves.mh.outlaw.vault.VaultMask
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.UUID

/**
 * 2.0.0-beta2 « Connecteurs » (Guest 2026-10-25 08:55Z « une partie connecteurs avec de vrais connecteurs, leur logo »).
 * The catalog is data; [real] = there is a working implementation in this build (a test call and agent tools). A
 * connector that is not real is shown « Bientôt » and never pretends to connect.
 */
enum class ConnectorCategory { PRODUCTIVITY, DEV, SOCIAL, AI, STORAGE }

/** What the connect sheet asks for. The secret field always goes to the Coffre. */
enum class ConnectorAuth { MAIL, TOKEN, URL_SECRET, BASE_URL_AND_KEY, MCP, NONE }

enum class ConnectorId(val category: ConnectorCategory, val real: Boolean, val auth: ConnectorAuth, val domain: String, val brand: String) {
    MAIL(ConnectorCategory.PRODUCTIVITY, true, ConnectorAuth.MAIL, "imap", "E-mail"),
    GOOGLE_CALENDAR(ConnectorCategory.PRODUCTIVITY, true, ConnectorAuth.URL_SECRET, "calendar.google.com", "Google Calendar"),
    NOTION(ConnectorCategory.PRODUCTIVITY, true, ConnectorAuth.TOKEN, "api.notion.com", "Notion"),
    GITHUB(ConnectorCategory.DEV, true, ConnectorAuth.TOKEN, "api.github.com", "GitHub"),
    MCP_SERVER(ConnectorCategory.DEV, true, ConnectorAuth.MCP, "mcp", "MCP"),
    COMPOSIO(ConnectorCategory.DEV, true, ConnectorAuth.MCP, "connect.composio.dev", "Composio"),
    SLACK(ConnectorCategory.SOCIAL, true, ConnectorAuth.TOKEN, "slack.com", "Slack"),
    TELEGRAM(ConnectorCategory.SOCIAL, true, ConnectorAuth.TOKEN, "api.telegram.org", "Telegram"),
    DISCORD(ConnectorCategory.SOCIAL, true, ConnectorAuth.URL_SECRET, "discord.com", "Discord"),
    OPENROUTER(ConnectorCategory.AI, true, ConnectorAuth.TOKEN, "openrouter.ai", "OpenRouter"),
    GEMINI(ConnectorCategory.AI, true, ConnectorAuth.TOKEN, "generativelanguage.googleapis.com", "Gemini"),
    GROQ(ConnectorCategory.AI, true, ConnectorAuth.TOKEN, "api.groq.com", "Groq"),
    OPENAI_COMPATIBLE(ConnectorCategory.AI, true, ConnectorAuth.BASE_URL_AND_KEY, "openai-compatible", "OpenAI-compatible"),
    GOOGLE_DRIVE(ConnectorCategory.STORAGE, false, ConnectorAuth.NONE, "drive.google.com", "Google Drive"),
    DROPBOX(ConnectorCategory.STORAGE, false, ConnectorAuth.NONE, "dropbox.com", "Dropbox"),
    ;

    /** The Coffre slot of this connector's secret (`vault:connect/<slot>`). */
    val slot: String get() = name.lowercase().replace('_', '-')

    companion object {
        const val NS = "connect"
        fun of(name: String?): ConnectorId? = entries.firstOrNull { it.name == name || it.slot == name }
    }
}

/** What the person sees after a test: the account it answered as (never a secret), or the error, and when. */
data class ConnectorStatus(val connected: Boolean, val account: String = "", val testedAt: Long = 0L, val lastError: String = "", val extra: Map<String, String> = emptyMap())

/** The per-agent mailbox choice (Réglages de l’agent › Boîte mail). */
data class AgentMailbox(val agentId: String, val accountId: String, val signature: String = "", val autoSend: Boolean = false)

/**
 * Non-secret connector state: filesDir/outlaw-connect/state.json (who is connected, the account they answered as, the
 * mail accounts' servers, the per-agent mailboxes). Secrets are only in [SecretVault] (`vault:connect/…`).
 */
class ConnectorStore(private val file: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val lock = Any()
    private fun read(): JSONObject = runCatching { JSONObject(file.readText()) }.getOrNull() ?: JSONObject()
    private fun write(o: JSONObject) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(o.toString())
        if (!tmp.renameTo(file)) { file.writeText(o.toString()); tmp.delete() }
    }

    fun status(id: ConnectorId): ConnectorStatus = synchronized(lock) {
        val o = read().optJSONObject("connectors")?.optJSONObject(id.name) ?: return ConnectorStatus(false)
        val ex = o.optJSONObject("extra")
        ConnectorStatus(
            connected = o.optBoolean("connected"),
            account = o.optString("account"),
            testedAt = o.optLong("testedAt"),
            lastError = o.optString("lastError"),
            extra = ex?.keys()?.asSequence()?.associateWith { ex.optString(it) }.orEmpty(),
        )
    }

    fun setStatus(id: ConnectorId, s: ConnectorStatus) = synchronized(lock) {
        val root = read(); val all = root.optJSONObject("connectors") ?: JSONObject()
        all.put(id.name, JSONObject().put("connected", s.connected).put("account", VaultMask.scrub(s.account)).put("testedAt", s.testedAt)
            .put("lastError", VaultMask.scrub(s.lastError).take(300)).put("extra", JSONObject(s.extra)))
        write(root.put("connectors", all))
    }

    fun clear(id: ConnectorId) = synchronized(lock) {
        val root = read(); root.optJSONObject("connectors")?.remove(id.name); write(root)
    }

    fun mailAccounts(): List<MailAccount> = synchronized(lock) {
        val a = read().optJSONArray("mail") ?: return emptyList()
        (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::decodeMail) }
    }

    fun mailAccount(id: String): MailAccount? = mailAccounts().firstOrNull { it.id == id }

    fun saveMailAccount(acc: MailAccount) = synchronized(lock) {
        val root = read()
        val list = mailAccounts().filterNot { it.id == acc.id } + acc
        write(root.put("mail", JSONArray().apply { list.forEach { put(encodeMail(it)) } }))
    }

    fun removeMailAccount(id: String) = synchronized(lock) {
        val root = read()
        write(root.put("mail", JSONArray().apply { mailAccounts().filterNot { it.id == id }.forEach { put(encodeMail(it)) } }))
        val boxes = root.optJSONObject("agentMail") ?: JSONObject()
        boxes.keys().asSequence().toList().forEach { k -> if (boxes.optJSONObject(k)?.optString("account") == id) boxes.remove(k) }
        write(root.put("agentMail", boxes))
    }

    fun agentMailbox(agentId: String): AgentMailbox? = synchronized(lock) {
        val o = read().optJSONObject("agentMail")?.optJSONObject(agentId) ?: return null
        val acc = o.optString("account").takeIf { it.isNotBlank() } ?: return null
        AgentMailbox(agentId, acc, o.optString("signature"), o.optBoolean("autoSend"))
    }

    fun setAgentMailbox(box: AgentMailbox?, agentId: String) = synchronized(lock) {
        val root = read(); val all = root.optJSONObject("agentMail") ?: JSONObject()
        if (box == null) all.remove(agentId)
        else all.put(agentId, JSONObject().put("account", box.accountId).put("signature", box.signature.take(600)).put("autoSend", box.autoSend))
        write(root.put("agentMail", all))
    }

    /**
     * Once-only ledger of sends from action cards (key = [MailCard.sendKey]: chat + to + subject + body). beta2 gauntlet
     * M1: written only AFTER the mailbox accepted the mail, so a failed send can be retried. False when already there.
     */
    fun markSent(key: String): Boolean = addTo("sent", key)

    /** True when this card's mail already left (the card shows « Envoyé », a tap sends nothing). */
    fun isSent(key: String): Boolean = contains("sent", key)

    /** beta2 gauntlet M2: « Pas maintenant » on an email card, kept on disk so that card never sends, even after a restart. */
    fun markDeclined(key: String) { addTo("declined", key) }

    fun isDeclined(key: String): Boolean = contains("declined", key)

    /**
     * beta2 gauntlet M2: every email card the app's own `mail_draft` tool minted ([nonce] → [MailCard.fingerprint]). An
     * ```outlaw-action``` email block the agent wrote itself (or copied from a mail it read) has no registered draft and
     * can never send.
     */
    fun registerDraft(nonce: String, fingerprint: String) = synchronized(lock) {
        val root = read(); val all = root.optJSONObject("drafts") ?: JSONObject()
        val at = root.optJSONObject("draftAt") ?: JSONObject()
        all.put(nonce, fingerprint)
        at.put(nonce, clock())
        val keys = all.keys().asSequence().toList()
        if (keys.size > MAX_LEDGER) keys.take(keys.size - MAX_LEDGER).forEach { all.remove(it); at.remove(it) }
        write(root.put("drafts", all).put("draftAt", at))
    }

    /**
     * The fingerprint the app's `mail_draft` minted for [nonce], or null when there is none or it is older than
     * [DRAFT_TTL_MS] (v21, beta2 R2 code S2: a minted block replayed days later from a memory note or a delegation never
     * sends). A draft from beta2 has no mint time and stays valid (it is bounded by the 500-card ledger).
     */
    fun draftFingerprint(nonce: String): String? = synchronized(lock) {
        val root = read()
        val fp = root.optJSONObject("drafts")?.optString(nonce)?.takeIf { it.isNotBlank() } ?: return null
        val at = root.optJSONObject("draftAt")?.optLong(nonce, -1L) ?: -1L
        if (at >= 0 && expired(at)) return null
        fp
    }

    /** True when [nonce] was minted but has expired (the card says « brouillon expiré », not « non vérifié »). */
    fun isDraftExpired(nonce: String): Boolean = synchronized(lock) {
        val root = read()
        if (root.optJSONObject("drafts")?.optString(nonce).isNullOrBlank()) return false
        val at = root.optJSONObject("draftAt")?.optLong(nonce, -1L) ?: -1L
        at >= 0 && expired(at)
    }

    /** Past the TTL — or minted more than a TTL « in the future » (a clock set back must not keep a draft alive). */
    private fun expired(at: Long): Boolean { val now = clock(); return now - at > DRAFT_TTL_MS || at - now > DRAFT_TTL_MS }

    /**
     * v21 (beta2 R2 code S5): written just before the mail is handed to the mailbox and cleared once the outcome is
     * known. A card whose key is still here after a restart was cut mid-send (process death): it may or may not have
     * left, so the card says « Statut inconnu » instead of offering a plain « Envoyer » that could send twice.
     */
    fun markAttempt(key: String) { addTo("attempted", key) }

    fun clearAttempt(key: String) = synchronized(lock) {
        val root = read(); val a = root.optJSONArray("attempted") ?: return@synchronized
        val kept = JSONArray().apply { for (i in 0 until a.length()) a.optString(i).takeIf { it != key }?.let { put(it) } }
        write(root.put("attempted", kept))
    }

    fun isAttempted(key: String): Boolean = contains("attempted", key)

    private fun contains(list: String, key: String): Boolean = synchronized(lock) {
        val a = read().optJSONArray(list) ?: return false
        (0 until a.length()).any { a.optString(it) == key }
    }

    private fun addTo(list: String, key: String): Boolean = synchronized(lock) {
        val root = read(); val a = root.optJSONArray(list) ?: JSONArray()
        if ((0 until a.length()).any { a.optString(it) == key }) return false
        a.put(key)
        val trimmed = JSONArray().apply { val from = maxOf(0, a.length() - MAX_LEDGER); for (i in from until a.length()) put(a.optString(i)) }
        write(root.put(list, trimmed)); true
    }

    fun newId(): String = UUID.randomUUID().toString().take(8)
    fun now(): Long = clock()

    private fun encodeMail(m: MailAccount) = JSONObject().put("id", m.id).put("label", m.label).put("address", m.address).put("displayName", m.displayName)
        .put("username", m.username).put("imapHost", m.imapHost).put("imapPort", m.imapPort).put("smtpHost", m.smtpHost).put("smtpPort", m.smtpPort)
        .put("smtpSecurity", m.smtpSecurity.name).put("passwordRef", m.passwordRef).put("provider", m.provider.name)

    private fun decodeMail(o: JSONObject): MailAccount? {
        val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
        return MailAccount(
            id = id, label = o.optString("label"), address = o.optString("address"), displayName = o.optString("displayName"),
            username = o.optString("username"), imapHost = o.optString("imapHost"), imapPort = o.optInt("imapPort", 993),
            smtpHost = o.optString("smtpHost"), smtpPort = o.optInt("smtpPort", 465),
            smtpSecurity = runCatching { SmtpSecurity.valueOf(o.optString("smtpSecurity")) }.getOrDefault(SmtpSecurity.SSL),
            passwordRef = o.optString("passwordRef"),
            provider = runCatching { MailPreset.valueOf(o.optString("provider")) }.getOrDefault(MailPreset.CUSTOM),
        )
    }

    private companion object {
        /** The ledgers (sent, declined, drafts) keep the newest 500 cards. */
        const val MAX_LEDGER = 500
        /** v21: a minted e-mail draft can be sent for a day; after that the agent drafts it again. */
        const val DRAFT_TTL_MS = 24L * 60 * 60 * 1000
    }
}

/** HTTP seam for the test calls and tools (tests pass a fake). Secrets travel only in [headers] or, for Telegram, the path. */
fun interface ConnectorHttp {
    data class Response(val code: Int, val body: String)
    fun call(method: String, url: String, headers: Map<String, String>, body: String?): Response

    companion object {
        val Default = ConnectorHttp { method, url, headers, body ->
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.requestMethod = method
                c.connectTimeout = 15_000; c.readTimeout = 25_000
                c.instanceFollowRedirects = false
                c.setRequestProperty("User-Agent", "Outlaw")
                headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
                if (body != null) {
                    c.doOutput = true
                    if (headers.keys.none { it.equals("Content-Type", true) }) c.setRequestProperty("Content-Type", "application/json")
                    c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = c.responseCode
                val stream = if (code >= 400) c.errorStream else c.inputStream
                val text = stream?.use { com.jarves.mh.outlaw.tool.builtin.readUpTo(it, 1024 * 1024).toString(Charsets.UTF_8) }.orEmpty()
                ConnectorHttp.Response(code, text)
            } finally { c.disconnect() }
        }
    }
}

/** A test call's answer: the account name it answered as, or the reason it failed (secret-free). */
sealed interface ConnectorCheck {
    data class Ok(val account: String, val detail: String = "") : ConnectorCheck
    data class Failed(val reason: String) : ConnectorCheck
}

/**
 * The real calls behind « Tester la connexion » and the agent tools. Each resolves its secret from the vault at call
 * time, never returns it, and masks any echo of it ([VaultMask.scrub]) before a text leaves this object.
 */
class ConnectorClient(private val vault: SecretVault, private val store: ConnectorStore, private val http: ConnectorHttp = ConnectorHttp.Default) {

    fun handle(id: ConnectorId): SecretHandle = SecretHandle.of(ConnectorId.NS, id.slot)

    /** The connector's own key, else a key the person filed by hand in the Coffre under the connector's domain. */
    fun secret(id: ConnectorId): String? = (vault.resolve(handle(id)) ?: CoffreKeys.handleFor(id.domain)?.let { vault.resolve(it) })
        ?.let { v -> try { String(v) } finally { v.fill('\u0000') } }?.takeIf { it.isNotBlank() }

    /** Stores [secret] for [id] (zero-filled by the vault) under its domain, so the Coffre lists it. */
    fun saveSecret(id: ConnectorId, secret: CharArray, label: String = id.brand): SecretHandle =
        vault.store(ConnectorId.NS, id.slot, label, secret, id.domain)

    fun disconnect(id: ConnectorId) {
        vault.remove(handle(id)); store.clear(id)
    }

    private fun json(s: String): JSONObject? = runCatching { JSONObject(s) }.getOrNull()
    private fun fail(r: ConnectorHttp.Response, what: String): ConnectorCheck.Failed {
        val msg = json(r.body)?.let { it.optString("message").ifBlank { it.optString("error").ifBlank { it.optJSONObject("error")?.optString("message").orEmpty() } } }.orEmpty()
        return ConnectorCheck.Failed(VaultMask.scrub("$what: HTTP ${r.code}" + (if (msg.isNotBlank()) " — " + msg.take(160) else "")))
    }

    fun githubHeaders(token: String) = mapOf("Authorization" to "Bearer $token", "Accept" to "application/vnd.github+json", "X-GitHub-Api-Version" to "2022-11-28")
    fun notionHeaders(token: String) = mapOf("Authorization" to "Bearer $token", "Notion-Version" to NOTION_VERSION)

    /** The test call for [id]; records the result in the store. Mail, MCP and Composio are tested by their own paths. */
    fun check(id: ConnectorId, baseUrl: String? = null): ConnectorCheck {
        val result = try { checkNow(id, baseUrl) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            ConnectorCheck.Failed(VaultMask.scrub((e.javaClass.simpleName + ": " + (e.message ?: "")).take(200)))
        }
        val now = store.now()
        val prev = store.status(id)
        when (result) {
            is ConnectorCheck.Ok -> store.setStatus(id, ConnectorStatus(true, result.account, now, "", prev.extra + listOfNotNull(baseUrl?.let { "baseUrl" to it })))
            is ConnectorCheck.Failed -> store.setStatus(id, prev.copy(lastError = result.reason, testedAt = now))
        }
        return result
    }

    private fun checkNow(id: ConnectorId, baseUrl: String?): ConnectorCheck {
        val s = secret(id) ?: return ConnectorCheck.Failed("no key in the Coffre")
        return when (id) {
            ConnectorId.GITHUB -> http.call("GET", "https://api.github.com/user", githubHeaders(s), null).let { r ->
                if (r.code == 200) ConnectorCheck.Ok(json(r.body)?.optString("login").orEmpty()) else fail(r, "GitHub")
            }
            ConnectorId.NOTION -> http.call("GET", "https://api.notion.com/v1/users/me", notionHeaders(s), null).let { r ->
                if (r.code == 200) ConnectorCheck.Ok(json(r.body)?.let { o -> o.optString("name").ifBlank { o.optJSONObject("bot")?.optJSONObject("owner")?.optString("type").orEmpty() } }.orEmpty())
                else fail(r, "Notion")
            }
            ConnectorId.SLACK -> http.call("POST", "https://slack.com/api/auth.test", mapOf("Authorization" to "Bearer $s", "Content-Type" to "application/x-www-form-urlencoded"), "").let { r ->
                val o = json(r.body)
                if (r.code == 200 && o?.optBoolean("ok") == true) ConnectorCheck.Ok(listOf(o.optString("team"), o.optString("user")).filter { it.isNotBlank() }.joinToString(" / "))
                else ConnectorCheck.Failed("Slack: " + (o?.optString("error")?.ifBlank { null } ?: "HTTP ${r.code}"))
            }
            ConnectorId.TELEGRAM -> {
                if (!TELEGRAM_TOKEN.matches(s)) return ConnectorCheck.Failed("Telegram: not a bot token")
                http.call("GET", "https://api.telegram.org/bot$s/getMe", emptyMap(), null).let { r ->
                    val o = json(r.body)
                    if (r.code == 200 && o?.optBoolean("ok") == true) ConnectorCheck.Ok("@" + o.optJSONObject("result")?.optString("username").orEmpty())
                    else ConnectorCheck.Failed("Telegram: " + (o?.optString("description")?.ifBlank { null }?.take(120) ?: "HTTP ${r.code}"))
                }
            }
            ConnectorId.DISCORD -> {
                if (!isDiscordWebhook(s)) return ConnectorCheck.Failed("Discord: not a webhook URL")
                http.call("GET", s, emptyMap(), null).let { r ->
                    if (r.code == 200) ConnectorCheck.Ok(json(r.body)?.optString("name").orEmpty()) else fail(r, "Discord")
                }
            }
            ConnectorId.GOOGLE_CALENDAR -> {
                if (!s.startsWith("https://")) return ConnectorCheck.Failed("Agenda: the ICS address must start with https://")
                http.call("GET", s, emptyMap(), null).let { r ->
                    if (r.code == 200 && r.body.contains("BEGIN:VCALENDAR")) {
                        val cal = Ics.parse(r.body)
                        ConnectorCheck.Ok(cal.name, cal.events.size.toString())
                    } else ConnectorCheck.Failed("Agenda: " + if (r.code == 200) "not an ICS calendar" else "HTTP ${r.code}")
                }
            }
            ConnectorId.OPENROUTER -> http.call("GET", "https://openrouter.ai/api/v1/key", mapOf("Authorization" to "Bearer $s"), null).let { r ->
                if (r.code == 200) ConnectorCheck.Ok(json(r.body)?.optJSONObject("data")?.optString("label").orEmpty()) else fail(r, "OpenRouter")
            }
            ConnectorId.GEMINI -> http.call("GET", "https://generativelanguage.googleapis.com/v1beta/models", mapOf("x-goog-api-key" to s), null).let { r ->
                if (r.code == 200) ConnectorCheck.Ok("", (json(r.body)?.optJSONArray("models")?.length() ?: 0).toString()) else fail(r, "Gemini")
            }
            ConnectorId.GROQ -> http.call("GET", "https://api.groq.com/openai/v1/models", mapOf("Authorization" to "Bearer $s"), null).let { r ->
                if (r.code == 200) ConnectorCheck.Ok("", (json(r.body)?.optJSONArray("data")?.length() ?: 0).toString()) else fail(r, "Groq")
            }
            ConnectorId.OPENAI_COMPATIBLE -> {
                val base = (baseUrl ?: store.status(id).extra["baseUrl"]).orEmpty().trimEnd('/')
                if (!base.startsWith("https://")) return ConnectorCheck.Failed("the base URL must start with https://")
                http.call("GET", "$base/models", mapOf("Authorization" to "Bearer $s"), null).let { r ->
                    if (r.code == 200) ConnectorCheck.Ok(runCatching { URI(base).host }.getOrNull().orEmpty(), (json(r.body)?.optJSONArray("data")?.length() ?: 0).toString())
                    else fail(r, "API")
                }
            }
            else -> ConnectorCheck.Failed("not testable here")
        }
    }

    companion object {
        const val NOTION_VERSION = "2022-06-28"
        val TELEGRAM_TOKEN = Regex("\\d{5,16}:[A-Za-z0-9_-]{30,64}")
        fun isDiscordWebhook(url: String): Boolean = runCatching {
            val u = URI(url)
            u.scheme == "https" && (u.host == "discord.com" || u.host == "discordapp.com" || u.host == "ptb.discord.com" || u.host == "canary.discord.com") && u.path.startsWith("/api/webhooks/")
        }.getOrDefault(false)
    }
}

/** A minimal iCalendar reader: VEVENT summary, start, end, location (no RRULE expansion). */
object Ics {
    data class Event(val summary: String, val start: String, val end: String, val location: String, val startKey: String)
    data class Calendar(val name: String, val events: List<Event>)

    fun parse(text: String): Calendar {
        val lines = text.replace("\r\n", "\n").replace(Regex("\n[ \t]"), "").split('\n')
        var name = ""
        val events = ArrayList<Event>()
        var cur: MutableMap<String, String>? = null
        for (l in lines) {
            when {
                l == "BEGIN:VEVENT" -> cur = HashMap()
                l == "END:VEVENT" -> { cur?.let { e -> events += Event(unescape(e["SUMMARY"].orEmpty()), pretty(e["DTSTART"].orEmpty()), pretty(e["DTEND"].orEmpty()), unescape(e["LOCATION"].orEmpty()), e["DTSTART"].orEmpty()) }; cur = null }
                else -> {
                    val i = l.indexOf(':'); if (i <= 0) continue
                    val key = l.substring(0, i).substringBefore(';').uppercase()
                    val v = l.substring(i + 1)
                    if (cur != null) { if (key !in cur) cur[key] = v } else if (key == "X-WR-CALNAME") name = unescape(v)
                }
            }
        }
        return Calendar(name, events.sortedBy { it.startKey })
    }

    fun unescape(s: String) = s.replace("\\n", "\n").replace("\\N", "\n").replace("\\,", ",").replace("\\;", ";").replace("\\\\", "\\")

    /** 20261025T090000Z -> 2026-10-25 09:00 UTC; 20261025 -> 2026-10-25. */
    fun pretty(v: String): String {
        val m = Regex("^(\\d{4})(\\d{2})(\\d{2})(?:T(\\d{2})(\\d{2})(\\d{2})(Z?))?$").find(v.trim()) ?: return v
        val g = m.groupValues
        return if (g[4].isEmpty()) "${g[1]}-${g[2]}-${g[3]}" else "${g[1]}-${g[2]}-${g[3]} ${g[4]}:${g[5]}" + (if (g[7] == "Z") " UTC" else "")
    }

    /** Events whose start (yyyyMMdd prefix) falls in [fromKey, toKey]. */
    fun between(c: Calendar, fromKey: String, toKey: String): List<Event> = c.events.filter { e ->
        val d = e.startKey.take(8); d.length == 8 && d >= fromKey && d <= toKey
    }
}

/** Keys the person adds by hand in « Coffre › + »: `vault:keys/<domain>`. */
object CoffreKeys {
    const val NS = "keys"
    fun handleFor(domain: String): SecretHandle? = runCatching { SecretHandle.of(NS, domain) }.getOrNull()
}
