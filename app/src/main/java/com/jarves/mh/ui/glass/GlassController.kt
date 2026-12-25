package com.jarves.mh.ui.glass

import com.jarves.mh.ui.theme.GlassTier
import com.jarves.mh.ui.theme.OutlawGlass
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Persists the person's glass settings (SharedPreferences on device, in-memory in tests). */
interface GlassPrefsStore {
    fun load(): GlassPrefs
    fun save(prefs: GlassPrefs)
    /** The probe's stored result (null until it ran once). */
    fun loadProbe(): ProbeResult?
    fun saveProbe(result: ProbeResult)
}

/** Reads the device facts (PowerManager, ActivityManager, Settings) on device; a fake in tests. */
fun interface GlassEnvironmentSource {
    fun read(): GlassEnvironment
}

/** Where tier changes go (Journal + support bundle; the integrator wires it). */
fun interface GlassLog {
    fun tierChanged(from: GlassTier?, to: GlassTier, reason: GlassReason)
}

/**
 * Holds [GlassUiState] for the app: decides with [GlassPolicy], applies the governor's session cap, persists
 * settings. One per process (the integrator creates it next to MainViewModel and provides [LocalGlass]).
 */
class GlassController(
    private val env: GlassEnvironmentSource,
    private val store: GlassPrefsStore,
    private val log: GlassLog = GlassLog { _, _, _ -> },
    /** Judged against the JANK budget (2 frame budgets at the display's refresh rate), not one vsync: see [GlassPolicy.JANK_MULTIPLIER]. */
    val governor: FrameTimeGovernor = FrameTimeGovernor(budgetMs = GlassPolicy.jankBudgetMs(env.read().refreshHz)),
) {
    private val cap = GlassSessionCap()
    /**
     * 2.0.0-beta2 (Guest 10:30Z): the last session ended in a crash or freeze while glass was richer than Allégé — the
     * setting moves to « Allégé » (kept; the person can pick « Complet » again) and the app says so once.
     */
    val autoLightened: Boolean
    private var prefs: GlassPrefs = store.load().let { p ->
        val crashed = runCatching { env.read().previousSessionCrashed }.getOrDefault(false)
        if (crashed && p.quality != GlassQuality.ALLEGE) {
            autoLightened = true
            p.copy(quality = GlassQuality.ALLEGE).also { store.save(it) }
        } else {
            autoLightened = false
            p
        }
    }
    private val _prefs = MutableStateFlow(prefs)
    /** Observable settings: the « Effets de verre » row reads its selection here, so a tap that leaves the decision unchanged still moves the thumb (RV-DSLEAD MUST-1). */
    val prefsState: StateFlow<GlassPrefs> = _prefs.asStateFlow()
    private var decision: GlassDecision = decideNow()
    private val _state = MutableStateFlow(toUi(decision))
    val state: StateFlow<GlassUiState> = _state.asStateFlow()

    init { log.tierChanged(null, decision.tier, decision.reason) }

    val prefsNow: GlassPrefs get() = prefs
    val decisionNow: GlassDecision get() = decision
    val sessionDowngrades: List<GlassTier> get() = cap.downgrades.toList()

    @Synchronized
    fun setVerre(verre: OutlawGlass.Verre) = updatePrefs(prefs.copy(verre = verre))
    @Synchronized
    fun setQuality(quality: GlassQuality) = updatePrefs(prefs.copy(quality = quality))

    /** Device facts changed (battery saver, thermal, high-contrast text, probe stored). */
    @Synchronized
    fun refresh() = publish(decideNow())

    @Synchronized
    fun onProbeFinished(result: ProbeResult) { store.saveProbe(result); refresh() }

    /** One frame while glass may be visible; drops one tier when the rule fires. */
    @Synchronized
    fun onFrame(timestampMs: Long, durationMs: Float, glassVisible: Boolean) {
        if (governor.onFrame(timestampMs, durationMs, glassVisible)) {
            cap.downgradeFrom(decision.tier)
            publish(decideNow())
        }
    }

    @Synchronized
    fun setLensFrozen(frozen: Boolean) {
        if (_state.value.lensFrozen != frozen) _state.value = _state.value.copy(lensFrozen = frozen)
    }

    fun verreSettings(): VerreSettingsState {
        val e = env.read()
        return VerreSettingsState(prefs.verre, decision.tier, forcedByHighContrast = e.highContrastText)
    }

    fun qualitySettings(): GlassQualityState =
        GlassQualityState(prefs.quality, decision.tier, decision.reason, decision.completWarning)

    private fun updatePrefs(p: GlassPrefs) { prefs = p; _prefs.value = p; store.save(p); publish(decideNow()) }

    private fun decideNow(): GlassDecision {
        val e = env.read().let { if (it.probe == null) it.copy(probe = store.loadProbe()) else it }
        return GlassPolicy.decide(e, prefs, cap.cap)
    }

    private fun publish(d: GlassDecision) {
        val old = decision
        decision = d
        if (old.tier != d.tier) log.tierChanged(old.tier, d.tier, d.reason)
        _state.value = toUi(d).copy(lensFrozen = _state.value.lensFrozen && d.tier == GlassTier.A_LENS)
    }

    private fun toUi(d: GlassDecision) = GlassUiState(tier = d.tier, verre = prefs.verre, reason = d.reason)

    /** Feeds the governor from [source] (FrameMetrics on device) while [glassVisible] says a glass surface is on screen. */
    fun attach(source: FrameTimeSource, glassVisible: () -> Boolean): AutoCloseable =
        source.start { ts, ms -> onFrame(ts, ms, glassVisible()) }
}

/**
 * The 2 s warm-up probe (ADR 0005): collects frame times from [source] for [GlassProbe.DURATION_MS] with glass on,
 * then reports p90. The caller checks [GlassProbe.mayRun] first and shows a glass scene while it runs.
 */
class GlassProbeRunner(private val source: FrameTimeSource, private val refreshHz: Float = 60f) {
    private val samples = ArrayList<Float>(256)
    private var firstTs = -1L
    private var handle: AutoCloseable? = null
    /** Bumped by every start and cancel: a frame queued before close() (quitSafely) that runs later is ignored. */
    private var generation = 0
    @Volatile var result: ProbeResult? = null
        private set

    /** Starts a fresh 2 s measurement; [onDone] runs once on the source's thread when 2 s of frames are in. */
    @Synchronized
    fun start(onDone: (ProbeResult) -> Unit) {
        if (handle != null || result != null) return
        samples.clear(); firstTs = -1
        val gen = ++generation
        handle = source.start { ts, ms -> frame(gen, ts, ms, onDone) }
    }

    @Synchronized
    private fun frame(gen: Int, ts: Long, ms: Float, onDone: (ProbeResult) -> Unit) {
        if (gen != generation || result != null) return
        if (firstTs < 0) firstTs = ts
        samples += ms
        if (ts - firstTs >= GlassProbe.DURATION_MS) {
            val r = ProbeResult(percentile(samples, 90), refreshHz)
            result = r
            handle?.close(); handle = null
            onDone(r)
        }
    }

    /** Aborts (app no longer idle, off the charger): drops what was measured, so a later [start] measures a fresh 2 s. */
    @Synchronized
    fun cancel() { generation++; handle?.close(); handle = null; samples.clear(); firstTs = -1 }
}
