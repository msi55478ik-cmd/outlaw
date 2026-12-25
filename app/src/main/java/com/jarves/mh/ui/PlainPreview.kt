package com.jarves.mh.ui

import org.json.JSONObject

/** The Latin-script join between a preview's kind and its title (Arabic: « — », in its Labels). */
private const val SEP_DOT = " \u00b7 "

/**
 * OUTLAW 0.2.2 K (Guest's screenshot: a reply quote showing « ``outlaw-tasks {"id":"t2","items":[… »). The one way any
 * preview reads a message — the reply quote, the agents list, notifications, copy, share, search: an `outlaw-*` fence
 * (closed, or cut open at the end) never shows as code or JSON; it becomes a plain label (« Liste de tâches · 4 étapes »,
 * « Tableau · Défauts », « Choix : Quelle base ? »), and the hidden ones (title, notes, reactions) vanish.
 */
object PlainPreview {
    data class Labels(
        val tasks: String, val steps: String, val table: String, val choice: String, val form: String, val list: String,
        val code: String, val chart: String, val images: String, val link: String, val progress: String, val report: String,
        val plan: String, val card: String,
        /** Between a kind and its title: « · » in Latin scripts, « — » in Arabic (never a dot beside Arabic text). */
        val sep: String = SEP_DOT,
    )

    private val BY_LANG = mapOf(
        "fr" to Labels("Liste de tâches", "%d étapes", "Tableau", "Choix :", "Formulaire", "Liste", "Code", "Graphique", "Images", "Lien", "Progression", "Compte rendu", "Plan", "Carte"),
        "en" to Labels("Task list", "%d steps", "Table", "Choice:", "Form", "List", "Code", "Chart", "Images", "Link", "Progress", "Report", "Plan", "Card"),
        "es" to Labels("Lista de tareas", "%d pasos", "Tabla", "Elección:", "Formulario", "Lista", "Código", "Gráfico", "Imágenes", "Enlace", "Progreso", "Informe", "Plan", "Tarjeta"),
        "ar" to Labels("قائمة المهام", "%d خطوات", "جدول", "اختيار:", "نموذج", "قائمة", "رمز", "رسم بياني", "صور", "رابط", "التقدم", "تقرير", "خطة", "بطاقة", sep = " — "),
        "hi" to Labels("कार्य सूची", "%d चरण", "तालिका", "चुनाव:", "फ़ॉर्म", "सूची", "कोड", "चार्ट", "चित्र", "लिंक", "प्रगति", "रिपोर्ट", "योजना", "कार्ड"),
        "ru" to Labels("Список задач", "шагов: %d", "Таблица", "Выбор:", "Форма", "Список", "Код", "График", "Изображения", "Ссылка", "Прогресс", "Отчёт", "План", "Карточка"),
        "zh" to Labels("任务列表", "%d 个步骤", "表格", "选择：", "表单", "清单", "代码", "图表", "图片", "链接", "进度", "报告", "计划", "卡片"),
    )

    fun labels(locale: java.util.Locale = java.util.Locale.getDefault()): Labels = BY_LANG[locale.language] ?: BY_LANG.getValue("en")

    private val HIDDEN = setOf("outlaw-title", "outlaw-vecu", "outlaw-lecon", "outlaw-react", "outlaw-memory", "outlaw-wake")
    private val CLOSED = Regex("`{2,3}[ \\t]*(outlaw-[A-Za-z0-9_-]+)[ \\t]*\\n?([\\s\\S]*?)`{2,3}")
    private val OPEN = Regex("`{2,3}[ \\t]*(outlaw-[A-Za-z0-9_-]+)[\\s\\S]*$")

    /** [text] with every outlaw-* fence replaced by its plain label (or removed when hidden). */
    fun of(text: String, l: Labels = labels()): String {
        if (!text.contains("outlaw-")) return text
        var out = CLOSED.replace(text) { m -> label(m.groupValues[1].lowercase(), m.groupValues[2].trim(), l)?.let { " $it " } ?: " " }
        out = OPEN.replace(out) { m -> label(m.groupValues[1].lowercase(), m.value.substringAfter(m.groupValues[1]).trim().trimEnd('`'), l)?.let { " $it " } ?: " " }
        return out.replace(Regex("[ \\t]+"), " ").replace(Regex(" *\\n *"), "\n").trim()
    }

    /** One line for a preview: labels, no markdown markers, whitespace folded, cut at [max]. */
    fun line(text: String, max: Int = 120, l: Labels = labels()): String {
        val s = of(text, l).replace(Regex("[*_`#>]+"), "").replace(Regex("\\s+"), " ").trim()
        return if (s.length > max) s.take(max - 1).trimEnd() + "…" else s
    }

    private fun label(lang: String, body: String, l: Labels): String? {
        if (lang in HIDDEN) return null
        val o = runCatching { JSONObject(body) }.getOrNull()
        fun t(k: String) = o?.optString(k)?.takeIf { it.isNotBlank() }
        fun dot(a: String, b: String?) = if (b.isNullOrBlank()) a else a + l.sep + b
        return when (lang) {
            "outlaw-tasks" -> {
                val n = o?.optJSONArray("items")?.length() ?: Regex("\"items\"\\s*:\\s*\\[([^\\]]*)").find(body)?.groupValues?.get(1)?.split("\",")?.size
                dot(l.tasks, t("title") ?: n?.let { String.format(l.steps, it) })
            }
            "outlaw-report" -> dot(l.report, t("title"))
            "outlaw-plan" -> dot(l.plan, t("title"))
            "outlaw-ui" -> {
                val b = o?.optJSONArray("blocks")?.optJSONObject(0) ?: o
                val type = b?.optString("type").orEmpty()
                val title = b?.optString("title")?.takeIf { it.isNotBlank() }
                when (type) {
                    "table" -> dot(l.table, title)
                    "buttons" -> if (title != null) "${l.choice} $title" else l.choice.trimEnd(':', '：', ' ')
                    "form" -> dot(l.form, title)
                    "checklist", "steps" -> dot(l.list, title)
                    "code" -> dot(l.code, title ?: b?.optString("lang")?.takeIf { it.isNotBlank() })
                    "chart" -> dot(l.chart, title)
                    "images" -> dot(l.images, title ?: b?.optJSONArray("images")?.length()?.toString())
                    "link" -> dot(l.link, title ?: b?.optString("url")?.substringAfter("://")?.substringBefore('/'))
                    "progress" -> dot(l.progress, title ?: b?.optString("label")?.takeIf { it.isNotBlank() })
                    else -> title ?: l.card
                }
            }
            else -> t("title") ?: l.card
        }
    }
}
