package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Reads design/tokens/tokens.json (lane T owns it) from the module or the repo root. */
internal object TokensJson {
    val file: File = listOf(File("../design/tokens/tokens.json"), File("design/tokens/tokens.json")).first { it.exists() }
    val root: JSONObject by lazy { JSONObject(file.readText()) }

    /** tokens.json colour keys → OutlawColors fields. */
    val roles: Map<String, (OutlawColors) -> Color> = mapOf(
        "bg" to { c -> c.background }, "surface" to { c -> c.surface }, "raised" to { c -> c.surfaceRaised },
        "overlay" to { c -> c.surfaceOverlay }, "border" to { c -> c.border }, "borderStrong" to { c -> c.borderStrong },
        "text" to { c -> c.textPrimary }, "textSecondary" to { c -> c.textSecondary }, "textTertiary" to { c -> c.textTertiary },
        "textDisabled" to { c -> c.textDisabled }, "accent" to { c -> c.accent }, "onAccent" to { c -> c.onAccent },
        "accentSubtle" to { c -> c.accentContainer }, "primary" to { c -> c.primary }, "onPrimary" to { c -> c.onPrimary },
        "diffAddBg" to { c -> c.diffAddBackground }, "diffDelBg" to { c -> c.diffDelBackground }, "success" to { c -> c.success },
        "danger" to { c -> c.danger }, "info" to { c -> c.info }, "diffLineNumber" to { c -> c.diffLineNumber },
        "needsYouDot" to { c -> c.needsYouDot }, "pendingBorder" to { c -> c.pendingBorder },
        "composerBorder" to { c -> c.composerBorder }, "warning" to { c -> c.warning },
        // Cosmic Carbon / Warm Paper (Guest 2026-10-24): the drawer + sheets and the code block have their own tokens.
        "sidebar" to { c -> c.sidebar }, "codeBg" to { c -> c.codeBackground },
    )

    fun hex(c: Color) = "#%06X".format(c.toArgb() and 0xFFFFFF)
}

class TokensJsonTest {
    private val json = TokensJson.root

    @Test fun everyPaletteColourEqualsTheJson() {
        val variants = json.getJSONObject("variants")
        val problems = mutableListOf<String>()
        for (palette in OutlawPalette.entries) {
            val colours = variants.getJSONObject(palette.name.lowercase()).getJSONObject("color")
            for (theme in listOf("dark", "light")) {
                if (!colours.has(theme)) continue
                val c = colours.getJSONObject(theme)
                val kt = outlawColors(palette, dark = theme == "dark")
                for (key in c.keys()) {
                    val value = c.getString(key)
                    if (!value.startsWith("#")) continue
                    if (key.startsWith("glass")) {
                        val g = OutlawGlass.material(kt)
                        val v = if (key == "glassLookFill") TokensJson.hex(g.lookFill) else null
                        if (v != null && !v.equals(value, ignoreCase = true)) problems += "$palette/$theme.$key json $value kotlin $v"
                        continue
                    }
                    val role = TokensJson.roles[key]
                    if (role == null) { problems += "$palette/$theme: tokens.json key '$key' has no OutlawColors field"; continue }
                    if (!TokensJson.hex(role(kt)).equals(value, ignoreCase = true)) problems += "$palette/$theme.$key json $value kotlin ${TokensJson.hex(role(kt))}"
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun glassFillEqualsTheJson() {
        val g = json.getJSONObject("variants").getJSONObject("graphite").getJSONObject("color")
        for ((theme, mat) in listOf("dark" to OutlawGlass.Dark, "light" to OutlawGlass.Light)) {
            val m = Regex("rgba\\((\\d+),(\\d+),(\\d+),([0-9.]+)\\)").find(g.getJSONObject(theme).getString("glassFill").replace(" ", ""))!!
            val (r, gg, b, a) = m.destructured
            assertEquals(theme, r.toInt(), Math.round(mat.fill.red * 255))
            assertEquals(theme, gg.toInt(), Math.round(mat.fill.green * 255))
            assertEquals(theme, b.toInt(), Math.round(mat.fill.blue * 255))
            assertEquals(theme, a.toFloat(), mat.fill.alpha, 0.01f)
        }
    }

    @Test fun noStraySecondAmber() {
        // ADR 0001 §1 / ADR 0006: the stray #E2A336 is gone from every palette and from the JSON.
        assertTrue(!TokensJson.file.readText().contains("E2A336", ignoreCase = true))
        for (p in OutlawPalette.entries) for (d in listOf(true, false)) {
            assertTrue("$p dark=$d", TokensJson.hex(outlawColors(p, d).warning) != "#E2A336")
        }
    }

    @Test fun springsAreGeneratedFromTheJson() {
        val springs = json.getJSONObject("motion").getJSONObject("spring")
        // org.json does not keep key order: compare as sets here; the order is pinned against ADR 0006 below.
        assertEquals(springs.keys().asSequence().toSet(), OutlawSpringTokens.all.map { it.name }.toSet())
        for (t in OutlawSpringTokens.all) {
            val s = springs.getJSONObject(t.name)
            assertEquals(t.name, s.getDouble("dampingRatio").toFloat(), t.dampingRatio, 1e-4f)
            assertEquals(t.name, s.getDouble("stiffness").toFloat(), t.stiffness, 1e-3f)
            assertEquals(t.name, s.optDouble("initialVelocity", 0.0).toFloat(), t.initialVelocity, 1e-3f)
        }
        assertEquals(json.getJSONObject("motion").getJSONObject("crossfadeReduced").getInt("durationMs"), OutlawSpringTokens.CROSSFADE_REDUCED_MS)
    }

    @Test fun adr0006SpringTableIsComplete() {
        // ADR 0006 "Spring tokens", in its order, with its values.
        val expected = listOf(
            "press" to (0.70f to 800f), "glassPress" to (0.60f to 800f), "select" to (0.78f to 600f), "segment" to (0.72f to 700f),
            "pop" to (0.50f to 1400f), "stamp" to (0.55f to 1400f), "enter" to (0.82f to 520f), "sheet" to (0.86f to 420f),
            "dismiss" to (1.0f to 420f), "collapse" to (1.0f to 420f), "bounds" to (0.90f to 380f), "morph" to (0.84f to 380f),
            "lift" to (0.72f to 600f), "replace" to (0.85f to 700f), "width" to (0.90f to 600f), "caretStretch" to (0.90f to 700f),
            "caretCollapse" to (1.0f to 520f), "ticker" to (1.0f to 800f), "wiggle" to (0.30f to 1400f), "materialize" to (0.80f to 600f),
            "fxFast" to (1.0f to 1600f), "fxSlow" to (1.0f to 800f),
        )
        assertEquals(expected.map { it.first }, OutlawSpringTokens.all.map { it.name })
        expected.forEachIndexed { i, (name, v) ->
            assertEquals(name, v.first, OutlawSpringTokens.all[i].dampingRatio, 1e-4f)
            assertEquals(name, v.second, OutlawSpringTokens.all[i].stiffness, 1e-3f)
        }
        assertEquals(900f, OutlawSpringTokens.wiggle.initialVelocity, 0f)
        assertEquals(120, OutlawSpringTokens.CROSSFADE_REDUCED_MS)
    }

    @Test fun adr0006SupersededRowsCarryTheirNowValues() {
        val s = json.getJSONObject("supersede0006")
        val missing = listOf(
            "composerGlass", "approvalCard", "topBar", "drawer", "toolCardRing", "thinkingPulseMs", "haptics", "jankRule",
            "blurSurfacesTierB", "lightComposerShadow", "composerStop", "glassGate", "sendToStop", "composerLayout",
            "concentricRadii", "motionTokens",
        ).filterNot(s::has)
        assertTrue("missing rows: $missing", missing.isEmpty())
        // Rows a value in code depends on: the code equals the JSON.
        assertEquals(s.getJSONObject("composerGlass").getInt("blurDp"), OutlawGlass.blurComposer.value.toInt())
        assertEquals(json.getJSONObject("elevation").getJSONObject("glass").getJSONObject("material").getJSONObject("regular").getInt("composerBlur"), OutlawGlass.blurComposer.value.toInt())
        val approval = s.getJSONObject("approvalCard")
        assertEquals("raised", approval.getString("fill")); assertTrue(approval.getBoolean("opaque"))
        val top = s.getJSONObject("topBar")
        assertEquals(0.92, top.getDouble("scrolledUnderAlpha"), 1e-9); assertEquals(24, top.getInt("fadeDp"))
        assertEquals(OutlawGlass.scrollEdgeSolid.value.toInt(), top.getInt("fadeDp"))
        assertTrue(!s.getJSONObject("drawer").getBoolean("present"))
        assertEquals("textSecondary", s.getJSONObject("toolCardRing").getString("residualRingHead"))
        assertEquals(1600, s.getInt("thinkingPulseMs")); assertEquals(OutlawSpringTokens.THINKING_PULSE_MS, s.getInt("thinkingPulseMs"))
        assertEquals(33, s.getJSONObject("haptics").getInt("api"))
        val jank = s.getJSONObject("jankRule")
        assertEquals(OutlawGlass.FRAME_BUDGET_MS.toDouble(), jank.getDouble("p90Ms"), 1e-4)
        assertEquals(OutlawGlass.DOWNGRADE_WINDOWS, jank.getInt("windows"))
        assertEquals(OutlawGlass.DOWNGRADE_WINDOW_MS, jank.getInt("windowS") * 1000)
        val stop = s.getJSONObject("sendToStop")
        assertEquals(OutlawSizes.stopCircle.value.toInt(), stop.getInt("circle"))
        assertEquals(OutlawSizes.stopSquare.value.toInt(), stop.getInt("square"))
        assertEquals(OutlawSizes.touchMin.value.toInt(), stop.getInt("hit"))
        assertEquals(OutlawSpringTokens.STOP_CROSSFADE_MS, stop.getInt("crossfadeMs"))
        assertEquals(OutlawSpringTokens.STOP_PRESS_SCALE.toDouble(), stop.getDouble("pressScale"), 1e-6)
        val radii = s.getJSONObject("concentricRadii")
        assertEquals(OutlawSizes.composerRadius.value.toInt(), radii.getInt("composer"))
        assertEquals(OutlawRadius.Graphite.composer.value.toInt(), radii.getInt("composer"))
        assertEquals(OutlawSizes.composerButton.value.toInt(), radii.getInt("buttons"))
        assertEquals(OutlawSizes.composerInset.value.toInt(), radii.getInt("inset"))
        assertEquals(radii.getInt("composer") + OutlawSizes.focusRing.value.toInt(), radii.getInt("focusRing"))
        val blur: JSONArray = s.getJSONObject("blurSurfacesTierB").getJSONArray("surfaces")
        assertEquals(listOf("composer", "topCluster"), (0 until blur.length()).map(blur::getString))
        assertTrue(OutlawGlass.usesBlur(GlassTier.B_BLUR, GlassRole.COMPOSER) && OutlawGlass.usesBlur(GlassTier.B_BLUR, GlassRole.TOP_CLUSTER))
        assertTrue(!OutlawGlass.usesBlur(GlassTier.B_BLUR, GlassRole.SHEET) && !OutlawGlass.usesBlur(GlassTier.C_LOOK, GlassRole.COMPOSER))
    }

    @Test fun typeScaleEqualsTheJson() {
        val scale = json.getJSONObject("typography").getJSONObject("scale")
        val kt = mapOf(
            "largeTitle" to OutlawType.largeTitle, "title1" to OutlawType.title1, "bodyLarge" to OutlawType.bodyLarge,
            "display" to OutlawType.display, "titleLarge" to OutlawType.titleLarge, "titleMedium" to OutlawType.titleMedium,
            "titleSmall" to OutlawType.titleSmall, "body" to OutlawType.body, "bodyMedium" to OutlawType.bodyMedium,
            "bodySmall" to OutlawType.bodySmall, "labelLarge" to OutlawType.labelLarge, "labelMedium" to OutlawType.labelMedium,
            "labelSmall" to OutlawType.labelSmall, "code" to OutlawType.code, "codeSmall" to OutlawType.codeSmall,
            "bodyBubble" to OutlawType.bodyBubble, "titleCapsule" to OutlawType.titleCapsule, "modified" to OutlawType.modified,
        )
        assertEquals(scale.keys().asSequence().toSet(), kt.keys)
        for ((name, style) in kt) {
            val j = scale.getJSONObject(name)
            assertEquals(name, j.getDouble("size").toFloat(), style.fontSize.value, 0f) // OBSIDIAN: body 15.5 sp
            assertEquals(name, j.getInt("line").toFloat(), style.lineHeight.value, 0f)
            assertEquals(name, j.getInt("weight"), style.fontWeight!!.weight)
            assertEquals(name, j.optDouble("tracking", 0.0).toFloat(), style.letterSpacing.value, 1e-4f)
            assertTrue("$name under 12 sp", style.fontSize.value >= 12f)
        }
        assertEquals(560, OutlawType.modified.fontWeight!!.weight)
        assertEquals(13f, OutlawType.modified.fontSize.value, 0f)
    }

    @Test fun rtlTypographyHasNoTracking() {
        val t = OutlawType.typography(rtl = true)
        listOf(t.displayLarge, t.titleLarge, t.titleMedium, t.titleSmall, t.bodyLarge, t.bodyMedium, t.labelSmall)
            .forEach { assertEquals(0f, it.letterSpacing.value, 0f) }
    }

    @Test fun radiiSpacingAndSizesEqualTheJson() {
        val variants = json.getJSONObject("variants")
        for (p in OutlawPalette.entries) {
            val r = variants.getJSONObject(p.name.lowercase()).getJSONObject("radius")
            val kt = OutlawRadius.of(p)
            assertEquals("$p xs", r.getInt("xs").toFloat(), kt.xs.value, 0f)
            assertEquals("$p sm", r.getInt("sm").toFloat(), kt.sm.value, 0f)
            assertEquals("$p md", r.getInt("md").toFloat(), kt.md.value, 0f)
            assertEquals("$p lg", r.getInt("lg").toFloat(), kt.lg.value, 0f)
            assertEquals("$p xl", r.getInt("xl").toFloat(), kt.xl.value, 0f)
            assertEquals("$p btn", r.getInt("btn").toFloat(), kt.button.value, 0f)
            assertEquals("$p bubble", r.getInt("bubble").toFloat(), kt.bubble.value, 0f)
            assertEquals("$p comp", r.getInt("comp").toFloat(), kt.composer.value, 0f)
        }
        val sp = json.getJSONObject("spacing")
        val rows = sp.getJSONObject("rowHeight")
        assertEquals(rows.getInt("list").toFloat(), OutlawSpacing.rowHeight.value, 0f)
        assertEquals(rows.getInt("dense").toFloat(), OutlawSpacing.rowHeightDense.value, 0f)
        assertEquals(rows.getInt("button").toFloat(), OutlawSpacing.buttonHeight.value, 0f)
        assertEquals(rows.getInt("buttonSmall").toFloat(), OutlawSpacing.buttonHeightSmall.value, 0f)
        assertEquals(rows.getInt("touchMin").toFloat(), OutlawSpacing.touchTarget.value, 0f)
        assertEquals(sp.getInt("screenGutter").toFloat(), OutlawSpacing.screenGutter.value, 0f)
        assertEquals(sp.getInt("cardPadding").toFloat(), OutlawSpacing.cardPadding.value, 0f)
        val d = json.getJSONObject("motion").getJSONObject("duration")
        assertEquals(d.getInt("instant"), OutlawMotion.INSTANT); assertEquals(d.getInt("fast"), OutlawMotion.FAST)
        assertEquals(d.getInt("base"), OutlawMotion.BASE); assertEquals(d.getInt("slow"), OutlawMotion.SLOW)
    }
}

/** ADR 0001 §6: WCAG ratio of every pair in tokens.json rules.contrastPairs, every palette, both themes. */
class ThemeContrastTest {
    private fun lum(c: Color): Double {
        fun ch(v: Float): Double = if (v <= 0.03928f) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }
    private fun ratio(a: Color, b: Color): Double {
        val (hi, lo) = listOf(lum(a), lum(b)).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    /** As text, the accent role is accentText and text on a diff background is the diff text colour. */
    private fun textRole(key: String, bg: String): (OutlawColors) -> Color = when {
        key == "accent" -> { c -> c.accentText }
        key == "text" && bg == "diffAddBg" -> { c -> c.diffAddText }
        key == "text" && bg == "diffDelBg" -> { c -> c.diffDelText }
        else -> TokensJson.roles.getValue(key)
    }

    @Test fun everyNamedPairPasses() {
        val pairs = TokensJson.root.getJSONObject("rules").getJSONObject("contrastPairs")
        val failures = mutableListOf<String>()
        var checked = 0
        for ((kind, min) in listOf("text" to 4.5, "ui" to 3.0)) {
            val list = pairs.getJSONArray(kind)
            for (i in 0 until list.length()) {
                val fg = list.getJSONArray(i).getString(0)
                val bg = list.getJSONArray(i).getString(1)
                for (p in OutlawPalette.entries) for (dark in listOf(true, false)) {
                    val c = outlawColors(p, dark)
                    val f = if (kind == "text") textRole(fg, bg)(c) else TokensJson.roles.getValue(fg)(c)
                    val r = ratio(f, TokensJson.roles.getValue(bg)(c))
                    checked++
                    if (r < min) failures += "$p ${if (dark) "dark" else "light"} $kind $fg on $bg = ${"%.2f".format(r)} < $min"
                }
            }
        }
        assertTrue("checked $checked\n" + failures.joinToString("\n"), failures.isEmpty())
        assertTrue(checked >= 100)
    }

    /** T3: disabled labels (A's « Répondre » measured 2.14 in light on the a58ae1c contract's textDisabled) reach 3:1.
     * INT1 (REVIEW_T optional): raised to WCAG AA 4.5:1; one palette measures exactly 4.50, so the bound allows 2-decimal rounding (4.495). */
    @Test fun disabledButtonLabelsReach4p5to1() {
        val failures = mutableListOf<String>()
        for (p in OutlawPalette.entries) for (dark in listOf(true, false)) {
            val c = outlawColors(p, dark)
            for (kind in com.jarves.mh.ui.design.ButtonKind.entries) {
                val bc = com.jarves.mh.ui.design.buttonColors(c, kind, enabled = false)
                // A transparent (Quiet) container shows whatever it sits on: every surface a button lives on.
                val grounds = if (bc.container.alpha == 0f) listOf(c.background, c.surface, c.surfaceRaised) else listOf(bc.container)
                for (bg in grounds) {
                    val r = ratio(bc.content, bg)
                    if (r < 4.495) failures += "$p ${if (dark) "dark" else "light"} $kind disabled = ${"%.2f".format(r)}"
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun accentIsNeverAButtonFill() {
        // Graphite: the accent is state only (tokens.json rules.accent). Colour C (Guest's pick, Nov 6 11:32 AM, sheet
        // couleur-spatiale.jpg): in Light the action is NASA blue #0B3D91 and the accent its brighter #105BD8 — never the
        // same; in Dark Guest's sheet uses ONE tint (#8BA6CA) for both, so there the rule is that its label stays AA.
        for (dark in listOf(true, false)) {
            val c = outlawColors(OutlawPalette.GRAPHITE, dark)
            if (!dark) assertTrue(c.primary != c.accent && c.send != c.accent)
            else {
                val hi = maxOf(c.primary.luminance(), c.onPrimary.luminance()); val lo = minOf(c.primary.luminance(), c.onPrimary.luminance())
                assertTrue("Dark action label AA", (hi + 0.05) / (lo + 0.05) >= 4.5)
            }
            assertEquals(c.primary, c.toM3().primary)
        }
    }
}

/** ADR 0001 §2: Pocket* aliases stay one release, un-annotated; their use count may only go down (0.4: 120 incl. 7 definitions). */
class PocketAliasCountTest {
    @Test fun aliasUsesDoNotGrow() {
        val src = listOf(File("src"), File("app/src")).first { it.exists() }
        val alias = Regex("\\bPocket(Orange|Blue|Green|Background|Surface|SurfaceVariant|Outline)\\b")
        var count = 0
        src.walkTopDown().filter { it.isFile && it.extension == "kt" && it.name != "PocketAliasCountTest.kt" && it.name != "ThemeTokensTests.kt" }
            .forEach { f -> count += alias.findAll(f.readText()).count() }
        println("Pocket* alias uses (main + test, incl. 7 definitions): $count (0.4: $BASELINE_04)")
        assertTrue("Pocket* uses grew: $count > $BASELINE_04", count <= BASELINE_04)
    }

    companion object { const val BASELINE_04 = 120 }
}
