package com.jarves.mh.ui.math

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hrm.latex.renderer.Latex
import com.hrm.latex.renderer.measure.rememberLatexMeasurer
import com.hrm.latex.renderer.model.LatexConfig
import com.hrm.latex.renderer.model.LatexTheme

/**
 * 0.2.5 (Guest 6 nov. 10:55, « les calculs ne sont pas bons »): math drawn by a real renderer — huarangmeng/latex 1.6.3
 * (MIT, KaTeX metrics and fonts; JLaTeXMath is GPL, rejected; 1.7.0 needs Compose 1.12, not this build). A formula the
 * renderer cannot measure falls back to its plain form (« Δt = 1/60 s »), which is also what TalkBack reads.
 */
private const val INLINE_CONTENT_TAG = "androidx.compose.foundation.text.inlineContent"

private fun config(color: Color, size: TextUnit) = LatexConfig(fontSize = size, theme = LatexTheme.light(color = color))

/**
 * TeX as the renderer should read it: a control word swallows the space after it (« \Delta t » is Δt, not « Δ t »),
 * and an inline formula is set in text style, its fractions the height of a line (KaTeX's inline mode), so it never
 * runs into the line above.
 */
internal fun forRenderer(tex: String, inline: Boolean): String {
    val tight = tex.replace(Regex("""\\([A-Za-z]+) +(?=[A-Za-z0-9(\[])""")) { m ->
        if (m.groupValues[1] in setOf("text", "mathrm", "textrm", "mbox", "operatorname")) m.value else "\\" + m.groupValues[1] + "{}"
    }
    return if (inline) "\\textstyle " + tight else tight
}

/** The drawn formulas of [text] (ids [MATH_INLINE_PREFIX] + TeX), for a Text's `inlineContent`. */
@Composable
fun mathInlineContent(text: AnnotatedString, color: Color, fontSize: TextUnit = 16.sp): Map<String, InlineTextContent> {
    val ids = remember(text) {
        text.getStringAnnotations(INLINE_CONTENT_TAG, 0, text.length).map { it.item }.filter { it.startsWith(MATH_INLINE_PREFIX) }.distinct()
    }
    if (ids.isEmpty()) return emptyMap()
    val cfg = remember(color, fontSize) { config(color, fontSize) }
    val measurer = rememberLatexMeasurer(cfg)
    return remember(ids, measurer, cfg) {
        ids.mapNotNull { id ->
            runCatching { measurer.inlineContent(forRenderer(id.removePrefix(MATH_INLINE_PREFIX), inline = true), cfg, false) }.getOrNull()?.let { id to it }
        }.toMap()
    }
}

/** A display formula ($$…$$, \[…\]) as its own centred block; a wide one scrolls sideways instead of being cut. */
@Composable
fun MathBlock(tex: String, color: Color, fontSize: TextUnit = 18.sp) {
    val plain = remember(tex) { MathSpans.plain(tex) }
    val cfg = remember(color, fontSize) { config(color, fontSize) }
    val measurer = rememberLatexMeasurer(cfg)
    val drawn = remember(tex) { forRenderer(tex, inline = false) }
    val drawable = remember(drawn, measurer) { runCatching { measurer.measure(drawn, cfg, false) != null }.getOrDefault(false) }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag(MATH_BLOCK_TAG)
            .clearAndSetSemantics { contentDescription = plain; text = AnnotatedString(plain) },
        contentAlignment = Alignment.Center,
    ) {
        if (drawable) {
            Box(Modifier.horizontalScroll(rememberScrollState())) { Latex(latex = drawn, config = cfg, isDarkTheme = false) }
        } else {
            Text(plain, color = color)
        }
    }
}
