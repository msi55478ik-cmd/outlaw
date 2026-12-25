package com.jarves.mh.outlaw.agents

import org.json.JSONArray
import org.json.JSONObject

/**
 * 2.0.0-beta2 agents B (Guest 2026-10-25 08:54Z refs, « ce sont des inspirations pour la partie agent »): the rich cards an
 * agent may write in its answer, each as a fenced block with a small JSON object, like [AgentActions]:
 *  - ```outlaw-question  {"question":"…","options":["…","…"]}       one tap answers (A/B/C/D) or « Écrire ma réponse »
 *  - ```outlaw-delegate  {"to":["Astra","Opal"],"message":"…"}      the main agent writes to other agents
 *  - ```outlaw-task      {"title":"…","status":"running|done|failed","detail":"…","url":"https://…"}
 *  - ```outlaw-payment   {"title":"…","amount":"12,50","currency":"€","status":"paid|pending","to":"…"}
 *  - ```outlaw-metrics   {"title":"…","items":[{"label":"…","value":"…","delta":"+4 %"}]}
 *  - ```outlaw-booking   {"title":"…","place":"…","when":"…","people":"2","status":"confirmed|pending"}
 * Parsing is pure and never throws: a block that is not a valid card is shown as the code it is.
 */
sealed interface AgentCard

data class AgentQuestion(val question: String, val options: List<String>, val multi: Boolean = false) : AgentCard {
    /** Stable across recompositions and reloads (the card remembers its answer under it). */
    val key: String get() = "q" + Integer.toHexString((question + "\n" + options.joinToString("\n")).hashCode()) + if (multi) "m" else ""
}

/**
 * 0.2.5 item 6 (threebot « Ask » card, RokaSwK/threebot MIT): the agent asks before ONE exact step, in one line, with what it
 * will cause (« Claire reçoit le devis ce soir »); « Envoyer » / « Pas encore » / « Autre chose ». Folds to one line once answered.
 */
data class AgentAsk(val question: String, val consequence: String, val action: String?) : AgentCard {
    val key: String get() = "a" + Integer.toHexString((question + "\n" + consequence).hashCode())
}

/** 0.2.5 item 7: an A2UI surface (```outlaw-a2ui), drawn by our own Compose catalogue. */
data class AgentA2ui(val surface: com.jarves.mh.outlaw.genui.A2ui.Surface) : AgentCard

/** 0.2.0 U1: the agent needs the person to sign in to [site]; the password never reaches the agent. */
data class AgentLogin(val site: String, val why: String) : AgentCard {
    val key: String get() = "l" + Integer.toHexString((site + "\n" + why).hashCode())
}

/** 0.2.0 S1/S3: ONE thing the agent offers to do, with the reason it saw (« J’ai vu le mail de… »); nothing runs before « Oui ». */
data class AgentIdea(val title: String, val why: String, val action: String?) : AgentCard {
    val key: String get() = "i" + Integer.toHexString((title + "\n" + why).hashCode())
}

/** 0.2.0 X4: the agent comes back later by itself (« je reviens dans 2 h »): a line in the thread the person can cancel. */
data class AgentWake(val minutes: Int, val why: String) : AgentCard {
    val key: String get() = "w" + Integer.toHexString((minutes.toString() + "\n" + why).hashCode())
}

/** 0.2.0 AA2: the agent proposes a rule (« Quand il veut … → Refuser »); applied only after the person's « Oui ». */
data class AgentRule(val action: com.jarves.mh.outlaw.tool.HumanRules.Action, val decision: com.jarves.mh.outlaw.tool.HumanRules.Decision, val why: String) : AgentCard {
    val key: String get() = "r" + Integer.toHexString((action.name + "\n" + decision.name + "\n" + why).hashCode())
}

/** 0.2.0 Q2: a short form the agent pre-filled with what it knows (name, address…); nothing leaves before « Envoyer ». */
data class AgentForm(val title: String, val fields: List<Pair<String, String>>) : AgentCard {
    val key: String get() = "f" + Integer.toHexString((title + "\n" + fields.joinToString("\n") { it.first }).hashCode())

    /** What « Envoyer » gives back to the agent: one « Label : valeur » line per field. */
    fun answerText(values: List<String>): String =
        title + "\n" + fields.map { it.first }.zip(values).joinToString("\n") { (l, v) -> l + "\u202f: " + v.trim() }
}

/** 0.2.0 Q1: several questions asked one after the other (« 1/3 »), answered together at the end. */
data class AgentQuestions(val items: List<AgentQuestion>) : AgentCard {
    val key: String get() = "qs" + Integer.toHexString(items.joinToString("\u0000") { it.key }.hashCode())

    /** What goes back to the agent once every step is answered: one line per question. */
    fun answerText(answers: List<String>): String =
        items.zip(answers).joinToString("\n") { (q, a) -> q.question + " → " + a }
}

data class AgentDelegation(val to: List<String>, val message: String) : AgentCard {
    /** Stable across reloads: the tasks this delegation started carry it as their origin. */
    val key: String get() = "d" + Integer.toHexString((to.joinToString("|") + "\n" + message).hashCode())
}

enum class AgentTaskState { RUNNING, DONE, FAILED }

data class AgentTaskCard(val title: String, val state: AgentTaskState, val detail: String?, val url: String?) : AgentCard

data class AgentPaymentCard(val title: String, val amount: String, val currency: String?, val paid: Boolean, val to: String?) : AgentCard

data class AgentMetric(val label: String, val value: String, val delta: String?)

data class AgentMetricsCard(val title: String, val items: List<AgentMetric>) : AgentCard

data class AgentBookingCard(val title: String, val place: String?, val whenText: String?, val people: String?, val confirmed: Boolean) : AgentCard

object AgentCards {
    const val QUESTION = "outlaw-question"
    const val DELEGATE = "outlaw-delegate"
    const val TASK = "outlaw-task"
    const val PAYMENT = "outlaw-payment"
    const val METRICS = "outlaw-metrics"
    const val BOOKING = "outlaw-booking"
    const val FORM = "outlaw-form"
    const val IDEA = "outlaw-idea"
    const val LOGIN = "outlaw-login"
    const val WAKE = "outlaw-wake"
    const val RULE = "outlaw-rule"
    const val GOAL = "outlaw-goal"
    const val LOOK = "outlaw-look"
    const val KEEP = "outlaw-keep"
    /** 0.2.5 item 6: the threebot ask card. */
    const val ASK = "outlaw-ask"
    val LANGS = setOf(com.jarves.mh.outlaw.genui.A2ui.LANG, ASK, QUESTION, DELEGATE, TASK, PAYMENT, METRICS, BOOKING, FORM, IDEA, LOGIN, WAKE, RULE, GOAL, LOOK, KEEP, Shop.PRODUCTS, Shop.ORDER, Shop.SUBSCRIPTIONS) + GenUi023.LANGS + com.jarves.mh.outlaw.genui.OpenUi.LANGS
    /** 0.2.0 X4: an agent's own wake-up is at most a day away (a ONCE routine at that clock time). */
    const val WAKE_MAX_MINUTES = 24 * 60

    const val MAX_OPTIONS = 6
    /** At most six agents per delegation (the root's rule: max 6 turns per request). */
    const val MAX_RECIPIENTS = 6

    private val fence = Regex("```" + "([a-z-]+)[ \\t]*\\n(.*?)\\n?```", RegexOption.DOT_MATCHES_ALL)

    /** The card in one fenced block ([lang] its info string), or null when it is not a card. Never throws. */
    fun parse(lang: String, body: String): AgentCard? = runCatching {
        val l = lang.trim().lowercase()
        if (l !in LANGS) return null
        val t = body.trim()
        // 0.2.5 item 7: an A2UI surface is JSON lines (or an array), not one object.
        if (l == com.jarves.mh.outlaw.genui.A2ui.LANG) return com.jarves.mh.outlaw.genui.A2ui.parse(t)?.let(::AgentA2ui)
        // 0.2.6 item 2: an OpenUI Lang dashboard, evaluated into the same surface.
        if (l in com.jarves.mh.outlaw.genui.OpenUi.LANGS) return com.jarves.mh.outlaw.genui.OpenUiDashboard.surface(t)?.let(::AgentA2ui)
        if (!t.startsWith("{")) return null
        val o = JSONObject(t)
        when (l) {
            QUESTION -> {
                // 0.2.0 Q1: « questions »: [...] = steps (at most 5); « multi »: true = several options may be picked.
                val steps = o.optJSONArray("questions")
                if (steps != null) {
                    val items = (0 until steps.length()).mapNotNull { k -> steps.optJSONObject(k)?.let { question(it) } }.take(MAX_STEPS)
                    when (items.size) { 0 -> null; 1 -> items[0]; else -> AgentQuestions(items) }
                } else question(o)
            }
            LOGIN -> {
                val site = o.str("site")?.let { com.jarves.mh.outlaw.vault.SiteLoginStore.siteOf(it) }?.takeIf { '.' in it } ?: return null
                AgentLogin(site, o.str("why").orEmpty().take(300))
            }
            ASK -> {
                // 0.2.5 item 6: {"question":"J’envoie le devis à Claire ?","consequence":"Elle le reçoit ce soir","action":"Envoyer"}
                val q = o.str("question")?.trim()?.take(200)?.takeIf { it.isNotEmpty() } ?: return null
                AgentAsk(q, o.str("consequence").orEmpty().trim().take(200), o.str("action")?.trim()?.take(24)?.takeIf { it.isNotEmpty() })
            }
            GOAL -> AgentGoalStore.parse(o)
            in GenUi023.LANGS -> GenUi023.parse(l, o)
            LOOK -> AgentLookChange.parse(o)
            KEEP -> AgentLibrary.parse(o)
            Shop.PRODUCTS -> Shop.products(o)
            Shop.ORDER -> Shop.order(o)
            Shop.SUBSCRIPTIONS -> Shop.subscriptions(o)
            RULE -> {
                // 0.2.0 AA2: {"action":"WEB","decision":"refuse","why":"…"} — only ask / refuse exist.
                val r = com.jarves.mh.outlaw.tool.HumanRules.proposal(o.str("action"), o.str("decision")) ?: return null
                AgentRule(r.action, r.decision, o.str("why").orEmpty().take(200))
            }
            WAKE -> {
                // 0.2.0 X4: {"minutes":120,"why":"Revoir si Marc a répondu"}
                val m = o.optInt("minutes", -1).takeIf { it in 1..WAKE_MAX_MINUTES } ?: return null
                val why = o.str("why") ?: return null
                AgentWake(m, why.take(200))
            }
            IDEA -> {
                // 0.2.0 S1: {"title":"Je peux répondre à Marc","why":"J’ai vu son mail de 9 h…","action":"Répondre"}
                val title = o.str("title") ?: return null
                val why = o.str("why") ?: return null
                AgentIdea(title.take(140), why.take(300), o.str("action")?.take(24))
            }
            FORM -> {
                // 0.2.0 Q2: {"title":"…","fields":[{"label":"Nom","value":"Guest"},…]} — at most 8 fields.
                val title = o.str("title") ?: return null
                val arr = o.optJSONArray("fields") ?: return null
                val fields = (0 until arr.length()).mapNotNull { k ->
                    arr.optJSONObject(k)?.let { f -> f.str("label")?.let { l -> l.take(60) to f.optString("value", "").take(500) } }
                }.take(8)
                if (fields.isEmpty()) null else AgentForm(title.take(120), fields)
            }
            DELEGATE -> {
                val to = o.strings("to").map { it.removePrefix("@").trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(MAX_RECIPIENTS)
                val msg = o.str("message") ?: return null
                if (to.isEmpty()) null else AgentDelegation(to.map { it.take(40) }, msg.take(4_000))
            }
            TASK -> {
                val title = o.str("title") ?: return null
                val state = when (o.str("status")?.lowercase()) {
                    "done", "fait", "finished", "merged", "ok" -> AgentTaskState.DONE
                    "failed", "error", "échec", "echec" -> AgentTaskState.FAILED
                    else -> AgentTaskState.RUNNING
                }
                AgentTaskCard(title.take(140), state, o.str("detail")?.take(2_000), o.str("url")?.takeIf { isWebUrl(it) })
            }
            PAYMENT -> {
                val amount = o.str("amount") ?: return null
                AgentPaymentCard(
                    title = (o.str("title") ?: "").take(140),
                    amount = amount.take(24),
                    currency = o.str("currency")?.take(8),
                    paid = (o.str("status")?.lowercase() ?: "") in setOf("paid", "payé", "paye", "done"),
                    to = o.str("to")?.take(140),
                )
            }
            METRICS -> {
                val title = o.str("title") ?: return null
                val arr = o.optJSONArray("items") ?: return null
                val items = (0 until arr.length()).mapNotNull { i ->
                    val m = arr.optJSONObject(i) ?: return@mapNotNull null
                    val label = m.str("label") ?: return@mapNotNull null
                    val value = m.str("value") ?: return@mapNotNull null
                    AgentMetric(label.take(60), value.take(24), m.str("delta")?.take(16))
                }.take(6)
                if (items.isEmpty()) null else AgentMetricsCard(title.take(140), items)
            }
            BOOKING -> {
                val title = o.str("title") ?: return null
                AgentBookingCard(
                    title.take(140), o.str("place")?.take(140), o.str("when")?.take(80), o.str("people")?.take(12),
                    confirmed = (o.str("status")?.lowercase() ?: "") in setOf("confirmed", "confirmé", "confirme", "done", "ok"),
                )
            }
            else -> null
        }
    }.getOrNull()

    /** Every card of [text], in order (blocks that are not valid cards are skipped). */
    fun parseAll(text: String): List<AgentCard> =
        fence.findAll(text).mapNotNull { parse(it.groupValues[1], it.groupValues[2]) }.toList()

    /** True when an assistant message ends waiting on the person: an open question or a proposed action. */
    fun asksSomething(text: String): Boolean =
        fence.findAll(text).any { m ->
            val lang = m.groupValues[1]
            ((lang == QUESTION || lang == ASK) && parse(lang, m.groupValues[2]) != null) || (lang == AgentActions.LANG && AgentActions.parseBlock(m.groupValues[2]) != null)
        }

    /**
     * A one-line preview of an agent's message for the agents list: the fenced cards become a short word, markdown
     * markers go, whitespace folds. [labels] names the cards (« Question : … »).
     */
    fun preview(text: String, labels: PreviewLabels = PreviewLabels.FR, max: Int = 120): String {
        // B4.4 D (design review MUST 1): an answer's « [outlaw-ui:id] » head is the engine's, never the person's preview.
        var out = fence.replace(com.jarves.mh.outlaw.smartui.SmartUi.stripAnswerHead(text)) { m ->
            when (val c = parse(m.groupValues[1], m.groupValues[2])) {
                is AgentQuestion -> " " + labels.question + " " + c.question + " "
                is AgentQuestions -> " " + labels.question + " " + c.items.first().question + " "
                is AgentForm -> " " + labels.question + " " + c.title + " "
                is AgentIdea -> " " + c.title + " "
                is AgentAsk -> " " + labels.question + " " + c.question + " "
                is AgentA2ui -> c.surface.components.values.firstOrNull { it.type == "Text" }?.let { t -> " " + (c.surface.text(t.props.opt("text")) ?: "") + " " } ?: " "
                is AgentLogin -> " " + c.site + " "
                is AgentDelegation -> " " + labels.delegate.format(c.to.size) + " "
                is AgentTaskCard -> " " + labels.task + " " + c.title + " "
                null -> when (m.groupValues[1]) {
                    AgentActions.LANG -> AgentActions.parseBlock(m.groupValues[2])?.let { " " + labels.action + " " + it.title + " " } ?: " "
                    // B4.4 D: an interface block previews as its first title, never as JSON.
                    com.jarves.mh.outlaw.smartui.SmartUi.LANG -> com.jarves.mh.outlaw.smartui.SmartUi.parse(m.groupValues[2])?.blocks?.firstNotNullOfOrNull { it.title }?.let { " $it " } ?: " "
                    else -> " "
                }
                else -> " "
            }
        }
        // 0.2.2 K: any other outlaw-* fence (tasks, report, title…) — closed or cut open — as a plain label, never JSON.
        out = com.jarves.mh.ui.PlainPreview.of(out)
        out = out.replace(Regex("[*_`#>]+"), "").replace(Regex("\\s+"), " ").trim()
        return if (out.length > max) out.take(max - 1).trimEnd() + "…" else out
    }

    data class PreviewLabels(val question: String, val delegate: String, val task: String, val action: String) {
        companion object {
            val FR = PreviewLabels("Question :", "A écrit à %d agents.", "Tâche :", "Action :")
        }
    }

    /** The lines an agent's brief carries about these cards (same bytes for the same [team]: the prefix stays cacheable). */
    /** 0.2.0 P7: how an agent answers in its chat — like a text message, never a wall of text. */
    /** 0.2.0 X4: how an agent comes back later by itself. */
    const val WAKE_BRIEF = "Pour revenir plus tard sur une tâche (« je reviens dans 2 h »), écris un bloc outlaw-wake {\"minutes\":120,\"why\":\"…\"} (24 h au plus) ; l’utilisateur le voit et peut l’annuler.\n"

    /** 0.2.0 AA2: how an agent proposes a rule (the person confirms it on a card). */
    const val RULE_BRIEF = "Si l’utilisateur veut que tu demandes toujours, ou que tu ne fasses jamais, un type d’action, propose une règle : bloc outlaw-rule {\"action\":\"WEB|MAIL_READ|MAIL_WRITE|CALENDAR|EDIT_FILES|DELETE_FILES|RUN_COMMANDS|PUBLISH|PHONE_APPS|NEW_AGENT|SEND_FILE\",\"decision\":\"ask|refuse\",\"why\":\"…\"} ; elle ne s’applique qu’après son Oui.\n"

    /** 0.2.4: with the human voice of Buzz's personas ([AgentBrief.VOICE]: occasional emoji), at the same bound. */
    const val SHORT_REPLY = "Écris en ami : résultat d’abord, 1 à 3 petits paragraphes, " + AgentBrief.VOICE + ", jamais de pavé.\n"

    /**
     * The card catalogue in every agent brief. Gauntlet (root steer, 2 nov.): the brief keeps its old bound (memory cap +
     * 1 500 characters), so every card is ONE compact line here, and the long how-to (mascot and colour names, the shop
     * blocks, sign-in and forms) is added only when [need] — the person's message or the task — is about it.
     */
    fun briefHints(team: List<String>, need: String = ""): String = buildString {
        append(SHORT_REPLY)
        append("Cartes : bloc ```outlaw-<type> + JSON ; rien sans le Oui de l’utilisateur.\n")
        append("```outlaw-question\n{\"question\":\"…\",\"options\":[\"…\",\"…\"]}\n``` (2 à 6 options ; \"multi\":true si plusieurs)\n")
        append("outlaw-idea {title,why,action} : une idée utile, une seule à la fois, pas au 1er message · ")
        append("outlaw-wake {minutes≤1440,why} (revenir plus tard) · outlaw-rule {action,decision:ask|refuse,why} · ")
        append("outlaw-goal {title,state concret,kind:goal|follow,done} · outlaw-look {name,mascot,hue,why} · outlaw-keep {title,url|path} · ")
        append("outlaw-login {site,why} (jamais de mot de passe) · outlaw-form {title,fields:[{label,value}]} · ")
        append("outlaw-task {title,status:running|done|failed,detail} · outlaw-products, outlaw-order, outlaw-subscriptions (achats, mode test) · ")
        append("outlaw-react (un emoji sur sa bulle) · GIF : ![gif](f.gif) · ")
        append(GenUi023.BRIEF)
        append("outlaw-action {\"kind\":\"agent\",name,body,never} propose un agent, {\"kind\":\"pay\",title,amount,currency,merchant} un achat test.")
        val n = need.lowercase()
        if (LOOK_WORDS.any { it in n }) append('\n').append(AgentLookChange.BRIEF.trimEnd())
        if (SHOP_WORDS.any { it in n }) append('\n').append(Shop.BRIEF.trimEnd())
        // 0.2.5 item 6: the ask card rides only when the message is about an outward step (the brief keeps its budget).
        if (A2UI_WORDS.any { it in n }) append("\nUne petite interface (formulaire, choix, récap) : bloc outlaw-a2ui, lignes JSON A2UI v0.9 (createSurface, updateComponents à plat avec un id \"root\", updateDataModel) ; composants Text, Row, Column, List, Card, Divider, Button {child, action:{name}}, CheckBox, TextField.")
        if (DASH_WORDS.any { it in n }) append(OPENUI_BRIEF)
        if (ASK_WORDS.any { it in n }) append("\nAvant d’envoyer, publier, supprimer ou payer : bloc outlaw-ask {\"question\":\"…\",\"consequence\":\"…\",\"action\":\"Envoyer\"}.")
        if (GenUi023.WORDS.any { it in n }) append('\n').append(GenUi023.LONG)
        if (SITE_WORDS.any { it in n }) append("\nSi un site demande un mot de passe : bloc outlaw-login {\"site\":\"exemple.com\",\"why\":\"…\"} ; l’utilisateur se connecte lui-même. Plusieurs infos à demander : outlaw-form pré-rempli, il corrige puis Envoyer.")
        val mates = team.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (mates.isNotEmpty()) {
            append("\nTes collègues agents : ").append(mates.joinToString(", ")).append(".\n")
            append("Pour leur confier un travail (l’utilisateur valide avant l’envoi), écris un bloc outlaw-delegate :\n")
            append("```outlaw-delegate\n{\"to\":[\"").append(mates.first()).append("\"],\"message\":\"…\"}\n```")
        }
    }

    private val LOOK_WORDS = listOf("nom", "mascotte", "couleur", "apparence", "look", "rename", "colour", "color")
    private val SHOP_WORDS = listOf("achat", "achète", "acheter", "produit", "commande", "colis", "abonnement", "prix", "boutique", "buy", "order", "shop")
    private val A2UI_WORDS = listOf("interface", "formulaire", "écran", "a2ui", "récap", "form", "screen")
    // 0.2.6 item 2: dashboards in OpenUI Lang (thesysdev/openui, MIT): the language the card renders while it streams.
    private val DASH_WORDS = listOf("tableau de bord", "dashboard", "graphique", "courbe", "statistique", "stats", "kpi", "chart", "graph", "suivi des")
    private val OPENUI_BRIEF = "\nUn tableau de bord (graphiques, tableau, filtres) : bloc ```openui en OpenUI Lang, une instruction par ligne, root d’abord, les noms définis après :\n" +
        "root = Card([CardHeader(\"Ventes\", \"par semaine\"), filtre, BarChart(vus.jour, [Series(\"Ventes\", vus.n)]), Table([Col(\"Jour\", vus.jour), Col(\"Ventes\", vus.n)])])\n" +
        "${'$'}semaine = \"s1\"\nfiltre = Select(\"semaine\", [SelectItem(\"s1\", \"Semaine 1\"), SelectItem(\"s2\", \"Semaine 2\")], \"Semaine\", null, ${'$'}semaine)\n" +
        "lignes = [{s: \"s1\", jour: \"Lun\", n: 12}]\nvus = @Filter(lignes, \"s\", \"==\", ${'$'}semaine)\n" +
        "Fonctions : @Filter @Sum @Avg @Count @Sort @Round @Each. Données mises à jour : réécris le bloc.\n" +
        // Astryx (meta/astryx, MIT): the compact catalogue of our components, as its CLI/MCP gives an agent the docs.
        com.jarves.mh.outlaw.genui.OpenUiCatalog.brief()
    private val ASK_WORDS = listOf("envoi", "envoy", "mail", "publi", "supprim", "efface", "pai", "paye", "achet", "réserv", "send", "publish", "delete", "pay")
    private val SITE_WORDS = listOf("site", "connexion", "connecte", "login", "mot de passe", "formulaire", "inscri", "réserv", "password", "sign")

    /** http(s) only: a card never opens another scheme (file:, intent:, javascript:). */
    fun isWebUrl(s: String): Boolean = Regex("^https?://[^\\s]+$", RegexOption.IGNORE_CASE).matches(s.trim())

    const val MAX_STEPS = 5

    private fun question(o: JSONObject): AgentQuestion? {
        val q = o.str("question") ?: return null
        val opts = o.strings("options").take(MAX_OPTIONS)
        return if (opts.size < 2) null else AgentQuestion(q.take(300), opts.map { it.take(160) }, multi = o.optBoolean("multi", false))
    }

    private fun JSONObject.str(k: String): String? =
        if (isNull(k)) null else opt(k)?.takeIf { it is String || it is Number || it is Boolean }?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun JSONObject.strings(k: String): List<String> {
        val v: Any? = opt(k)
        if (v is JSONArray) return (0 until v.length()).mapNotNull { i -> v.opt(i)?.takeIf { it is String || it is Number }?.toString()?.trim()?.takeIf { it.isNotEmpty() } }
        if (v is String) return v.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        return emptyList()
    }
}


/**
 * The main agent of an Agents space (the big card on top, the one that may write to the others): Jules when the person
 * still has it visible, else the oldest visible agent. Null when every agent is hidden.
 */
fun mainAgentOf(agents: List<PersonalAgent>): PersonalAgent? {
    val visible = agents.filterNot { it.hidden }
    return visible.firstOrNull { it.mascot == AgentMascot.JULES.name } ?: visible.minByOrNull { it.createdAt }
}

/** The agent a delegation names: by name (case and accents as written are compared case-insensitively), never [exceptId]. */
fun matchAgent(agents: List<PersonalAgent>, name: String, exceptId: String? = null): PersonalAgent? {
    val n = name.trim().removePrefix("@").lowercase()
    return agents.firstOrNull { it.id != exceptId && it.name.trim().lowercase() == n }
}

/** The task a delegated agent receives: who wrote, then the message (French, like the rest of the brief). */
fun delegatedTask(from: String, message: String): String = delegatedWrap(from).around(message.trim())

private const val DELEGATED_HEAD = " (l’agent principal d’Outlaw) :\n"
private const val DELEGATED_TAIL = "\n\n" +
    "Réponds-lui ici, en une fois. Ne pose pas de question à l’utilisateur (seul l’agent principal le fait), " +
    "ne confie pas ce travail à un autre agent, et toute action vers l’extérieur attend l’accord de l’utilisateur."

/** hf2: the delegation's framing around the delegated message (engine-only; the bubble shows the message). */
fun delegatedWrap(from: String): com.jarves.mh.model.PromptWrap =
    com.jarves.mh.model.PromptWrap("Message de " + from.trim().ifEmpty { "l’agent principal" } + DELEGATED_HEAD, DELEGATED_TAIL)

/** hf2: [delegatedTask]'s output split back into its framing and the message, or null when [task] is not one. */
internal fun AgentCards.splitDelegated(task: String): Pair<com.jarves.mh.model.PromptWrap, String>? {
    if (!task.startsWith("Message de ") || !task.endsWith(DELEGATED_TAIL)) return null
    val head = task.indexOf(DELEGATED_HEAD)
    if (head < 0) return null
    val cut = head + DELEGATED_HEAD.length
    if (cut > task.length - DELEGATED_TAIL.length) return null
    return com.jarves.mh.model.PromptWrap(task.substring(0, cut), DELEGATED_TAIL) to task.substring(cut, task.length - DELEGATED_TAIL.length)
}


/**
 * 0.2.0 S1/S4: the agent's proposals — at most ONE per answer, only in a conversation already going, with the reason,
 * never acted on before the person's « Oui ». « Moins d’idées » / « Plus d’idées » / « Stop les idées » set the level.
 */
object Ideas {
    enum class Level { LESS, NORMAL, MORE, STOP }

    const val BRIEF = "Si tu vois UNE chose utile que tu peux faire pour l’utilisateur (dans une conversation déjà commencée, jamais au premier message), propose-la dans un bloc outlaw-idea {\"title\":\"Je peux …\",\"why\":\"J’ai vu …\",\"action\":\"Répondre\"} — une seule à la fois, avec ce que tu as vu ; tu ne fais rien avant qu’il dise Oui.\n"

    private fun norm(s: String) = java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").replace('\'', '’')

    /** The level a person's message asks for (« moins d'idées », « plus d'idées », « stop les idées »…), or null. */
    fun levelFrom(message: String): Level? {
        val m = norm(message.trim()).take(80)
        if (!m.contains("idee")) return null
        return when {
            Regex("stop|arrete|pas d’idee|plus jamais|du tout|aucune").containsMatchIn(m) -> Level.STOP
            m.startsWith("moins") || m.contains("moins d’idee") -> Level.LESS
            m.startsWith("plus") || m.contains("davantage") || m.contains("reprends") -> Level.MORE
            else -> null
        }
    }

    /** Whether an idea may show: never when stopped, never in a chat where the person has not written yet. */
    fun allowed(level: Level, personMessages: Int): Boolean = level != Level.STOP && personMessages > 0

    private const val PREFS = "outlaw_ideas"
    fun level(context: android.content.Context): Level =
        runCatching { Level.valueOf(context.getSharedPreferences(PREFS, 0).getString("level", Level.NORMAL.name)!!) }.getOrDefault(Level.NORMAL)
    fun setLevel(context: android.content.Context, level: Level) { context.getSharedPreferences(PREFS, 0).edit().putString("level", level.name).apply() }
}

/**
 * 0.2.0 Y2: the agent proposes a new name, mascot or colour for itself (block outlaw-look {"name":"Jade","mascot":"ASTRA",
 * "hue":"VIOLET","why":"…"}); applied only after « Oui ».
 */
data class AgentLookChange(val name: String?, val mascot: String?, val hue: String?, val why: String) : AgentCard {
    val key: String get() = "look" + Integer.toHexString(listOf(name, mascot, hue).joinToString("|").hashCode())

    /** The agent as it would look: a new mascot replaces a flat face; a colour tints it. */
    fun applyTo(a: PersonalAgent): PersonalAgent = a.copy(
        name = name ?: a.name,
        mascot = mascot ?: a.mascot,
        face = if (mascot != null) null else a.face,
        hue = hue ?: a.hue,
        tint = hue ?: a.tint,
    )

    companion object {
        fun parse(o: org.json.JSONObject): AgentLookChange? {
            val name = o.optString("name").trim().take(40).takeIf { it.isNotBlank() }
            val mascot = o.optString("mascot").trim().uppercase().takeIf { m -> AgentMascot.entries.any { it.name == m } }
            val hue = o.optString("hue").trim().uppercase().takeIf { h -> AgentHue.entries.any { it.name == h } }
            if (name == null && mascot == null && hue == null) return null
            return AgentLookChange(name, mascot, hue, o.optString("why").trim().take(200))
        }

        const val BRIEF = "Pour proposer un autre nom, une autre mascotte (JULES, MARINER, ASTRA, OPAL, STITCH, WHISK) ou une couleur (INDIGO, BLUE, TEAL, EMERALD, AMBER, CORAL, PINK, GRAPHITE, VIOLET, SKY) pour toi : un bloc outlaw-look {\"name\":\"…\",\"mascot\":\"…\",\"hue\":\"…\",\"why\":\"…\"} ; rien ne change avant le Oui.\n"
    }
}

/** 0.2.0 W1: products side by side (block outlaw-products {"items":[{"title","price","currency","store","rating","image","badges"}]}). */
data class Product(val title: String, val priceCents: Long, val currency: String, val store: String, val rating: Double?, val image: String?, val badges: List<String>)
data class ProductList(val items: List<Product>) : AgentCard {
    val key: String get() = "p" + Integer.toHexString(items.joinToString("|") { it.title + it.priceCents }.hashCode())
}

/** 0.2.0 W2: an order followed (block outlaw-order {"title","carrier","stage":"prepared|shipped|delivered","eta","tracking"}). */
data class OrderTrack(val title: String, val carrier: String, val stage: Stage, val eta: String, val tracking: String) : AgentCard {
    enum class Stage { PREPARED, SHIPPED, DELIVERED }
    val key: String get() = "o" + Integer.toHexString((tracking.ifBlank { title } + carrier).hashCode())
}

/** 0.2.0 W3: the subscriptions found (block outlaw-subscriptions {"items":[{"name","price","currency","renews"}]}). */
data class Subscription(val name: String, val priceCents: Long, val currency: String, val renews: String)
data class SubscriptionList(val items: List<Subscription>) : AgentCard {
    val key: String get() = "s" + Integer.toHexString(items.joinToString("|") { it.name }.hashCode())
}

object Shop {
    const val PRODUCTS = "outlaw-products"
    const val ORDER = "outlaw-order"
    const val SUBSCRIPTIONS = "outlaw-subscriptions"
    const val MAX_BADGES = 2

    private fun cur(s: String?) = s?.trim()?.uppercase()?.takeIf { c -> runCatching { java.util.Currency.getInstance(c) }.isSuccess } ?: "EUR"

    fun products(o: org.json.JSONObject): ProductList? {
        val a = o.optJSONArray("items") ?: return null
        val items = (0 until a.length()).mapNotNull { i ->
            val p = a.optJSONObject(i) ?: return@mapNotNull null
            val title = p.optString("title").trim().take(120).ifBlank { return@mapNotNull null }
            val cents = com.jarves.mh.outlaw.vault.TestPayments.parseAmount(p.optString("price")) ?: return@mapNotNull null
            val badges = p.optJSONArray("badges")?.let { b -> (0 until b.length()).mapNotNull { b.optString(it).trim().take(24).takeIf { s -> s.isNotEmpty() } } }.orEmpty().take(MAX_BADGES)
            Product(title, cents, cur(p.optString("currency")), p.optString("store").trim().take(60), p.optDouble("rating").takeIf { !it.isNaN() && it in 0.0..5.0 }, p.optString("image").trim().takeIf { it.isNotEmpty() }, badges)
        }.take(10)
        return if (items.isEmpty()) null else ProductList(items)
    }

    fun order(o: org.json.JSONObject): OrderTrack? {
        val title = o.optString("title").trim().take(120).ifBlank { return null }
        val stage = when (o.optString("stage").trim().lowercase()) { "shipped" -> OrderTrack.Stage.SHIPPED; "delivered" -> OrderTrack.Stage.DELIVERED; "prepared" -> OrderTrack.Stage.PREPARED; else -> return null }
        return OrderTrack(title, o.optString("carrier").trim().take(40), stage, o.optString("eta").trim().take(40), o.optString("tracking").trim().take(60))
    }

    fun subscriptions(o: org.json.JSONObject): SubscriptionList? {
        val a = o.optJSONArray("items") ?: return null
        val items = (0 until a.length()).mapNotNull { i ->
            val s = a.optJSONObject(i) ?: return@mapNotNull null
            val name = s.optString("name").trim().take(60).ifBlank { return@mapNotNull null }
            Subscription(name, com.jarves.mh.outlaw.vault.TestPayments.parseAmount(s.optString("price")) ?: 0L, cur(s.optString("currency")), s.optString("renews").trim().take(40))
        }.take(30)
        return if (items.isEmpty()) null else SubscriptionList(items)
    }

    /** The pay card a product's « Acheter » opens (test mode; the amount is the product's). */
    fun payAction(p: Product): AgentAction = AgentAction(
        kind = "pay", title = p.title, body = "", to = null, primary = null, secondary = null,
        amount = java.math.BigDecimal.valueOf(p.priceCents, 2).toPlainString(), currency = p.currency, merchant = p.store,
    )

    const val BRIEF = "Achats (mode test) : produits côte à côte outlaw-products {\"items\":[{\"title\",\"price\",\"store\",\"rating\",\"badges\"}]} ; suivi outlaw-order {\"title\",\"carrier\",\"stage\":\"prepared|shipped|delivered\",\"eta\"} ; abonnements outlaw-subscriptions {\"items\":[{\"name\",\"price\",\"renews\"}]}.\n"
}
