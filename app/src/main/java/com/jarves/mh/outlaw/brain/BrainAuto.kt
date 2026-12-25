package com.jarves.mh.outlaw.brain

import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.agents.PersonalAgentStore
import java.text.Normalizer

/**
 * B4.3 (Guest 2026-10-29: « un Cerveau d’office pour chaque agent selon son rôle ») — the Cerveau an agent gets by its
 * name, title and role when the person has not chosen one. A fixed keyword table over the 11 shipped packs, in the 7
 * languages the app speaks (the ready-made agents' roles are written in each): accents and case are folded the same way
 * on both sides, a Latin keyword matches the start of a word (« ui » is not inside « suivi »), any other script matches
 * inside the text. The name and title weigh twice the role; the highest score wins, ties go to the table's order, and
 * no keyword at all gives [FALLBACK]. Deterministic and pure. A Cerveau the person picked, or cleared on purpose
 * ([PersonalAgent.brainPicked]), is never touched.
 */
object BrainAuto {
    val SLUGS = listOf(
        "analyste-donnees", "android-kotlin", "audit-securite", "chef-produit", "chercheur", "debogueur",
        "designer-ui", "developpeur-fullstack", "redacteur", "relecteur-code", "retro-ingenierie-autorisee",
    )
    /** Outlaw is a coding harness: an agent whose words name no expertise works on code. */
    const val FALLBACK = "developpeur-fullstack"

    // slug → keywords (weight 2 for a word that names the trade, 1 for a hint). Order = tie-break order.
    private val TABLE: List<Pair<String, List<Pair<String, Int>>>> = listOf(
        "retro-ingenierie-autorisee" to listOf(
            "retro-ingenierie" to 3, "retro ingenierie" to 3, "retroingenierie" to 3, "reverse" to 3, "desassembl" to 2, "disassembl" to 2,
            "decompil" to 2, "binaire" to 1, "binary" to 1, "binaries" to 1, "firmware" to 2, "ghidra" to 2, "radare" to 2, "ingenieria inversa" to 3,
            "реверс" to 3, "逆向" to 3, "रिवर्स" to 3, "الهندسة العكسية" to 3,
        ),
        "relecteur-code" to listOf(
            "relecteur" to 3, "relectrice" to 3, "relit" to 2, "relire" to 2, "relecture" to 2, "review" to 3, "reviewer" to 3, "revis" to 3,
            "pull request" to 2, "merge request" to 2, "code review" to 3, "ревью" to 3, "провер" to 2, "审阅" to 3, "评审" to 3, "समीक्ष" to 3,
            "مراجع" to 3, "يراجع" to 3,
        ),
        "debogueur" to listOf(
            "debog" to 3, "debug" to 3, "bogue" to 2, "testeur" to 3, "testeuse" to 3, "tester" to 3, "test" to 2, "probador" to 3, "prueba" to 2,
            "plante" to 2, "crash" to 2, "panne" to 1, "echoue" to 1, "fail" to 1, "falla" to 1, "bug" to 1, "trouve pourquoi" to 1,
            "тест" to 3, "отлад" to 3, "падает" to 1, "测试" to 3, "调试" to 3, "टेस्ट" to 3, "डिबग" to 3, "اختبار" to 3, "مختبر" to 3, "يشغ" to 1,
        ),
        "audit-securite" to listOf(
            "securite" to 3, "security" to 3, "secure" to 2, "seguridad" to 3, "audit" to 2, "vulnerab" to 2, "cve" to 2, "owasp" to 2,
            "veilleur" to 3, "veilleuse" to 3, "watcher" to 3, "watch" to 2, "vigia" to 3, "vigila" to 2, "surveil" to 2, "depend" to 1,
            "безопасн" to 3, "дозор" to 3, "следит" to 2, "зависим" to 1, "安全" to 3, "值守" to 3, "监控" to 2, "依赖" to 1,
            "सुरक्षा" to 3, "पहरेदार" to 3, "नज़र" to 2, "डिपेंडेंसी" to 1, "أمن" to 3, "حارس" to 3, "يراقب" to 2, "اعتمادي" to 1,
        ),
        "designer-ui" to listOf(
            "designer" to 3, "design" to 2, "ui" to 3, "ux" to 3, "interface" to 2, "maquette" to 2, "mockup" to 2, "figma" to 2, "couleur" to 1,
            "colour" to 1, "color" to 1, "accessib" to 1, "disen" to 3, "interfaz" to 2, "дизайн" to 3, "интерфейс" to 2, "макет" to 2,
            "设计" to 3, "界面" to 2, "डिज़ाइन" to 3, "इंटरफ़ेस" to 2, "مصمم" to 3, "تصميم" to 3, "واجهة" to 2,
        ),
        "chercheur" to listOf(
            "chercheur" to 3, "chercheuse" to 3, "recherche" to 2, "cherche" to 2, "research" to 3, "searches" to 1, "search" to 1,
            "investig" to 3, "busca" to 1, "source" to 1, "fuente" to 1, "veille" to 1, "etat de l’art" to 2,
            "исследов" to 3, "ищет" to 1, "источник" to 1, "研究" to 3, "搜索" to 1, "来源" to 1, "शोध" to 3, "खोज" to 1, "स्रोत" to 1,
            "باحث" to 3, "يبحث" to 1, "مصادر" to 1,
        ),
        "redacteur" to listOf(
            "redacteur" to 3, "redactrice" to 3, "redige" to 2, "redaction" to 2, "ecrivain" to 3, "writer" to 3, "copywrit" to 3, "docs" to 3,
            "doc" to 1, "readme" to 2, "guide" to 1, "article" to 2, "blog" to 2, "post" to 1, "contenu" to 1, "content" to 1, "ecrit" to 1,
            "writes" to 1, "escrib" to 1, "redactor" to 3, "notes de version" to 1, "release notes" to 1, "notas de version" to 1,
            "документац" to 3, "руководств" to 1, "文档" to 3, "指南" to 1, "डॉक्स" to 3, "गाइड" to 1, "توثيق" to 3, "أدلة" to 1,
        ),
        "analyste-donnees" to listOf(
            "analyste" to 3, "analyst" to 3, "donnee" to 3, "data" to 3, "sql" to 2, "statist" to 2, "dashboard" to 2, "tableau de bord" to 2,
            "kpi" to 2, "pandas" to 2, "datos" to 3, "аналит" to 3, "данны" to 3, "数据" to 3, "डेटा" to 3, "विश्लेष" to 3, "بيانات" to 3, "محلل" to 3,
        ),
        "android-kotlin" to listOf(
            "android" to 3, "kotlin" to 3, "jetpack" to 2, "compose" to 1, "gradle" to 1, "apk" to 1, "mobile" to 1, "андроид" to 3, "安卓" to 3,
            "एंड्रॉइड" to 3, "أندرويد" to 3,
        ),
        "chef-produit" to listOf(
            "chef de produit" to 4, "cheffe de produit" to 4, "produit" to 2, "product" to 3, "roadmap" to 2, "priorit" to 1, "backlog" to 2,
            "user stor" to 2, "mvp" to 2, "producto" to 3, "продукт" to 3, "产品" to 3, "उत्पाद" to 3, "प्रोडक्ट" to 3, "منتج" to 3,
        ),
        "developpeur-fullstack" to listOf(
            "full-stack" to 3, "fullstack" to 3, "full stack" to 3, "developpeu" to 2, "developer" to 2, "dev" to 1, "backend" to 2,
            "frontend" to 2, "web" to 1, "api" to 1, "programm" to 2, "codeur" to 2, "desarrollador" to 2, "разработ" to 2, "开发" to 2,
            "डेवलपर" to 2, "مطور" to 2,
        ),
    )

    private val MARKS = Regex("\\p{Mn}+")
    private val NON_WORD = Regex("[^\\p{L}\\p{M}\\p{N}']+")

    fun fold(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(MARKS, "")
        .replace('’', '\'')

    private val FOLDED: List<Pair<String, List<Pair<String, Int>>>> = TABLE.map { (slug, kws) -> slug to kws.map { (k, w) -> fold(k) to w } }

    private fun latin(k: String) = k.all { it in 'a'..'z' || it in '0'..'9' || it == ' ' || it == '-' || it == '\'' }

    /** Score of [text] for one keyword list: a Latin keyword counts when a word starts with it (phrases word by word). */
    private fun score(text: String, kws: List<Pair<String, Int>>): Int {
        val words = " " + NON_WORD.split(text.replace('-', ' ')).filter { it.isNotEmpty() }.joinToString(" ") + " "
        return kws.sumOf { (k, w) ->
            val hit = if (latin(k)) words.contains(" " + k.replace('-', ' ')) else text.contains(k)
            if (hit) w else 0
        }
    }

    /** The pack for an agent called [name] with [role] (and [title]); never null: [FALLBACK] when no keyword matches. */
    fun match(name: String, role: String, title: String? = null): String {
        val strong = fold(listOfNotNull(name, title).joinToString(" "))
        val weak = fold(role)
        var best = FALLBACK
        var top = 0
        for ((slug, kws) in FOLDED) {
            val s = 2 * score(strong, kws) + score(weak, kws)
            if (s > top) { top = s; best = slug }
        }
        return best
    }

    /** The person's own choice from the Cerveau sheet ([slug] null = « none »): remembered, never overridden. */
    fun pick(agent: PersonalAgent, slug: String?): PersonalAgent = agent.copy(brain = slug, brainPicked = true)

    /** True when [agent] has no Cerveau and the person never chose one. */
    fun due(agent: PersonalAgent): Boolean = agent.brain == null && !agent.brainPicked

    /** Gives every live agent that is [due] its pack by role (the start pass); returns how many changed. Never throws. */
    fun applyAll(agents: PersonalAgentStore): Int = runCatching {
        val due = agents.all().filter(::due)
        due.forEach { a -> agents.update(a.id) { cur -> if (due(cur)) cur.copy(brain = match(cur.name, cur.role, cur.title)) else cur } }
        due.size
    }.getOrDefault(0)
}
