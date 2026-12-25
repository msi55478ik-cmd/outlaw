package com.jarves.mh.ui.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.GOLDEN_PREFIXES
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass.Verre
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane M's screenshot states (WORK_BREAKDOWN §3 M): glass_composer_B/C × Clair/Équilibré/Teinté, topbar_rest,
 * topbar_scrolled_under, pill_new_B/C, pill_waiting_B/C, settings_verre_*, settings_quality, settings_motion,
 * banc_verre. fr light/dark are goldens under src/test/screenshots (`m_` names); the 1.5× runs are review-only.
 * Tier A is device-only (Backdrop is Java 21 bytecode; the test JVM is 17), so no A state is recorded here.
 * Every shot also runs ScreenshotBase's legibility gate (text vs the pixels around it), i.e. text on glass.
 */
abstract class MGlassShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun m(name: String, checkContrast: Boolean = true, content: @Composable () -> Unit) {
        val full = "${prefix}_m_$name"
        shot(full, dark, checkContrast = checkContrast) { content() }
        if (prefix in GOLDEN_PREFIXES) compose.onRoot().captureRoboImage("src/test/screenshots/$full.png")
    }

    @Composable private fun Over(tier: GlassTier, verre: Verre = Verre.EQUILIBRE, content: @Composable () -> Unit) {
        val state = GlassUiState(tier = tier, verre = verre)
        val backdrop = rememberGlassBackdrop(tier)
        CompositionLocalProvider(LocalGlass provides state, LocalGlassBackdrop provides backdrop) {
            // ScreenshotFrame's Surface propagates min constraints (full screen): fill it with the busy diff.
            Box(Modifier.fillMaxSize()) {
                Column(Modifier.fillMaxSize().glassSource(backdrop, tier)) { repeat(6) { BusyDiff() } }
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp)) { content() }
            }
        }
    }

    private fun composer(tier: GlassTier, verre: Verre) {
        val t = if (verre == Verre.TEINTE) GlassTier.TEINTE_SOLID else tier
        val tierName = if (tier == GlassTier.B_BLUR) "B" else "C"
        m("glass_composer_${tierName}_${verre.name.lowercase()}") { Over(t, verre) { PreviewComposer() } }
    }

    // One setContent per test (compose rule): one state per method.
    @Test fun glassComposerBClair() = composer(GlassTier.B_BLUR, Verre.CLAIR)
    @Test fun glassComposerBEquilibre() = composer(GlassTier.B_BLUR, Verre.EQUILIBRE)
    @Test fun glassComposerBTeinte() = composer(GlassTier.B_BLUR, Verre.TEINTE)
    @Test fun glassComposerCClair() = composer(GlassTier.C_LOOK, Verre.CLAIR)
    @Test fun glassComposerCEquilibre() = composer(GlassTier.C_LOOK, Verre.EQUILIBRE)
    @Test fun glassComposerCTeinte() = composer(GlassTier.C_LOOK, Verre.TEINTE)

    // Scrolled under: the feed text behind the 92 % bar is meant to be covered, so the legibility gate is off for it.
    private fun topbar(under: Boolean) = m(if (under) "topbar_scrolled_under" else "topbar_rest", checkContrast = !under) {
        Box(Modifier.fillMaxWidth().height(200.dp)) {
            Column(Modifier.fillMaxSize().padding(top = if (under) 0.dp else 72.dp)) { repeat(2) { BusyDiff() } }
            GlassTopBar(scrolledUnder = under) {
                Text("momo-api", style = OutlawTheme.type.titleMedium, color = OutlawTheme.colors.textPrimary, modifier = Modifier.padding(16.dp))
            }
        }
    }
    @Test fun topbarRest() = topbar(false)
    @Test fun topbarScrolledUnder() = topbar(true)

    private fun pill(kind: GlassKind, tier: GlassTier) {
        val t = if (tier == GlassTier.B_BLUR) "B" else "C"
        val name = if (kind == GlassKind.PILL_NEW) "pill_new_$t" else "pill_waiting_$t"
        m(name) {
            Over(tier) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                    if (kind == GlassKind.PILL_NEW) GlassPill(kind, "Nouveau", true, {}, icon = com.jarves.mh.ui.design.OutlawIcons.ChevronDown)
                    else GlassPill(kind, "Attend ta réponse", true, {})
                }
            }
        }
    }
    @Test fun pillNewB() = pill(GlassKind.PILL_NEW, GlassTier.B_BLUR)
    @Test fun pillNewC() = pill(GlassKind.PILL_NEW, GlassTier.C_LOOK)
    @Test fun pillWaitingB() = pill(GlassKind.PILL_WAITING, GlassTier.B_BLUR)
    @Test fun pillWaitingC() = pill(GlassKind.PILL_WAITING, GlassTier.C_LOOK)

    @Composable private fun Page(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(OutlawTheme.colors.background).verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) { content() }
    }

    private fun verre(v: Verre) {
        val tier = if (v == Verre.TEINTE) GlassTier.TEINTE_SOLID else GlassTier.B_BLUR
        m("settings_verre_${v.name.lowercase()}") { Page { VerreSettingsContent(VerreSettingsState(v, tier), {}) } }
    }
    @Test fun settingsVerreClair() = verre(Verre.CLAIR)
    @Test fun settingsVerreEquilibre() = verre(Verre.EQUILIBRE)
    @Test fun settingsVerreTeinte() = verre(Verre.TEINTE)
    @Test fun settingsVerreForced() = m("settings_verre_forced") {
        Page { VerreSettingsContent(VerreSettingsState(Verre.CLAIR, GlassTier.TEINTE_SOLID, forcedByHighContrast = true), {}) }
    }

    @Test fun settingsQualityAuto() = m("settings_quality_auto") { Page { GlassQualityContent(GlassQualityState(GlassQuality.AUTO, GlassTier.B_BLUR), {}) } }
    @Test fun settingsQualityComplet() = m("settings_quality_complet") {
        Page { GlassQualityContent(GlassQualityState(GlassQuality.COMPLET, GlassTier.A_LENS, GlassReason.FORCED_COMPLET, completWarning = true), {}) }
    }
    @Test fun settingsMotion() = m("settings_motion") { Page { MotionAccessibilityContent(MotionAccessibilityState(reduceMotion = true, highContrastText = true), {}) } }

    @Test fun bancVerre() {
        val state = BancVerreState(
            scene = BancScene.PARTOUT, tier = GlassTier.B_BLUR, device = "itel P55+", sdk = 33,
            liveFrames = 182, liveP50Ms = 9.4f, liveP90Ms = 14.8f,
            results = listOf(BancMeasurement(BancScene.DEFILEMENT, GlassTier.B_BLUR, 180, 9.1f, 14.2f), BancMeasurement(BancScene.PARTOUT, GlassTier.B_BLUR, 182, 9.4f, 14.8f)),
        )
        m("banc_verre") { BancVerreScreen(state, {}, {}, {}, {}, animate = false) }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class MGlassShotsFrLight : MGlassShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class MGlassShotsFrDark : MGlassShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class MGlassShotsFrLight150 : MGlassShots("fr_light_150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class MGlassShotsFrDark150 : MGlassShots("fr_dark_150", true)
