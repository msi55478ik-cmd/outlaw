package com.jarves.mh.ui.glass

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.ButtonKind
import com.jarves.mh.ui.design.OutlawButton
import com.jarves.mh.ui.design.OutlawChip
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawTheme
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Debug « Banc verre » (ADR 0005 measurement gate; 0005a « Partout »; MICRO_INTERACTIONS « Micro »). The person runs
 * it once per device checkpoint and pastes « Copier les mesures » back; its numbers replace the [U] budgets.
 */
class BancVerreController(
    private val source: FrameTimeSource,
    private val device: String,
    private val sdk: Int,
    private val refreshHz: Float = 60f,
) {
    var state: BancVerreState = BancVerreState(device = device, sdk = sdk, refreshHz = refreshHz)
        private set
    private val samples = ArrayList<Float>(1024)
    private var handle: AutoCloseable? = null
    private val lock = Any()

    fun selectScene(scene: BancScene) { if (!state.running) state = state.copy(scene = scene) }
    fun selectTier(tier: GlassTier) { if (!state.running) state = state.copy(tier = tier) }

    fun start() {
        if (state.running) return
        synchronized(lock) { samples.clear() }
        state = state.copy(running = true, liveFrames = 0, liveP50Ms = Float.NaN, liveP90Ms = Float.NaN)
        handle = source.start { _, ms -> synchronized(lock) { samples += ms } }
    }

    /** Refreshes the live numbers (call once per frame or every 500 ms). */
    fun tick() {
        if (!state.running) return
        val snap = synchronized(lock) { samples.toList() }
        state = state.copy(liveFrames = snap.size, liveP50Ms = percentile(snap, 50), liveP90Ms = percentile(snap, 90))
    }

    fun stop() {
        if (!state.running) return
        handle?.close(); handle = null
        val snap = synchronized(lock) { samples.toList() }
        val m = BancMeasurement(state.scene, state.tier, snap.size, percentile(snap, 50), percentile(snap, 90))
        state = state.copy(
            running = false, liveFrames = m.frames, liveP50Ms = m.p50Ms, liveP90Ms = m.p90Ms,
            results = state.results.filterNot { it.scene == m.scene && it.tier == m.tier } + m,
        )
    }

    fun report(): String = BancVerreReport.format(state)
}

/** The text « Copier les mesures » puts on the clipboard (stable, French, one line per run). */
object BancVerreReport {
    fun format(s: BancVerreState): String = buildString {
        appendLine("Outlaw · Banc verre")
        appendLine("Appareil : ${s.device} · API ${s.sdk} · ${s.refreshHz.roundToInt()} Hz · budget ${fmt(GlassPolicy.frameBudgetMs(s.refreshHz))} ms")
        if (s.results.isEmpty()) appendLine("Aucune mesure.")
        s.results.forEach { r ->
            val verdict = if (r.p90Ms > GlassPolicy.frameBudgetMs(s.refreshHz)) "au-dessus du budget" else "dans le budget"
            appendLine("${sceneId(r.scene)} · ${tierId(r.tier)} : ${r.frames} images, p50 ${fmt(r.p50Ms)} ms, p90 ${fmt(r.p90Ms)} ms ($verdict)")
        }
    }.trimEnd()

    fun sceneId(s: BancScene) = when (s) { BancScene.DEFILEMENT -> "Défilement"; BancScene.STREAMING -> "Streaming"; BancScene.MICRO -> "Micro"; BancScene.PARTOUT -> "Partout" }
    fun tierId(t: GlassTier) = when (t) { GlassTier.A_LENS -> "A"; GlassTier.B_BLUR -> "B"; GlassTier.C_LOOK -> "C"; GlassTier.TEINTE_SOLID -> "Teinté" }
    private fun fmt(v: Float) = if (v.isNaN()) "—" else String.format(Locale.FRANCE, "%.1f", v)
}

/**
 * Stateful entry for Réglages → Avancé → « Banc verre » (debug builds; the Réglages lane places it). Measures real
 * frames with FrameMetrics on the activity's window; « Copier les mesures » puts [BancVerreReport] on the clipboard.
 */
@Composable
fun BancVerreRoute(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val activity = context as? android.app.Activity
    val refresh = activity?.window?.decorView?.display?.refreshRate ?: 60f
    val controller = remember(activity) {
        BancVerreController(
            source = activity?.let { FrameMetricsFrameTimeSource(it.window) } ?: FrameTimeSource { _ -> AutoCloseable { } },
            device = "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            sdk = android.os.Build.VERSION.SDK_INT,
            refreshHz = refresh,
        )
    }
    var state by remember { androidx.compose.runtime.mutableStateOf(controller.state) }
    val copied = stringResource(R.string.m_banc_copied)
    LaunchedEffect(state.running) {
        while (state.running) { kotlinx.coroutines.delay(500); controller.tick(); state = controller.state }
    }
    androidx.compose.runtime.DisposableEffect(controller) { onDispose { controller.stop() } }
    BancVerreScreen(
        state = state,
        onScene = { controller.selectScene(it); state = controller.state },
        onTier = { controller.selectTier(it); state = controller.state },
        onStartStop = { if (state.running) controller.stop() else controller.start(); state = controller.state },
        onCopy = {
            val cm = context.getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Banc verre", controller.report()))
            android.widget.Toast.makeText(context, copied, android.widget.Toast.LENGTH_SHORT).show()
        },
        modifier = modifier,
    )
}

@Composable
private fun sceneLabel(s: BancScene) = stringResource(
    when (s) {
        BancScene.DEFILEMENT -> R.string.m_banc_scene_defilement
        BancScene.STREAMING -> R.string.m_banc_scene_streaming
        BancScene.MICRO -> R.string.m_banc_scene_micro
        BancScene.PARTOUT -> R.string.m_banc_scene_partout
    },
)

/** The screen. [animate] = false freezes the scene (screenshot tests). */
@Composable
fun BancVerreScreen(
    state: BancVerreState,
    onScene: (BancScene) -> Unit,
    onTier: (GlassTier) -> Unit,
    onStartStop: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
    animate: Boolean = true,
) {
    val c = OutlawTheme.colors
    Column(modifier.fillMaxSize().background(c.background)) {
        GlassSectionTitle(stringResource(R.string.m_banc_title), Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BancScene.entries.forEach { s -> OutlawChip(sceneLabel(s), selected = s == state.scene, onClick = { onScene(s) }, enabled = !state.running) }
        }
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.m_banc_tier), style = OutlawTheme.type.labelMedium, color = c.textSecondary)
            GlassTier.entries.forEach { t -> OutlawChip(BancVerreReport.tierId(t), selected = t == state.tier, onClick = { onTier(t) }, enabled = !state.running) }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            BancScenePane(state.scene, state.tier, running = state.running && animate)
        }
        BancStats(state)
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlawButton(
                text = stringResource(if (state.running) R.string.m_banc_stop else R.string.m_banc_start),
                onClick = onStartStop,
                modifier = Modifier.weight(1f),
                kind = if (state.running) ButtonKind.Secondary else ButtonKind.Primary,
            )
            OutlawButton(
                text = stringResource(R.string.m_banc_copy),
                onClick = onCopy,
                modifier = Modifier.weight(1f),
                kind = ButtonKind.Secondary,
                enabled = state.results.isNotEmpty() && !state.running,
            )
        }
    }
}

@Composable
private fun BancStats(state: BancVerreState) {
    val c = OutlawTheme.colors
    val budget = GlassPolicy.frameBudgetMs(state.refreshHz)
    fun f(v: Float) = if (v.isNaN()) "—" else String.format(Locale.FRANCE, "%.1f ms", v)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }.testTag("banc-stats")) {
        if (state.liveFrames == 0 && state.results.isEmpty()) {
        } else {
            Text(
                "p50 ${f(state.liveP50Ms)} · p90 ${f(state.liveP90Ms)} · " + stringResource(R.string.m_banc_frames, state.liveFrames),
                style = OutlawTheme.type.code,
                color = if (!state.liveP90Ms.isNaN() && state.liveP90Ms > budget) c.accentText else c.textPrimary,
            )
        }
        state.results.forEach { r ->
            Text(
                "${sceneLabel(r.scene)} · ${BancVerreReport.tierId(r.tier)} — p50 ${f(r.p50Ms)} · p90 ${f(r.p90Ms)}",
                style = OutlawTheme.type.codeSmall,
                color = c.textSecondary,
            )
        }
    }
}

/**
 * The four scenes; all glass goes through [GlassSurface] so the measured cost is the shipped cost. The frame
 * counter is read only in deferred lambdas (offset, graphicsLayer) and in the one streaming Text, so a running
 * scene does not recompose the whole pane every vsync (the shipped scroll and stream don't either).
 */
@Composable
fun BancScenePane(scene: BancScene, tier: GlassTier, running: Boolean, modifier: Modifier = Modifier) {
    val backdrop = rememberGlassBackdrop(tier)
    val frameState = remember { mutableLongStateOf(0L) }
    val frame: () -> Long = { frameState.longValue }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) frameState.longValue = withFrameNanos { it - start } / 16_666_667L
    }
    CompositionLocalProvider(LocalGlass provides GlassUiState(tier = tier), LocalGlassBackdrop provides backdrop) {
        Box(modifier.fillMaxSize().background(OutlawTheme.colors.background)) {
            val scrolls = scene != BancScene.STREAMING
            // 0.2.2 A3-4 (Guest's audit: « les pilules ⌄ Nouveau et Attend ta réponse ainsi que le bouton flottant écrasent
            // directement le code du diff »): the diff lives between the floating controls, never under them — it stops
            // under the top-end cluster and above the pills + composer (their measured height), clipped to that band.
            val density = androidx.compose.ui.platform.LocalDensity.current
            var bottomPx by remember { androidx.compose.runtime.mutableIntStateOf(0) }
            val topClear = if (scene == BancScene.PARTOUT) BANC_TOP_CLEAR else 0.dp
            Box(
                Modifier.fillMaxSize().padding(top = topClear, bottom = with(density) { bottomPx.toDp() })
                    .clipToBounds().testTag(BANC_CONTENT_TAG),
            ) {
                Column(
                    Modifier.fillMaxSize().glassSource(backdrop, tier)
                        .offset { IntOffset(0, if (scrolls) -((frame() * 3) % 600).toInt() else 0) },
                ) {
                    repeat(if (scrolls) 6 else 1) { BusyDiff() }
                    if (scene == BancScene.STREAMING) BancStreamText(frame)
                }
            }
            if (scene == BancScene.PARTOUT) {
                GlassSurface(GlassKind.TOP_CLUSTER, Modifier.align(Alignment.TopEnd).padding(12.dp), shape = CircleShape) {
                    Row(Modifier.padding(2.dp)) {
                        repeat(2) {
                            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                                Icon(if (it == 0) OutlawIcons.Search else OutlawIcons.Terminal, null, tint = OutlawTheme.colors.textPrimary, modifier = Modifier.size(22.dp))
                            }
                        }
                    }
                }
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height }
                    .background(OutlawTheme.colors.background).padding(12.dp).testTag(BANC_BOTTOM_TAG),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (scene == BancScene.MICRO || scene == BancScene.PARTOUT) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.graphicsLayer {
                            val pulse = if (running) 1f - 0.03f * ((frame() % 30) / 30f) else 1f
                            scaleX = pulse; scaleY = pulse
                        },
                    ) {
                        GlassPill(GlassKind.PILL_NEW, stringResource(R.string.m_pill_new), visible = true, onClick = {}, icon = OutlawIcons.ChevronDown)
                        GlassPill(GlassKind.PILL_WAITING, stringResource(R.string.m_pill_waiting), visible = true, onClick = {})
                    }
                    Spacer(Modifier.height(4.dp))
                }
                PreviewComposer(Modifier.heightIn(min = 96.dp))
            }
        }
    }
}

/** The streaming reply: only this Text recomposes per frame; it loops (reveal, ~1 s hold, restart) while running. */
@Composable
private fun BancStreamText(frame: () -> Long) {
    val n = ((24 + frame() * 2) % (STREAM_TEXT.length + 60)).toInt().coerceAtMost(STREAM_TEXT.length)
    Text(STREAM_TEXT.take(n), style = OutlawTheme.type.body, color = OutlawTheme.colors.textPrimary, modifier = Modifier.padding(16.dp))
}

private const val STREAM_TEXT =
    "J’ai remplacé la vérification de signature par celle de Wave (en-tête X-Wave-Signature), ajouté un test pour " +
        "une signature invalide, puis relancé la suite : 41 tests passent. Le webhook « checkout.session.completed » " +
        "marque maintenant la commande payée avec son montant. Il reste à configurer le secret dans .env."

/** 0.2.2 A3-4: the bench's diff band and its bottom cluster (pills + composer), for the no-overlap test. */
const val BANC_CONTENT_TAG = "banc-content"
const val BANC_BOTTOM_TAG = "banc-bottom"
/** The top-end search/terminal cluster: 44 dp buttons + 2 dp ring + 12 dp margin, plus 8 dp air. */
internal val BANC_TOP_CLEAR = 68.dp
