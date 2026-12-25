package com.jarves.mh.outlaw.smartui

import org.json.JSONObject

/**
 * OUTLAW 0.2.2 C (Guest 2026-11-03 13:52: « ta fonctionnalité interface intelligente est trop limitée, ne fait pas comme
 * ChatGPT, les trucs créés ne sont pas jolis »): the `outlaw-ui` blocks added after [SmartUi]'s first catalogue — code with
 * « Copier », an image grid, a link preview, a progress bar. Same rules as [SmartUi]: data only, bounded, cleaned; an
 * unknown or broken block is null (the fence then shows as text). The form gains date, time and segmented fields
 * ([SmartUi.FormField.style]) and the choice buttons a multi-select (« Valider (N) », [SmartUi.Buttons.multi]).
 */
object SmartUiMore {
    const val MAX_CODE = 6_000
    const val MAX_IMAGES = 9

    data class Code(override val title: String?, val language: String?, val code: String) : SmartUi.Block
    data class Image(val src: String, val caption: String?)
    data class Images(override val title: String?, val images: List<Image>) : SmartUi.Block
    data class Link(override val title: String?, val url: String, val site: String, val description: String?) : SmartUi.Block
    /** [value] in 0..1; [label] is what is being done (« Compilation »), [detail] an optional « 3 / 8 ». */
    data class Progress(override val title: String?, val value: Double, val label: String?, val detail: String?) : SmartUi.Block

    /** The new blocks, or null (unknown type or broken data). */
    fun block(o: JSONObject): SmartUi.Block? {
        val title = SmartUi.textOf(o, "title")
        return when (o.optString("type")) {
            "code" -> {
                val raw = o.optString("code", "").takeIf { it.isNotBlank() } ?: return null
                if (raw.length > MAX_CODE) return null
                val code = raw.replace("\r\n", "\n").filter { it == '\n' || it == '\t' || it >= ' ' }
                Code(title, SmartUi.textOf(o, "lang")?.take(20) ?: SmartUi.textOf(o, "language")?.take(20), code.trimEnd())
            }
            "images", "image_grid", "gallery" -> {
                val a = o.optJSONArray("images") ?: return null
                val list = (0 until minOf(a.length(), MAX_IMAGES)).mapNotNull { i ->
                    when (val v = a.opt(i)) {
                        is String -> src(v)?.let { Image(it, null) }
                        is JSONObject -> src(v.optString("src", v.optString("url", v.optString("path", ""))))?.let { Image(it, SmartUi.textOf(v, "caption")) }
                        else -> null
                    }
                }
                if (list.isEmpty()) null else Images(title, list)
            }
            "link" -> {
                val url = o.optString("url", "").trim()
                val host = hostOf(url) ?: return null
                Link(title ?: host, url, SmartUi.textOf(o, "site") ?: host, SmartUi.textOf(o, "description"))
            }
            "progress" -> {
                val raw = o.optDouble("value", Double.NaN)
                val v = when {
                    !raw.isFinite() -> return null
                    raw > 1.0 -> raw / 100.0
                    else -> raw
                }.coerceIn(0.0, 1.0)
                Progress(title, v, SmartUi.textOf(o, "label"), SmartUi.textOf(o, "detail"))
            }
            else -> null
        }
    }

    /** An image source the app may draw: an https URL, or a path (the agent's workspace, resolved by the view). */
    /** A picture the widget loads itself (https); anything else is a local file the chat's media plan draws. */
    fun isRemote(src: String): Boolean = src.startsWith("https://") || src.startsWith("http://")

    private fun src(s: String): String? {
        val t = s.trim()
        if (t.isEmpty() || t.length > 500 || '\u0000' in t) return null
        return when {
            t.startsWith("https://") || t.startsWith("http://") -> t
            t.startsWith("/") || t.startsWith("./") || Regex("^[\\w.-]+(/[\\w .-]+)*\\.(png|jpe?g|webp|gif)$", RegexOption.IGNORE_CASE).matches(t) -> t
            else -> null
        }
    }

    fun hostOf(url: String): String? = runCatching {
        val u = java.net.URI(url)
        u.host?.takeIf { (u.scheme == "https" || u.scheme == "http") && it.isNotBlank() }?.removePrefix("www.")
    }.getOrNull()

    /** A multi-select answer: « [outlaw-ui:id] Kotlin, Swift ». */
    fun answer(b: SmartUi.Buttons, picked: List<SmartUi.Option>): String =
        SmartUi.answerHead(b.id) + " " + picked.joinToString(", ") { it.label }

    /** The 0.2.2 additions to the agent's rules ([SmartUi.NOTE]): one short example each. */
    val NOTE_MORE: String = """
        More types: code {title, lang, code} (shown with « Copier ») · images {title, images:[{src, caption}]} (https or a workspace path; a grid) · link {url, title, site, description} (a preview card) · progress {title, label, value:0-1, detail}. buttons take "multi":true for a multi-select (the person ticks several, then « Valider (N) »). form fields also take kind "date" (YYYY-MM-DD), "time" (HH:MM) and "segmented" (2-4 short options in one control). Examples:
        {"v":1,"type":"code","title":"Build","lang":"bash","code":"./gradlew assembleDebug"}
        {"v":1,"type":"images","title":"Écrans","images":[{"src":"shots/home.png","caption":"Accueil"}]}
        {"v":1,"type":"link","url":"https://kotlinlang.org/docs/coroutines-overview.html","title":"Coroutines","site":"Kotlin"}
        {"v":1,"type":"progress","title":"Tests","label":"Tests unitaires","value":0.6,"detail":"36 / 60"}
        {"v":1,"type":"buttons","id":"langs","title":"Quelles langues ?","multi":true,"options":[{"id":"fr","label":"Français"},{"id":"en","label":"Anglais"}]}
        {"v":1,"type":"form","id":"rdv","title":"Rendez-vous","fields":[{"id":"d","label":"Date","kind":"date"},{"id":"h","label":"Heure","kind":"time"},{"id":"m","label":"Mode","kind":"segmented","options":["Visio","Sur place"]}]}
    """.trimIndent()
}
