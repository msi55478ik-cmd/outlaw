package com.jarves.mh.ui.design.ios

import androidx.compose.foundation.background
import org.junit.Assert.assertTrue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.nav.TopTab
import com.jarves.mh.ui.nav.outlawTopLevelTabs
import com.jarves.mh.ui.glass.GlassEffectsRow
import com.jarves.mh.ui.glass.GlassQuality
import com.jarves.mh.ui.glass.GlassReason
import com.jarves.mh.ui.glass.GlassUiState
import com.jarves.mh.ui.glass.LocalGlass
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * DS-LEAD goldens at Android 13 (API 33, Guest's phone): the iOS components on real B-tier glass (Haze blur) over
 * colourful content, light and dark. Names: fr_<light|dark>_ds_<component>.png (GOLDENS.md in the lane's task dir).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class DsLeadShotsBase(private val dark: Boolean) {
    @get:Rule val compose = androidx.compose.ui.test.junit4.v2.createComposeRule()
    private val prefix get() = if (dark) "fr_dark_ds_" else "fr_light_ds_"

    private fun shot(name: String, tier: GlassTier = GlassTier.B_BLUR, reason: GlassReason = GlassReason.PROBE_MISSING, content: @Composable () -> Unit) {
        compose.setContent {
            PocketTheme(themeMode = if (dark) AppThemeMode.DARK else AppThemeMode.LIGHT) {
                CompositionLocalProvider(LocalGlass provides GlassUiState(tier = tier, reason = reason)) {
                    Box(Modifier.fillMaxSize().background(IosColors.groupedBackground(OutlawTheme.colors))) { content() }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$prefix$name.png")
    }

    @Composable
    private fun SettingsLikePage(collapsedList: Boolean, withTabBar: Boolean) {
        val list = rememberLazyListState(initialFirstVisibleItemIndex = if (collapsedList) 1 else 0)
        val bar: (@Composable () -> Unit)? = if (withTabBar) { { DemoTabBar() } } else null
        LargeTitleScaffold(
            title = "Réglages",
            listState = list,
            bottomBar = bar,
            grouped = true,
        ) {
            // UxA P1 (DA #65/E12): no rainbow banner — the page shows neutral settings content only.
            item {
                InsetGroupedSection(header = "Apparence") {
                    GlassEffectsRow(controller = null, quality = GlassQuality.AUTO, onQuality = {})
                    InsetGroupedRow("Mouvements réduits", trailing = { OutlawSwitch(checked = false, onCheckedChange = {}) })
                    InsetGroupedRow("Haptique", trailing = { OutlawSwitch(checked = true, onCheckedChange = {}) }, divider = false)
                }
            }
            item {
                InsetGroupedSection(header = "Moteurs") {
                    InsetGroupedRow("Claude Code", value = "Installé · à jour", leading = { RowIconTile(OutlawIcons.Check, Color.White, Color(0xFFE8833A)) }, chevron = true, onClick = {})
                    InsetGroupedRow("Codex", value = "Non installé", leading = { RowIconTile(OutlawIcons.Plus, Color.White, Color(0xFF3E63DD)) }, chevron = true, onClick = {}, divider = false)
                }
            }
            // P20 S3 (DSP-INT): the filler rows sit inside a section (full-width rows on the grouped background are not an iOS pattern).
            item {
                InsetGroupedSection(header = "Plus") {
                    repeat(8) { i -> InsetGroupedRow("Élément de liste ${i + 1}", value = "Défile sous le verre", chevron = true, onClick = {}, divider = i < 7) }
                }
            }
        }
    }

    /** UxA P1 (DA #29/#65): the shipped tab bar (Projets / Moteurs / Hermes / Réglages), not a mock-up. */
    @Composable
    private fun DemoTabBar() {
        OutlawTabBar(tabs = outlawTopLevelTabs(), selectedKey = TopTab.REGLAGES.key, onSelect = {})
    }

    @Test fun largeTitleExpandedWithTabBar() = shot("large_title_tabbar") { SettingsLikePage(collapsedList = false, withTabBar = true) }
    /** Full-width vertical stripes (red | blue halves): high-frequency edges that real blur must soften, and two hues it must keep. */
    @Composable
    private fun StripeProbe() {
        Row(Modifier.fillMaxWidth().height(160.dp)) {
            listOf(Color(0xFFE5484D), Color(0xFF3E63DD)).forEach { col ->
                Row(Modifier.weight(1f).fillMaxHeight()) {
                    repeat(23) { i -> Box(Modifier.weight(1f).fillMaxHeight().background(if (i % 2 == 0) col else Color.White)) }
                }
            }
        }
    }

    /** Collapsed large title with saturated stripes UNDER the inline nav bar and the floating tab bar (DR-DSLEAD MUST-1). */
    @Composable
    private fun GlassProofPage() {
        val off = with(LocalDensity.current) { 60.dp.roundToPx() }
        val list = rememberLazyListState(initialFirstVisibleItemIndex = 1, initialFirstVisibleItemScrollOffset = off)
        LargeTitleScaffold(title = "Réglages", listState = list, bottomBar = { DemoTabBar() }, grouped = true) {
            items(10) { StripeProbe() }
        }
    }

    private fun lum(p: Int): Float = 0.299f * ((p shr 16) and 0xFF) + 0.587f * ((p shr 8) and 0xFF) + 0.114f * (p and 0xFF)

    /** Mean |Δluminance| between horizontal neighbours in [xs] × [ys]. */
    private fun edgeEnergy(b: android.graphics.Bitmap, xs: IntRange, ys: IntRange): Float {
        var sum = 0f; var n = 0
        for (y in ys) for (x in xs.first until xs.last) { sum += kotlin.math.abs(lum(b.getPixel(x + 1, y)) - lum(b.getPixel(x, y))); n++ }
        return sum / n
    }

    private fun meanRgb(b: android.graphics.Bitmap, xs: IntRange, ys: IntRange): FloatArray {
        val m = FloatArray(3); var n = 0
        for (y in ys) for (x in xs) { val p = b.getPixel(x, y); m[0] += (p shr 16) and 0xFF; m[1] += (p shr 8) and 0xFF; m[2] += p and 0xFF; n++ }
        return FloatArray(3) { m[it] / n }
    }

    private fun dist(a: FloatArray, b: FloatArray) = kotlin.math.sqrt((0..2).sumOf { ((a[it] - b[it]) * (a[it] - b[it])).toDouble() }).toFloat()

    /**
     * DR-DSLEAD MUST-1: the golden must PROVE blur. Under the inline nav bar (side strips, away from the centred title)
     * the stripes' edges must be softened to < 8 % of the same stripes in the open, AND the red/blue hue difference must
     * survive (> 10 %). A flat fill of alpha a keeps (1 - a) of BOTH, so no flat fill can pass both (it would need
     * 1 - a < 0.08 and 1 - a > 0.10): only real frosted blur does. Measured on the sdk-33 goldens (DS-LEADc 06:52Z):
     * edges 3 % (light 0.029, dark 0.030), hues 19-21 % (light 0.186, dark 0.206). The guard reads the golden file
     * (captureToImage times out under Robolectric); in verify mode Roborazzi has just proven render == golden.
     */
    @Test fun largeTitleCollapsedUnderGlass() {
        shot("large_title_collapsed") { GlassProofPage() }
        val path = java.io.File("src/test/screenshots/${prefix}large_title_collapsed.png").absolutePath
        // android.jar has no javax.imageio / java.awt: decode with BitmapFactory (real PNG decode under GraphicsMode.NATIVE).
        val b = requireNotNull(android.graphics.BitmapFactory.decodeFile(path)) { "golden not decodable: $path" }
        val d = b.width / 360f
        fun px(dp: Float) = (dp * d).toInt()
        val left = px(20f)..px(76f)
        val right = px(284f)..px(340f)
        val under = px(6f)..px(38f)
        val open = px(330f)..px(380f)
        val eUnder = edgeEnergy(b, left, under) + edgeEnergy(b, right, under)
        val eOpen = edgeEnergy(b, left, open) + edgeEnergy(b, right, open)
        val hUnder = dist(meanRgb(b, left, under), meanRgb(b, right, under))
        val hOpen = dist(meanRgb(b, left, open), meanRgb(b, right, open))
        println("DSLEAD-BLUR eUnder=$eUnder eOpen=$eOpen hUnder=$hUnder hOpen=$hOpen")
        assertTrue("blur: stripe edges under the glass bar must be softened ($eUnder vs open $eOpen)", eUnder < 0.08f * eOpen)
        assertTrue("glass must still show the content's hues, not an opaque slab ($hUnder vs open $hOpen)", hUnder > 0.10f * hOpen)
        // DR-DSLEAD SHOULD-2: the same two measurements under the floating tab bar (bottom 8..70 dp), on side strips
        // between the capsule's end and the first/last tab's icon, mid-height (32..46 dp above the bottom edge).
        // Measured on the 30e379f goldens: edges 2-4 %, hues 26-36 %.
        val hDp = b.height / d
        val tLeft = px(22f)..px(40f)
        val tRight = px(320f)..px(338f)
        val tUnder = px(hDp - 46f)..px(hDp - 32f)
        val tE = edgeEnergy(b, tLeft, tUnder) + edgeEnergy(b, tRight, tUnder)
        val tH = dist(meanRgb(b, tLeft, tUnder), meanRgb(b, tRight, tUnder))
        println("DSLEAD-BLUR-TAB eUnder=$tE eOpen=$eOpen hUnder=$tH hOpen=$hOpen")
        assertTrue("blur: stripe edges under the tab bar must be softened ($tE vs open $eOpen)", tE < 0.08f * eOpen)
        assertTrue("tab bar glass must still show the content's hues ($tH vs open $hOpen)", tH > 0.10f * hOpen)
    }
    @Test fun glassReducedRowSaysWhy() = shot("glass_row_reduced", tier = GlassTier.C_LOOK, reason = GlassReason.POWER_SAVE) {
        Column(Modifier.padding(top = 24.dp)) {
            InsetGroupedSection(header = "Apparence") { GlassEffectsRow(controller = null, quality = GlassQuality.AUTO, onQuality = {}) }
        }
    }
    @Test fun controls() = shot("controls") {
        Column(Modifier.padding(24.dp)) {
            SegmentedControl(listOf("Auto", "Complet", "Allégé"), selectedIndex = 1, onSelect = {})
            Box(Modifier.height(16.dp))
            OutlawSwitch(checked = true, onCheckedChange = {})
            Box(Modifier.height(8.dp))
            OutlawSwitch(checked = false, onCheckedChange = {})
        }
    }
    /**
     * DR-DSLEAD MUST-A: the grouped card inside the sheet must be visible. Measured on the golden: mean luminance of a
     * card strip (x 19-29 dp, inside the card's 16 dp margin edge, at the row's vertical centre) vs the sheet beside it
     * (x 2-12 dp) differs by >= 8 levels. The old thick-glass sheet gave 1 (dark) / 5 (light) and fails this.
     */
    @Test fun sheetSurface() {
        shot("sheet") {
            Box(Modifier.fillMaxSize().background(Color(0x66000000)), contentAlignment = Alignment.BottomCenter) {
                OutlawSheetSurface(Modifier.height(320.dp)) {
                    Text("Projets", style = IosType.headline, color = OutlawTheme.colors.textPrimary, modifier = Modifier.padding(horizontal = 16.dp))
                    InsetGroupedSection { InsetGroupedRow("outlaw", value = "~/projets/outlaw", chevron = true, onClick = {}, divider = false) }
                }
            }
        }
        val row = compose.onNodeWithText("outlaw").getBoundsInRoot()
        val cy = (row.top.value + row.bottom.value) / 2f
        val b = requireNotNull(android.graphics.BitmapFactory.decodeFile(java.io.File("src/test/screenshots/${prefix}sheet.png").absolutePath))
        val d = b.width / 360f
        fun px(dp: Float) = (dp * d).toInt()
        val ys = px(cy - 3f)..px(cy + 3f)
        fun meanLum(xs: IntRange): Float { var s = 0f; var n = 0; for (y in ys) for (x in xs) { s += lum(b.getPixel(x, y)); n++ }; return s / n }
        val card = meanLum(px(19f)..px(29f))
        val sheet = meanLum(px(2f)..px(12f))
        println("DSLEAD-SHEET card=$card sheet=$sheet rowCentreDp=$cy")
        assertTrue("grouped card must stand out from the sheet: ΔL ${kotlin.math.abs(card - sheet)} < ${IosContrast.MIN_CARD_DELTA_L}", kotlin.math.abs(card - sheet) >= IosContrast.MIN_CARD_DELTA_L)
    }
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class DsLeadShotsLight : DsLeadShotsBase(dark = false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class DsLeadShotsDark : DsLeadShotsBase(dark = true)
