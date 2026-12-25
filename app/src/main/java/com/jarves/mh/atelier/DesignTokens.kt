package com.jarves.mh.atelier

import androidx.compose.runtime.Immutable
import org.json.JSONObject

/**
 * Atelier (level 1): the runtime design tokens — colours, typography, shape, spacing and a few layout switches — read
 * from `theme.json` in app storage and applied live through the Compose theme ([com.jarves.mh.ui.theme.PocketTheme]).
 * EVERY field is optional: an absent field means « the shipped look », so [DEFAULT] (an empty object) IS the current
 * design and a redesign only has to say what it changes. Colours are overrides of [com.jarves.mh.ui.theme.OutlawColors]
 * roles by name (generic roles, no brand colour baked in here). Pure; parsed and validated by [DesignTokensSchema].
 */
@Immutable
data class DesignTokens(
    /** Role name ([DesignTokensSchema.COLOR_ROLES]) → 0xAARRGGBB, applied over the dark palette. */
    val darkColors: Map<String, Long> = emptyMap(),
    /** Same for the light palette. */
    val lightColors: Map<String, Long> = emptyMap(),
    /** Multiplies every sp size (on top of the person's system font size). */
    val fontScale: Float = 1f,
    val fontFamily: FontChoice = FontChoice.INTER,
    /** Multiplies the corner radii (pill buttons stay pills). 0 = square corners. */
    val radiusScale: Float = 1f,
    /** Scales the spacing grid (gutters, gaps, paddings); touch targets and row heights never shrink. */
    val density: SpacingDensity = SpacingDensity.STANDARD,
    /** Labels under the tab bar icons (off = icons only; TalkBack still reads the label). */
    val tabBarLabels: Boolean = true,
) {
    val isDefault: Boolean get() = this == DEFAULT

    companion object {
        val DEFAULT = DesignTokens()
    }
}

enum class FontChoice(val id: String) {
    /** The shipped UI face. */
    INTER("inter"),
    /** The phone's own UI font. */
    SYSTEM("system"),
    SERIF("serif"),
    MONO("mono");

    companion object {
        fun of(id: String): FontChoice? = entries.firstOrNull { it.id == id }
    }
}

enum class SpacingDensity(val id: String, val scale: Float) {
    COMPACT("compact", 0.85f),
    STANDARD("standard", 1f),
    COMFORTABLE("comfortable", 1.15f);

    companion object {
        fun of(id: String): SpacingDensity? = entries.firstOrNull { it.id == id }
    }
}

/** The JSON shape of `theme.json` (schema 1), strict: an unknown key or an out-of-range value is an error, never ignored. */
object DesignTokensSchema {
    const val SCHEMA = 1

    /** The [com.jarves.mh.ui.theme.OutlawColors] roles a theme may override (every colour field, by its Kotlin name). */
    val COLOR_ROLES: List<String> = listOf(
        "background", "surface", "surfaceRaised", "surfaceOverlay", "border", "borderStrong",
        "textPrimary", "textSecondary", "textTertiary", "textDisabled",
        "accent", "onAccent", "accentText", "accentContainer", "primary", "onPrimary", "send", "onSend",
        "success", "warning", "danger", "info",
        "diffAddText", "diffAddBackground", "diffDelText", "diffDelBackground", "diffLineNumber", "codeBackground",
        "needsYouDot", "pendingBorder", "composerBorder",
    )

    val FONT_SCALE = 0.85f..1.4f
    val RADIUS_SCALE = 0f..2f
    private val TOP = setOf("schema", "colors", "typography", "shape", "spacing", "layout")
    private val HEX = Regex("^#(?:[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

    sealed interface Parsed {
        data class Ok(val tokens: DesignTokens) : Parsed
        data class Invalid(val errors: List<String>) : Parsed
    }

    /** `"#RRGGBB"` (opaque) or `"#AARRGGBB"` → 0xAARRGGBB; null when malformed. */
    fun parseColor(s: String): Long? {
        if (!HEX.matches(s)) return null
        val v = s.substring(1).toLong(16)
        return if (s.length == 7) 0xFF000000L or v else v
    }

    fun formatColor(argb: Long): String =
        if ((argb ushr 24) == 0xFFL) "#%06X".format(argb and 0xFFFFFF) else "#%08X".format(argb and 0xFFFFFFFFL)

    fun parse(text: String): Parsed {
        val o = try {
            JSONObject(text)
        } catch (e: org.json.JSONException) {
            return Parsed.Invalid(listOf("JSON illisible : ${e.message.orEmpty().take(120)}"))
        }
        val errors = ArrayList<String>()
        o.keys().asSequence().filter { it !in TOP }.forEach { errors += "clé inconnue : $it" }
        if (o.has("schema") && o.opt("schema") != SCHEMA) errors += "schema doit valoir $SCHEMA"
        var dark: Map<String, Long> = emptyMap()
        var light: Map<String, Long> = emptyMap()
        obj(o, "colors", errors)?.let { c ->
            c.keys().asSequence().filter { it != "dark" && it != "light" }.forEach { errors += "colors : clé inconnue « $it » (dark ou light)" }
            dark = colors(c, "dark", errors)
            light = colors(c, "light", errors)
        }
        var fontScale = 1f
        var family = FontChoice.INTER
        obj(o, "typography", errors)?.let { t ->
            unknown(t, "typography", setOf("scale", "family"), errors)
            if (t.has("scale")) fontScale = number(t, "typography.scale", FONT_SCALE, errors) ?: 1f
            if (t.has("family")) {
                val id = t.opt("family") as? String
                family = id?.let(FontChoice::of) ?: FontChoice.INTER.also {
                    errors += "typography.family doit être l’un de ${FontChoice.entries.joinToString { it.id }}"
                }
            }
        }
        var radius = 1f
        obj(o, "shape", errors)?.let { s ->
            unknown(s, "shape", setOf("radiusScale"), errors)
            if (s.has("radiusScale")) radius = number(s, "shape.radiusScale", RADIUS_SCALE, errors) ?: 1f
        }
        var density = SpacingDensity.STANDARD
        obj(o, "spacing", errors)?.let { s ->
            unknown(s, "spacing", setOf("density"), errors)
            if (s.has("density")) {
                val id = s.opt("density") as? String
                density = id?.let(SpacingDensity::of) ?: SpacingDensity.STANDARD.also {
                    errors += "spacing.density doit être l’un de ${SpacingDensity.entries.joinToString { it.id }}"
                }
            }
        }
        var labels = true
        obj(o, "layout", errors)?.let { l ->
            // Outlaw 0.1.1 final (Guest): the home's « Découvrir » row is gone; a theme saved with « homeDiscover » still
            // loads (the key is accepted and has no effect).
            unknown(l, "layout", setOf("tabBarLabels", "homeDiscover"), errors)
            if (l.has("tabBarLabels")) labels = bool(l, "layout.tabBarLabels", errors) ?: true
        }
        if (errors.isNotEmpty()) return Parsed.Invalid(errors)
        return Parsed.Ok(DesignTokens(dark, light, fontScale, family, radius, density, labels))
    }

    /** Canonical JSON: only what differs from the shipped look, keys in a fixed order (stable diffs). */
    fun toJson(t: DesignTokens): String {
        val o = JSONObject().put("schema", SCHEMA)
        if (t.darkColors.isNotEmpty() || t.lightColors.isNotEmpty()) {
            val c = JSONObject()
            fun put(name: String, m: Map<String, Long>) {
                if (m.isEmpty()) return
                val p = JSONObject()
                COLOR_ROLES.filter { it in m }.forEach { p.put(it, formatColor(m.getValue(it))) }
                c.put(name, p)
            }
            put("dark", t.darkColors)
            put("light", t.lightColors)
            o.put("colors", c)
        }
        if (t.fontScale != 1f || t.fontFamily != FontChoice.INTER) {
            val ty = JSONObject()
            if (t.fontScale != 1f) ty.put("scale", t.fontScale.toDouble())
            if (t.fontFamily != FontChoice.INTER) ty.put("family", t.fontFamily.id)
            o.put("typography", ty)
        }
        if (t.radiusScale != 1f) o.put("shape", JSONObject().put("radiusScale", t.radiusScale.toDouble()))
        if (t.density != SpacingDensity.STANDARD) o.put("spacing", JSONObject().put("density", t.density.id))
        if (!t.tabBarLabels) o.put("layout", JSONObject().put("tabBarLabels", false))
        return o.toString(2) + "\n"
    }

    private fun obj(o: JSONObject, key: String, errors: MutableList<String>): JSONObject? {
        if (!o.has(key)) return null
        return o.opt(key) as? JSONObject ?: null.also { errors += "$key doit être un objet" }
    }

    private fun unknown(o: JSONObject, where: String, allowed: Set<String>, errors: MutableList<String>) {
        o.keys().asSequence().filter { it !in allowed }.forEach { errors += "$where : clé inconnue « $it »" }
    }

    private fun colors(c: JSONObject, side: String, errors: MutableList<String>): Map<String, Long> {
        val p = obj(c, side, errors) ?: return emptyMap()
        val out = LinkedHashMap<String, Long>()
        p.keys().asSequence().forEach { role ->
            if (role !in COLOR_ROLES) {
                errors += "colors.$side : rôle inconnu « $role »"
                return@forEach
            }
            val v = p.opt(role) as? String
            val argb = v?.let(::parseColor)
            if (argb == null) errors += "colors.$side.$role : « ${v ?: p.opt(role)} » n’est pas une couleur #RRGGBB ou #AARRGGBB"
            else out[role] = argb
        }
        return out
    }

    private fun number(o: JSONObject, where: String, range: ClosedFloatingPointRange<Float>, errors: MutableList<String>): Float? {
        val key = where.substringAfterLast('.')
        val n = (o.opt(key) as? Number)?.toFloat()
        if (n == null || n.isNaN()) { errors += "$where doit être un nombre"; return null }
        if (n !in range) { errors += "$where doit être entre ${range.start} et ${range.endInclusive} (reçu $n)"; return null }
        return n
    }

    private fun bool(o: JSONObject, where: String, errors: MutableList<String>): Boolean? =
        o.opt(where.substringAfterLast('.')) as? Boolean ?: null.also { errors += "$where doit être true ou false" }
}
