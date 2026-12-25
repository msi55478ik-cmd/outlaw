package com.jarves.mh.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.firstrun.DownloadPhase
import com.jarves.mh.ui.firstrun.FirstRunRuntimeStep
import com.jarves.mh.ui.firstrun.RuntimeDownloadUi
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX12 (RV-DRFIX10 MUST 1): the first-run download caption was joined in Kotlin as "$pct · $bytes", so Arabic read
 * « ٤٢٪ · 88 MB » with a dot (Arabic zero) beside the number, and GitPanel / the agent-update speed / Files / the Android
 * dashboard / Poste built the same dot in code. Renders the REAL first-run runtime step under each locale and reads its
 * text; the scan checks the named call sites build no « · » literal. RED on 3f049946 and d5924717.
 */
@RunWith(AndroidJUnit4::class)
class UxACodeBuiltJoinRedTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val mb = 1_048_576L

    private fun texts(n: SemanticsNode): List<String> =
        n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.children.flatMap { texts(it) }

    private fun downloadingTexts(): List<String> {
        compose.setContent { ScreenshotFrame(dark = true) { FirstRunRuntimeStep(RuntimeDownloadUi(DownloadPhase.DOWNLOADING, 88 * mb, 212 * mb, 0.1f), 212 * mb, {}) } }
        compose.waitForIdle()
        return texts(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
    }

    @Config(sdk = [35], qualifiers = "ar-w360dp-h806dp-notnight-xhdpi")
    @Test fun arabicDownloadCaptionHasNoDotBesideTheNumber() {
        val all = downloadingTexts()
        assertEquals("no middle dot anywhere on the Arabic download step: $all", emptyList<String>(), all.filter { "\u00b7" in it })
        assertTrue("percent in Arabic digits with « ٪ », then « — », then the bytes: $all", all.any { Regex("""[٠-٩]+٪\S* — """).containsMatchIn(it) })
        // DRFIX14 (DR-DRFIX12 SHOULD N1): the sizes use the same Arabic digits as the percent (Files' formatter), not « 88 MB ».
        assertTrue("sizes in Arabic digits: $all", all.any { Regex("""[٠-٩]+٪\S* — [٠-٩]+\u00a0م\.ب من [٠-٩]+\u00a0م\.ب""").containsMatchIn(it) })
    }

    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
    @Test fun frenchDownloadCaptionKeepsItsDot() {
        val all = downloadingTexts()
        assertTrue("« 42 % · <bytes> » in French: $all", all.any { Regex("""42[\u202f\u00a0]% \u00b7 \S""").containsMatchIn(it) })
    }

    @Test fun theNamedCallSitesBuildNoDotInCode() {
        val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
        val literalDot = Regex(""""[^"\n]*\u00b7[^"\n]*"""")
        val offenders = listOf(
            "design/OutlawProgressBar.kt", "tools/GitPanel.kt", "AgentComponents.kt", "FilesScreen.kt", "AndroidDashboardScreen.kt", "poste/PosteScreen.kt",
        ).flatMap { f ->
            ui.resolve(f).readLines().withIndex()
                .filter { (_, l) -> !l.trimStart().startsWith("//") && !l.trimStart().startsWith("*") && !l.trimStart().startsWith("/*") }
                .filter { (_, l) -> literalDot.containsMatchIn(l) }
                .map { (i, l) -> "$f:${i + 1}: ${l.trim()}" }
        }
        assertEquals(emptyList<String>(), offenders)
    }

    /**
     * DRFIX14 (RV-DRFIX12 SHOULD 1, made permanent): EVERY Kotlin file under ui/ is scanned, not a named few. A « · »
     * literal is either routed through joinSeparator()/joinParts() or listed here with the reason it can't sit beside a
     * digit in Arabic. A stale entry fails too, so the list can't rot. RED on 3f049946 and 3fb96db1 (chat rows).
     */
    private val allowed: List<Triple<String, String, String>> = listOf(
        Triple("PlainPreview.kt", "SEP_DOT = ", "Latin-script join of a preview's kind and title; the Arabic Labels carry « — » (0.2.2 integration)"),
        Triple("CardLog.kt", """.append(" · ").append(card)""", "plain-text bug log copied to the clipboard, not drawn; « Outlaw <version> · <card> » in Latin digits"),
        Triple("GitController.kt", """"GitHub · ${'$'}it"""", "stored project description: brand word, then the repository name"),
        Triple("ProjectImportController.kt", """"Android · Jetpack Compose"""", "fixed brand literal, no digit"),
        Triple("ProjectImportController.kt", """"Android · Kotlin + XML"""", "fixed brand literal, no digit"),
        Triple("RuntimeSetupScreen.kt", """"HTML · CSS · JS · TS"""", "fixed tech tag, no digit"),
        Triple("OutlawEngineWiring.kt", """removeSuffix(" · ")""", "strips a separator, builds none"),
        Triple("GeminiKeySection.kt", """" ····${'$'}it"""", "masked-key bullets, not a separator"),
        Triple("TeDemandeSamples.kt", """".agents/hooks.json · 1 hook"""", "fake data for screenshots and tests only, never wired to the app"),
        Triple("TeDemandeState.kt", """joinToString(" · ")""", "plain data outside composition; preset/engine/model/mission names, none a bare number"),
        Triple("ComposerModels.kt", """"${'$'}{engine.brand} · ${'$'}model"""", "outside composition; brand word before the dot, model id after"),
        Triple("BancVerre.kt", """"Outlaw · Banc verre"""", "developer glass bench: French-only diagnostics, not translated by design"),
        Triple("BancVerre.kt", """appendLine("Appareil : """, "developer glass bench: French-only diagnostics, not translated by design"),
        Triple("BancVerre.kt", """appendLine("${'$'}{sceneId(r.scene)} · """, "developer glass bench: French-only diagnostics, not translated by design"),
        Triple("BancVerre.kt", """"p50 ${'$'}{f(state.liveP50Ms)} · """, "developer glass bench: French-only diagnostics, not translated by design"),
        Triple("BancVerre.kt", """"${'$'}{sceneLabel(r.scene)} · """, "developer glass bench: French-only diagnostics, not translated by design"),
        // 2.0.0-beta2 merges (v2g agents B, v2h connectors): data formats, not drawn separators.
        Triple("AgentRoutines.kt", """removePrefix("${'$'}agentName · ")""", "strips the stored routine-title prefix « <agent> · », builds none"),
        Triple("MyAgentsHost.kt", """agent.name + " · " + name""", "stored schedule title (data, not drawn here): agent name then routine name; read back by AgentRoutines, which strips it"),
        Triple("AgentsHomeB2.kt", """substringBefore(" · ", "")""", "parses the stored role « Titre · description », builds none"),
        Triple("AgentsHomeB2.kt", """r.contains(" · ")""", "parses the stored role « Titre · description », builds none"),
        Triple("CustomConnectorUi.kt", """r.account + " · " + r.detail""", "outside composition (runs on IO): the service's account name and its own words; StatusLine joins it to the head with joinParts()"),
        // 0.1.1 R2 (tool pills): a pattern that strips « · 120 lignes · 4,2 ko » after a path; it reads a dot, builds none.
        Triple("AgentActivity.kt", """.trim(':', '-', '·')""", "0.2.0: trims a stray separator off a step title, builds none"),
        Triple("Wake020.kt", """agentName + " · " + wake.why""", "outside composition (Schedules.add, no composable to call joinParts): the comeback routine's title, the agent's name and its own words; Arabic reads it as a whole"),
        // 0.2.5: a LaTeX symbol table (\cdot is the math dot) and a stored schedule title (data, outside composition).
        Triple("AgentBudget025.kt", """t.meter.split(" · ")""", "splits the meter's own pattern into its three axes (a cap shows only the axes set), builds none"),
        Triple("MathSpans.kt", """"cdot" to "·"""", "LaTeX \\cdot → its math glyph, a symbol of the formula, not a separator"),
        Triple("AgentCardsBridge.kt", """grp.name + " · " + w.name""", "outside composition (Schedules.add): stored title of a room automation, the room's name then the automation's; like Wake020"),
        Triple("ChatScreen.kt", """\s*[·•|]\s*\d.*$""", "tool pill: strips a « · 120 lignes » suffix after a path, builds none"),
    )

    @Test fun everyUiDotIsRoutedOrAllowListed() {
        val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
        val dot = Regex("""\u00b7|\\u00[bB]7""")
        val used = mutableSetOf<Triple<String, String, String>>()
        val offenders = ui.walkTopDown().filter { it.isFile && it.name.endsWith(".kt") }.sortedBy { it.path }.flatMap { f ->
            f.readLines().withIndex()
                .filter { (_, l) -> l.trimStart().let { t -> !t.startsWith("//") && !t.startsWith("*") && !t.startsWith("/*") } }
                .filter { (_, l) -> dot.containsMatchIn(l.substringBefore(" // ")) }
                .filterNot { (_, l) -> allowed.filter { it.first == f.name && it.second in l }.also { used += it }.isNotEmpty() }
                .map { (i, l) -> "${f.relativeTo(ui)}:${i + 1}: ${l.trim()}" }
        }.toList()
        assertEquals("route these through joinSeparator()/joinParts() or allow-list them with a reason", emptyList<String>(), offenders)
        assertEquals("stale allow-list entries", emptyList<Triple<String, String, String>>(), allowed - used)
    }
}
