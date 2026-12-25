package com.jarves.mh.outlaw.connect

/**
 * 2.0.0-beta2 (lane v2h): the lines an agent's brief starts with about connectors — which ones are connected, its
 * mailbox, and the two rules: never ask for a key in the chat (write an ```outlaw-connect``` block: the person gets an
 * « Associer » card), and never send mail itself (draft it: the person's « Envoyer » sends). Pure: same inputs, same bytes.
 */
object AgentConnectBrief {
    /** The first words of the connectors block in front of an agent's brief (hf2 split reads it). */
    const val HEADER = "Connecteurs d’Outlaw :"
    const val CONNECT_LANG = "outlaw-connect"

    fun compose(connected: List<ConnectorId>, mailbox: MailAccount?, custom: List<CustomConnector> = emptyList()): String = buildString {
        append(HEADER).append(" ne demande jamais de clé, de jeton ni de mot de passe dans le chat. ")
        append("S’il te faut un service non connecté, écris un bloc ").append(CONNECT_LANG)
        append(" contenant {\"connector\":\"github\",\"why\":\"…\"} ; l’utilisateur touche Associer et range sa clé dans le Coffre. ")
        // 0.2.0 V1/V4/V5: several at once, the « what can you connect » answer, an expired access or a missing right.
        append("S’il en faut plusieurs : {\"connectors\":[\"mail\",\"google_calendar\"],\"why\":\"…\"}. ")
        append("Si un accès a expiré, dis-le et ajoute \"access\":\"expired\" (carte Reconnecter) ; s’il manque un droit, ajoute \"access\":\"missing_right\" et dis que reconnecter ne suffira pas. ")
        append("Si on te demande ce que tu peux connecter : 3 applis au plus, les plus utiles d’abord, puis propose l’écran Connecteurs pour la suite. ")
        append("Pour tout autre service HTTPS : {\"connector\":\"custom\",\"domain\":\"api.exemple.com\",\"why\":\"…\"} ; une fois associé, appelle-le avec l’outil custom_request des connecteurs.\n")
        // 0.2.0 V3: after the first connector, ONE companion (Agenda after Mail), offered once.
        ConnectorPairs.next(connected.toSet())?.let { pair ->
            append("Tu peux proposer une seule fois ").append(pair.brand).append(", qui va bien avec ce qui est connecté.\n")
        }
        if (connected.isNotEmpty()) append("Connectés : ").append(connected.joinToString(", ") { it.brand }).append(" (outils « connecteurs » : mcp__connecteurs__* dans Outlaw, mcp__outlaw__connecteurs_* dans les autres moteurs).\n")
        if (custom.isNotEmpty()) append("Connecteurs personnalisés : ").append(custom.joinToString(", ") { it.slug + " (" + it.baseUrl + ")" }).append(".\n")
        if (mailbox != null) {
            append("Ta boîte mail : ").append(mailbox.address).append(" (mail_list, mail_read, mail_flag, mail_draft avec account=\"").append(mailbox.address).append("\"). ")
            append("Tu ne peux pas envoyer d’e-mail toi-même : prépare-le avec mail_draft ; l’utilisateur touche Envoyer.\n")
        }
        append('\n')
    }

    /** The prefix for [agentId]'s brief from the app's state (empty on any error: a brief is never blocked by it). */
    fun forAgent(env: ConnectorEnv, agentId: String): String = runCatching {
        val connected = ConnectorId.entries.filter { it.real && it.auth != ConnectorAuth.MAIL && it.auth != ConnectorAuth.MCP && env.store.status(it).connected }
        val box = env.store.agentMailbox(agentId)?.let { env.store.mailAccount(it.accountId) }
        compose(connected, box, env.custom.store.all().filter { env.custom.hasKey(it) })
    }.getOrDefault("")

    /** What an ```outlaw-connect``` block asks for: a curated connector, or (id null) a custom one for [domain]. */
    data class Request(val id: ConnectorId?, val domain: String, val why: String, val access: Access = Access.NEW)

    /** 0.2.0 V5: a first connection, an access that expired (« Reconnecter »), or a missing right (reconnecting will not do). */
    enum class Access { NEW, EXPIRED, MISSING_RIGHT }

    /** 0.2.0 V1: at most this many connectors on one card. */
    const val MAX_PER_CARD = 4

    /**
     * 0.2.0 V1: every connector an ```outlaw-connect``` block asks for — {"connectors":["mail","google_calendar"],"why":"…"}
     * lists several (at most [MAX_PER_CARD]); the single form still works. Empty when it names nothing real.
     */
    fun parseBlocks(body: String): List<Request> = runCatching {
        val o = org.json.JSONObject(body.trim())
        val arr = o.optJSONArray("connectors") ?: return@runCatching listOfNotNull(parseBlock(body))
        val why = o.optString("why").take(300)
        val access = accessOf(o)
        (0 until arr.length()).mapNotNull { k -> idOf(arr.optString(k).trim())?.let { Request(it, it.domain, why, access) } }
            .distinctBy { it.id }.take(MAX_PER_CARD)
    }.getOrDefault(emptyList())

    private fun accessOf(o: org.json.JSONObject): Access = when (o.optString("access").trim().lowercase()) {
        "expired", "reconnect", "expiré" -> Access.EXPIRED
        "missing_right", "scope", "permission" -> Access.MISSING_RIGHT
        else -> Access.NEW
    }

    private fun idOf(name: String): ConnectorId? =
        (ConnectorId.of(name.uppercase().replace('-', '_')) ?: ConnectorId.of(name.lowercase()))?.takeIf { it.real }

    /** The request an ```outlaw-connect``` block carries, or null when it names nothing real. */
    fun parseBlock(body: String): Request? = runCatching {
        val o = org.json.JSONObject(body.trim())
        val name = o.optString("connector").trim()
        val why = o.optString("why").take(300)
        if (name.equals(CustomConnectors.SLUG, true) || (name.isEmpty() && o.has("domain"))) {
            val d = o.optString("domain").ifBlank { o.optString("url") }.trim().take(200)
            return@runCatching if (d.isNotEmpty()) Request(null, d, why) else null
        }
        idOf(name)?.let { Request(it, it.domain, why, accessOf(o)) }
    }.getOrNull()
}


/** 0.2.0 V3: the one connector that goes with what is connected (Agenda after Mail…), or null. */
object ConnectorPairs {
    private val PAIRS: List<Pair<ConnectorId, ConnectorId>> = listOfNotNull(
        pair("MAIL", "GOOGLE_CALENDAR"),
        pair("GOOGLE_CALENDAR", "MAIL"),
        pair("GITHUB", "LINEAR"),
        pair("NOTION", "GOOGLE_DRIVE"),
        pair("SLACK", "NOTION"),
    )

    private fun pair(a: String, b: String): Pair<ConnectorId, ConnectorId>? {
        val x = ConnectorId.entries.firstOrNull { it.name == a } ?: return null
        val y = ConnectorId.entries.firstOrNull { it.name == b } ?: return null
        return (x to y).takeIf { x.real && y.real }
    }

    /** Only when exactly one connector is connected (« après le 1er »): its companion, if not connected yet. */
    fun next(connected: Set<ConnectorId>): ConnectorId? {
        if (connected.size != 1) return null
        val first = connected.single()
        return PAIRS.firstOrNull { it.first == first && it.second !in connected }?.second
    }
}

/** 0.2.0 V2: the agent's browser reached the sign-in page of a service Outlaw can connect — the hint it gets. */
object ConnectorHints {
    private val LOGIN = Regex("(?i)(/login|/signin|/sign-in|/sign_in|/auth|/session|accounts\\.|connexion|se-connecter)")

    /** The connector whose site [url] is (by its domain) when the page looks like a sign-in and it is not [connected]. */
    fun forPage(url: String?, connected: (ConnectorId) -> Boolean): ConnectorId? {
        val u = url?.lowercase() ?: return null
        val host = runCatching { java.net.URI(u).host }.getOrNull()?.removePrefix("www.") ?: return null
        if (!LOGIN.containsMatchIn(u)) return null
        return ConnectorId.entries.firstOrNull { id ->
            id.real && '.' in id.domain && !connected(id) && site(id.domain) == site(host)
        }
    }

    /** The host's last two labels (« api.github.com » → « github.com »). */
    private fun site(host: String): String = host.split('.').takeLast(2).joinToString(".")

    fun hint(id: ConnectorId): String =
        "\n[Outlaw] This is a sign-in page for ${id.brand}, which Outlaw can connect: instead of typing a password, offer it with an ```outlaw-connect``` block {\"connector\":\"${id.name.lowercase()}\",\"why\":\"…\"}."
}
