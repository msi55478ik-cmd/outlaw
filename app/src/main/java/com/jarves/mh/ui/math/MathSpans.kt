package com.jarves.mh.ui.math

/**
 * 0.2.5 (Guest 6 nov. 10:55, x-refs/guest-bugs-025: « les calculs ne sont pas rendus », raw LaTeX in the group room):
 * where the math is in a message, and its clean plain-text form when it is not drawn (TalkBack, copy, a formula the
 * renderer cannot parse). `$$…$$` and `\[…\]` are display math, `$…$` and `\(…\)` inline. A `$` is math only in the
 * pandoc sense — no space right after the opening one, none right before the closing one, and the closing one not
 * followed by a digit — so « 5 $ et 10 $ » or « $5 and $10 » stay text.
 */
/** The test tag of a display formula's block. */
const val MATH_BLOCK_TAG = "md_math_block"

/** The id prefix of an inline formula's placeholder in an [androidx.compose.ui.text.AnnotatedString]. */
const val MATH_INLINE_PREFIX = "outlaw-math:"

object MathSpans {
    sealed interface Seg
    data class Text(val text: String) : Seg
    data class Math(val tex: String, val display: Boolean) : Seg

    fun hasMath(s: String): Boolean = split(s).any { it is Math }

    /** The formula that starts at [i] and the index just after it, or null when [i] does not open math. */
    fun matchAt(s: String, i: Int): Pair<Math, Int>? {
        if (i >= s.length) return null
        val c = s[i]
        if (c == '\\' && i + 1 < s.length && (s[i + 1] == '[' || s[i + 1] == '(')) {
            val close = if (s[i + 1] == '[') "\\]" else "\\)"
            val end = s.indexOf(close, i + 2)
            if (end > i + 2 && s.substring(i + 2, end).isNotBlank()) return Math(s.substring(i + 2, end).trim(), s[i + 1] == '[') to end + 2
            return null
        }
        if (c != '$') return null
        if (i > 0 && s[i - 1] == '\\') return null
        if (i + 1 < s.length && s[i + 1] == '$') {
            val end = s.indexOf("$$", i + 2)
            if (end > i + 2 && s.substring(i + 2, end).isNotBlank()) return Math(s.substring(i + 2, end).trim(), true) to end + 2
            return null
        }
        if (i + 1 >= s.length || s[i + 1].isWhitespace()) return null
        var j = i + 1
        while (j < s.length) {
            val d = s[j]
            if (d == '\n' && j + 1 < s.length && s[j + 1] == '\n') return null
            if (d == '\\') { j += 2; continue }
            if (d == '$') {
                val okBefore = !s[j - 1].isWhitespace()
                val okAfter = j + 1 >= s.length || !s[j + 1].isDigit()
                if (okBefore && okAfter && j > i + 1) return Math(s.substring(i + 1, j), false) to j + 1
                return null
            }
            j++
        }
        return null
    }

    fun split(s: String): List<Seg> {
        if (s.indexOf('$') < 0 && s.indexOf('\\') < 0) return listOf(Text(s))
        val out = ArrayList<Seg>()
        val buf = StringBuilder()
        fun flush() { if (buf.isNotEmpty()) { out += Text(buf.toString()); buf.clear() } }
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length && s[i + 1] == '$') { buf.append('$'); i += 2; continue }
            val m = matchAt(s, i)
            if (m != null) { flush(); out += m.first; i = m.second; continue }
            buf.append(s[i]); i++
        }
        flush()
        return out
    }

    /** The whole message with each formula in its plain form (« Δt = 1/60 s »). */
    fun plainText(s: String): String = split(s).joinToString("") { seg ->
        when (seg) { is Text -> seg.text; is Math -> plain(seg.tex) }
    }

    private val SYMBOLS = mapOf(
        "Delta" to "Δ", "delta" to "δ", "alpha" to "α", "beta" to "β", "gamma" to "γ", "Gamma" to "Γ", "epsilon" to "ε",
        "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "Theta" to "Θ", "kappa" to "κ", "lambda" to "λ",
        "Lambda" to "Λ", "mu" to "µ", "nu" to "ν", "xi" to "ξ", "pi" to "π", "Pi" to "Π", "rho" to "ρ", "sigma" to "σ",
        "Sigma" to "Σ", "tau" to "τ", "phi" to "φ", "varphi" to "φ", "Phi" to "Φ", "chi" to "χ", "psi" to "ψ", "Psi" to "Ψ",
        "omega" to "ω", "Omega" to "Ω", "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓",
        "approx" to "≈", "simeq" to "≃", "sim" to "∼", "equiv" to "≡", "neq" to "≠", "ne" to "≠", "leq" to "≤", "le" to "≤",
        "geq" to "≥", "ge" to "≥", "ll" to "≪", "gg" to "≫", "lt" to "<", "gt" to ">", "infty" to "∞", "partial" to "∂",
        "nabla" to "∇", "to" to "→", "rightarrow" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐",
        "leftrightarrow" to "↔", "Leftrightarrow" to "⇔", "mapsto" to "↦", "sum" to "Σ", "prod" to "Π", "int" to "∫",
        "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆", "cup" to "∪", "cap" to "∩", "forall" to "∀",
        "exists" to "∃", "emptyset" to "∅", "ldots" to "…", "dots" to "…", "cdots" to "⋯", "circ" to "°", "degree" to "°",
        "prime" to "′", "percent" to "%", "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "propto" to "∝", "hbar" to "ħ",
        "ell" to "ℓ", "quad" to " ", "qquad" to "  ", "lvert" to "|", "rvert" to "|", "vert" to "|", "mid" to "|",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉",
        "log" to "log", "ln" to "ln", "sin" to "sin", "cos" to "cos", "tan" to "tan", "exp" to "exp", "min" to "min",
        "max" to "max", "lim" to "lim", "det" to "det",
    )
    private val TEXTUAL = setOf("text", "mathrm", "mathbf", "mathit", "mathsf", "mathtt", "textbf", "textit", "operatorname", "boldsymbol", "mathbb", "mathcal", "bm", "mbox", "hbox")
    private val DROP = setOf("left", "right", "big", "Big", "bigg", "Bigg", "displaystyle", "textstyle", "limits", "nolimits")
    private const val SUP = "⁰¹²³⁴⁵⁶⁷⁸⁹"
    private const val SUB = "₀₁₂₃₄₅₆₇₈₉"
    private const val NNBSP = '\u202F'

    /** One formula's plain form: « \Delta t = \frac{1}{60}\,\text{s} » → « Δt = 1/60 s ». Never throws. */
    fun plain(tex: String): String = runCatching { Plain(tex).run().replace(Regex(" {2,}"), " ").trim() }.getOrDefault(tex)

    private val SPACED = setOf(
        "times", "cdot", "div", "pm", "mp", "approx", "simeq", "sim", "equiv", "neq", "ne", "leq", "le", "geq", "ge",
        "ll", "gg", "propto", "to", "rightarrow", "Rightarrow", "implies", "leftarrow", "Leftarrow", "iff", "in", "notin",
    )

    private class Plain(val s: String) {
        var i = 0
        fun run(): String { val b = StringBuilder(); while (i < s.length) b.append(atom()); return b.toString() }

        /** A `{…}` group or one atom, as plain text. */
        fun group(): String {
            while (i < s.length && s[i] == ' ') i++
            if (i >= s.length) return ""
            if (s[i] == '{') {
                i++
                val b = StringBuilder()
                while (i < s.length && s[i] != '}') b.append(atom())
                if (i < s.length) i++
                return b.toString()
            }
            return atom()
        }

        fun atom(): String {
            val c = s[i]
            when (c) {
                '{' -> { val g = group(); return if (g == ",") "," else g }
                '}' -> { i++; return "" }
                '^' -> { i++; return script(group(), SUP, "^") }
                '_' -> { i++; return script(group(), SUB, "_") }
                '~' -> { i++; return "\u00A0" }
                '\\' -> return command()
            }
            i++
            return c.toString()
        }

        fun command(): String {
            i++ // the backslash
            if (i >= s.length) return ""
            val c = s[i]
            if (!c.isLetter()) {
                i++
                return when (c) {
                    ',', ':', ';', '>' -> NNBSP.toString()
                    '!' -> ""
                    ' ' -> " "
                    '\\' -> "\n"
                    else -> c.toString() // \% \$ \{ \} \& \#
                }
            }
            val start = i
            while (i < s.length && s[i].isLetter()) i++
            val name = s.substring(start, i)
            // TeX swallows the space after a control word (« \Delta t » is Δt).
            if (i < s.length && s[i] == ' ' && name !in TEXTUAL) i++
            return when {
                name == "frac" || name == "dfrac" || name == "tfrac" -> {
                    val a = group(); val b = group()
                    "${wrap(a)}/${wrap(b)}"
                }
                name == "sqrt" -> {
                    if (i < s.length && s[i] == '[') { val e = s.indexOf(']', i); i = if (e > 0) e + 1 else i + 1 }
                    val a = group(); if (a.length <= 1) "√$a" else "√($a)"
                }
                name in TEXTUAL -> group()
                name in DROP -> ""
                name == "begin" || name == "end" -> { group(); "" }
                // « \approx 16 » reads « ≈ 16 », « 4 \times 1 » « 4 × 1 »: relations and operators keep a space each side.
                name in SPACED -> SYMBOLS[name]?.let { " $it " } ?: name
                else -> SYMBOLS[name] ?: name
            }
        }

        fun wrap(x: String): String {
            val t = x.trim()
            return if (t.length <= 1 || t.all { it.isLetterOrDigit() || it == ',' || it == '.' }) t else "($t)"
        }

        fun script(x: String, table: String, mark: String): String {
            val t = x.trim()
            if (t.isNotEmpty() && t.all { it.isDigit() }) return t.map { table[it - '0'] }.joinToString("")
            if (mark == "^" && t == "-1") return "⁻¹"
            if (mark == "^" && (t == "\u00B0" || t == "°" || t == "circ")) return "°"
            return if (t.length == 1) "$mark$t" else "$mark($t)"
        }
    }
}
