package com.jarves.mh.ui.math

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.MarkdownText
import com.jarves.mh.ui.ScreenshotFrame
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * 0.2.5 (Guest 6 nov. 10:55, x-refs/guest-bugs-025: the group room showed `$\Delta t = \frac{1}{60}\,\text{s}$` raw):
 * math is drawn in every chat by a real renderer (KaTeX fonts, MIT), and when a formula is not drawn its plain form is
 * clean text — « Δt = 1/60 s », « ≈ 16,67 ms », « 4 × 1/240 s », « < 0,1 % ».
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V025MathTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun n(s: String) = s.replace('\u202F', ' ').replace('\u00A0', ' ')
    private fun texts(): List<String> = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().flatMap { nd -> nd.config[SemanticsProperties.Text].map { it.text } }

    @Test fun guestsFormulasHaveACleanPlainForm() {
        assertEquals("Δt = 1/60 s", n(MathSpans.plain("\\Delta t = \\frac{1}{60}\\,\\text{s}")))
        assertEquals("≈ 16,67 ms", n(MathSpans.plain("\\approx 16{,}67\\,\\text{ms}")))
        assertEquals("4 × 1/240 s", n(MathSpans.plain("4 \\times \\frac{1}{240}\\,\\text{s}")))
        assertEquals("< 0,1 %", n(MathSpans.plain("< 0{,}1\\,\\%")))
        // As written in Guest's room (salon-mariner-latex.jpg): \text{ s} with its own space.
        assertEquals("Δt = 1/60 s", n(MathSpans.plain("\\Delta t = 1/60\\text{ s}")))
        assertEquals("4 × 1/240 s", n(MathSpans.plain("4 \\times 1/240\\text{ s}")))
        assertEquals("x² + y₁", MathSpans.plain("x^2 + y_1"))
        assertEquals("√(a+b)", MathSpans.plain("\\sqrt{a+b}"))
        assertEquals("(a+b)/2", MathSpans.plain("\\frac{a+b}{2}"))
    }

    @Test fun theRendererReadsTeXSpacingAndInlineStyle() {
        // salon-calculs 1st render: « Δ t » with a space, and an inline fraction running into the line above.
        assertEquals("\\Delta{}t = \\frac{1}{60}\\,\\text{ s}", forRenderer("\\Delta t = \\frac{1}{60}\\,\\text{ s}", inline = false))
        assertEquals("\\textstyle \\approx{}16", forRenderer("\\approx 16", inline = true))
    }

    @Test fun dollarsAreMathOnlyInThePandocSense() {
        assertFalse(MathSpans.hasMath("Ça coûte 5 $ et 10 $ avec livraison."))
        assertFalse(MathSpans.hasMath("Between \$5 and \$10 a month"))
        val segs = MathSpans.split("Le pas vaut \$\\Delta t = \\frac{1}{60}\$ ici.")
        assertEquals(3, segs.size)
        assertEquals(MathSpans.Math("\\Delta t = \\frac{1}{60}", false), segs[1])
        assertEquals(MathSpans.Math("E = mc^2", true), MathSpans.split("\$\$E = mc^2\$\$").single())
        assertEquals(MathSpans.Math("a+b", false), MathSpans.split("\\(a+b\\)").single())
        assertEquals(MathSpans.Math("a+b", true), MathSpans.split("\\[a+b\\]").single())
        assertEquals("Δt = 1/60 s par image", n(MathSpans.plainText("\$\\Delta t = \\frac{1}{60}\\,\\text{s}\$ par image")))
    }

    @Test fun aChatMessageNeverShowsRawLatex() {
        val msg = "Le pas fixe : \$\\Delta t = \\frac{1}{60}\\,\\text{s}\$, soit \$\\approx 16{,}67\\,\\text{ms}\$.\n\n\$\$4 \\times \\frac{1}{240}\\,\\text{s}\$\$"
        compose.setContent { ScreenshotFrame(true) { MarkdownText(msg) } }
        compose.waitForIdle()
        val all = texts().joinToString(" | ")
        assertFalse("no raw LaTeX on screen: $all", all.contains("\\frac") || all.contains("\\Delta") || all.contains("$"))
        assertTrue("its plain form is what TalkBack reads: $all", n(all).contains("Δt = 1/60 s"))
        assertEquals("the display formula is its own block", 1,
            compose.onAllNodes(hasTestTag(MATH_BLOCK_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        val code = File(main, "java/com/jarves/mh/ui/MarkdownText.kt").readText()
        assertTrue("the chat text asks for drawn formulas", code.contains("mathInlineContent(") && code.contains("MathBlock("))
        val render = File(main, "java/com/jarves/mh/ui/math/MathRender.kt").readText()
        assertTrue("a real renderer draws the formulas", render.contains("rememberLatexMeasurer(") && render.contains("Latex(latex"))
    }
}
