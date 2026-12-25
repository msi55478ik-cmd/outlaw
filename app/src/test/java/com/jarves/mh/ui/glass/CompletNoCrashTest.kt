package com.jarves.mh.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.jarves.mh.outlaw.agents.AgentMascot
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.design.ios.ContinuousCornerShape
import com.jarves.mh.ui.design.ios.IosMetrics
import com.jarves.mh.ui.theme.GlassTier
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A lens backend that follows Backdrop 1.0.6's own rules, for the JVM (the real library is Java 21 bytecode):
 * its effect chain is built when the node attaches AND on every draw (DrawBackdropNode.onAttach → observeEffects →
 * updateEffects, and draw → updateEffects), and lens() throws UnsupportedOperationException for any shape that is not a
 * CornerBasedShape (LensKt.getCornerRadii → throwUnsupportedSDFException). [shaderFails] = a phone whose GPU rejects the
 * refraction RuntimeShader.
 */
class FakeLensBackend(var shaderFails: Boolean = false) : GlassLensBackend {
    var lensesBuilt = 0

    @Composable
    override fun rememberLayer(): Any = remember { Any() }

    override fun source(modifier: Modifier, layer: Any): Modifier = modifier

    override fun drawBackdrop(modifier: Modifier, layer: Any, shape: Shape, effects: GlassLensEffects.() -> Unit, surface: DrawScope.() -> Unit): Modifier =
        modifier.then(FakeBackdropElement(this, shape, effects, surface))

    internal fun build(density: Density, shape: Shape, effects: GlassLensEffects.() -> Unit) {
        FakeEffects(density, shape, this).effects()
    }

    private class FakeEffects(d: Density, private val shape: Shape, private val backend: FakeLensBackend) : GlassLensEffects, Density by d {
        override fun vibrancy() = Unit
        override fun blur(radiusPx: Float) = Unit
        override fun lens(refractionHeightPx: Float, refractionAmountPx: Float, chromaticAberration: Boolean) {
            if (backend.shaderFails) throw IllegalStateException("fake: RuntimeShader rejected by the GPU")
            if (shape !is CornerBasedShape) throw UnsupportedOperationException("Only RoundedRectangularShape or CornerBasedShape is supported in lens effects.")
            backend.lensesBuilt++
        }
    }
}

private class FakeBackdropElement(
    val backend: FakeLensBackend,
    val shape: Shape,
    val effects: GlassLensEffects.() -> Unit,
    val surface: DrawScope.() -> Unit,
) : ModifierNodeElement<FakeBackdropNode>() {
    override fun create() = FakeBackdropNode(backend, shape, effects, surface)
    override fun update(node: FakeBackdropNode) { node.backend = backend; node.shape = shape; node.effects = effects; node.surface = surface }
    override fun equals(other: Any?) = other is FakeBackdropElement && other.backend === backend && other.shape == shape && other.effects === effects && other.surface === surface
    override fun hashCode() = shape.hashCode()
}

private class FakeBackdropNode(
    var backend: FakeLensBackend,
    var shape: Shape,
    var effects: GlassLensEffects.() -> Unit,
    var surface: DrawScope.() -> Unit,
) : Modifier.Node(), DrawModifierNode {
    override fun onAttach() { backend.build(requireDensity(), shape, effects) }
    override fun ContentDrawScope.draw() {
        backend.build(this, shape, effects)
        surface()
        drawContent()
    }
}

/**
 * beta2.1 (Guest 15:33Z, Android 13 itel: « effet de verre en complet … paramètres et agent ça crash »): with « Complet »
 * (tier A) every glass screen opens without a crash, at the API levels the app runs on. Below 33 the lens never exists
 * (Haze blur only); at 33/34 the lens is drawn through [FakeLensBackend], which throws exactly where Backdrop throws.
 */
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class CompletNoCrashTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    protected val fake = FakeLensBackend()

    @Before fun installFake() { GlassLens.resetForTest(); GlassLens.backend = fake }

    @After fun restore() { GlassLens.backend = KyantLensBackend; GlassLens.resetForTest() }

    /** The lens really exists only on API 33+ (rememberGlassBackdrop); below it the same screens run on the Haze blur. */
    private val lensApi get() = android.os.Build.VERSION.SDK_INT >= GlassPolicy.MIN_SDK_LENS

    /** On 33+: lenses were really built through the backend (the path Guest's phone took) and none failed. */
    protected fun assertLensesDrawnWithoutFailure() {
        if (lensApi) org.junit.Assert.assertTrue("no lens was built: the test did not reach the lens path", fake.lensesBuilt > 0)
        else org.junit.Assert.assertEquals(0, fake.lensesBuilt)
        org.junit.Assert.assertFalse("a lens failed: ${'$'}{fake.lensesBuilt} built", GlassLens.failed)
    }

    private val complet = GlassUiState(tier = GlassTier.A_LENS, reason = GlassReason.FORCED_COMPLET)

    protected fun show(content: @Composable () -> Unit) {
        compose.setContent {
            ScreenshotFrame(dark = false) {
                CompositionLocalProvider(LocalGlass provides complet, content = content)
            }
        }
        compose.waitForIdle()
    }

    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "Relecteur", mascot = AgentMascot.JULES.name)

    @Test fun settingsOpensAndScrollsWithComplet() {
        show {
            com.jarves.mh.ui.SettingsScreen(
                state = com.jarves.mh.ui.readyState(false),
                onSaveProvider = { _, _ -> },
                onDiscoverModels = { _, _ -> error("unused") },
                onValidateProvider = { _, _, _ -> error("unused") },
                onSetThemeMode = {},
                onPing = {},
                onClearTerminal = {},
                getSavedApiKey = { "" },
                getSavedApiKeys = { emptyList() },
                onAddApiKey = { _, _, _ -> emptyList() },
                onActivateApiKey = { _, _ -> emptyList() },
                onRemoveApiKey = { _, _ -> emptyList() },
            )
        }
        // Scrolled: the large title collapses into the glass top bar (Navigation.kt), the surface Guest's Réglages showed.
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp() }
        compose.waitForIdle()
        compose.onAllNodes(hasScrollToNodeAction()).onFirst().performTouchInput { swipeUp() }
        compose.waitForIdle()
        if (lensApi) compose.onNode(androidx.compose.ui.test.hasTestTag(com.jarves.mh.ui.design.ios.COLLAPSED_TOP_BAR_TAG), useUnmergedTree = true).assertExists()
        assertLensesDrawnWithoutFailure()
    }

    @Test fun agentsHomeOpensWithComplet() {
        val (rows, tasks) = com.jarves.mh.ui.myagents.agentRows(listOf(jules, jules.copy(id = "a2", name = "Astra", mascot = AgentMascot.ASTRA.name)), null)
        val tab = androidx.compose.runtime.mutableStateOf(com.jarves.mh.ui.myagents.AgentsTab.CHAT)
        show { com.jarves.mh.ui.myagents.MyAgentsScreen(com.jarves.mh.ui.myagents.MyAgentsUi(rows, tasks, tab.value), com.jarves.mh.ui.myagents.MyAgentsActions()) }
        for (t in com.jarves.mh.ui.myagents.AgentsTab.entries) {
            compose.runOnIdle { tab.value = t }
            compose.waitForIdle()
        }
        // 0.2.3 (Guest 12:14, x-refs/guest-1214): the Chat / Tâches bar — the only glass on this screen — is gone, so no
        // lens has to be built here any more; what stays is the point of the test: every tab (team included) opens and no
        // lens fails.
        org.junit.Assert.assertFalse("a lens failed: ${'$'}{fake.lensesBuilt} built", GlassLens.failed)
    }

    @Test fun agentPageAndItsComposerOpenWithComplet() {
        show {
            com.jarves.mh.ui.myagents.AgentDetailScreen(
                com.jarves.mh.ui.myagents.AgentDetailUi(jules, memory = "", tasks = emptyList(), running = false),
                com.jarves.mh.ui.myagents.AgentDetailActions(onSettings = {}),
            )
        }
        assertLensesDrawnWithoutFailure()
    }

    @Test fun agentSettingsOpensWithComplet() {
        show { com.jarves.mh.ui.myagents.AgentSettingsScreen(jules, com.jarves.mh.ui.myagents.AgentSettingsActions()) }
        org.junit.Assert.assertFalse(GlassLens.failed)
    }

    @Test fun agentChatOpensWithComplet() {
        show { AgentChat() }
        assertLensesDrawnWithoutFailure()
    }

    @Composable private fun AgentChat() {
        val backdrop = rememberGlassBackdrop()
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop, com.jarves.mh.ui.myagents.LocalChatAgent provides jules) {
            Column(Modifier.fillMaxSize()) {
                com.jarves.mh.ui.AgentChatHeader(jules, running = true, verb = com.jarves.mh.ui.ChatPolish.Verb.CHECKS, onBack = {}, backLabel = "Retour", onName = {})
                Box(Modifier.weight(1f)) {
                    LazyColumn(Modifier.fillMaxSize().glassSource(backdrop, GlassTier.A_LENS)) {
                        items(30) { i -> Text("Message $i", Modifier.fillMaxWidth().height(40.dp)) }
                    }
                    GlassSurface(GlassKind.COMPOSER, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp)) {}
                }
            }
        }
    }

    /** Every shape a glass surface uses in the app, on every lens kind, over a recorded backdrop. */
    @Test fun everyGlassShapeOfTheAppDrawsWithComplet() {
        show { EveryShape() }
        assertLensesDrawnWithoutFailure()
    }

    @Composable private fun EveryShape() {
        val backdrop = rememberGlassBackdrop()
        val shapes = listOf(
            RoundedCornerShape(26.dp), CircleShape, RoundedCornerShape(50), RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            RectangleShape, ContinuousCornerShape(26.dp), ContinuousCornerShape(IosMetrics.tabBarRadius),
        )
        CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
            Box(Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize().glassSource(backdrop, GlassTier.A_LENS)) { items(20) { i -> Text("Ligne $i", Modifier.height(40.dp)) } }
                Column {
                    for (kind in listOf(GlassKind.COMPOSER, GlassKind.TOP_CLUSTER, GlassKind.SHEET)) for (s in shapes) {
                        GlassSurface(kind, Modifier.fillMaxWidth().height(12.dp), shape = s) {}
                    }
                    // The obsidian chrome (header buttons, pills, grouped buttons) frosts through the same lens.
                    com.jarves.mh.ui.obsidian.GlassCircleButton(com.jarves.mh.ui.design.OutlawIcons.ChevronLeft, "Retour", {}, frost = true)
                    com.jarves.mh.ui.obsidian.GlassPill(frost = true) { Text("Antigravity") }
                    com.jarves.mh.ui.obsidian.GlassButtonGroup { Text("⋯") }
                }
            }
        }
    }

    /** A phone whose GPU rejects the refraction shader: the screen still opens. */
    @Test fun aThrowingShaderNeverCrashesAScreen() {
        fake.shaderFails = true
        var persisted: Throwable? = null
        var seenTier: GlassTier? = null
        GlassLens.onFailure = { persisted = it }
        show {
            seenTier = LocalGlass.current.lensSafe().tier
            val backdrop = rememberGlassBackdrop()
            CompositionLocalProvider(LocalGlassBackdrop provides backdrop) {
                Box(Modifier.fillMaxSize()) {
                    LazyColumn(Modifier.fillMaxSize().glassSource(backdrop, GlassTier.A_LENS)) { items(20) { i -> Text("Ligne $i", Modifier.height(40.dp)) } }
                    GlassSurface(GlassKind.COMPOSER, Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(26.dp)) {}
                }
            }
        }
        // Below 33 no lens exists, nothing to fail. On 33+ the failure is reported once (persisted by the app root), the
        // screen falls back to the look (Allégé) everywhere, and nothing was thrown.
        if (lensApi) {
            org.junit.Assert.assertTrue(GlassLens.failed)
            org.junit.Assert.assertTrue(persisted is IllegalStateException)
            compose.waitForIdle()
            org.junit.Assert.assertEquals(GlassTier.C_LOOK, seenTier)
        } else {
            org.junit.Assert.assertFalse(GlassLens.failed)
            org.junit.Assert.assertEquals(GlassTier.A_LENS, seenTier)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "fr-w360dp-h806dp-xhdpi")
class CompletNoCrashSdk28Test : CompletNoCrashTest()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31], qualifiers = "fr-w360dp-h806dp-xhdpi")
class CompletNoCrashSdk31Test : CompletNoCrashTest()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class CompletNoCrashSdk33Test : CompletNoCrashTest()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "fr-w360dp-h806dp-xhdpi")
class CompletNoCrashSdk34Test : CompletNoCrashTest()
