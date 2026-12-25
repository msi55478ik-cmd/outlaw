package com.jarves.mh.outlaw.bench

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ModelProvider
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File

/**
 * The bench as the app uses it: real runs with the person's key on the phone (opt-in, Wi-Fi + charger, data cap), the
 * score files for the « courbe d'évaluation », the learned log for « Ce qu'Outlaw a appris », and 1-tap rollback.
 * Screens (Labo / settings lanes) only read and call this; no screen computes a score.
 */
class BenchHome(
    val runner: BenchRunner,
    val store: BenchStore,
    val log: LearnedLog,
    val profiles: OutlawProfiles,
    private val exec: LinuxExec,
    private val conditions: () -> BenchConditions,
    /** The harness the person's agent uses now (HarnessStore.activeDir; RV-HB W1 step 3); null = none. */
    private val harnessDir: () -> File? = { null },
    /** Every folder the bench writes ([frozenDirs]); self-improvement proposals may never touch them. */
    val frozen: List<File> = emptyList(),
) {
    val tuner = ProfileTuner(runner, profiles, log)

    /** The agent for a real run: the native loop with the person's [provider] (keys stay in the provider client). */
    fun realAgent(provider: (BenchTask) -> ModelProvider): BenchAgent = NativeBenchAgent(exec, provider, harnessDir = harnessDir())

    /**
     * H4's self-improvement bench ([BenchPort]): real runs with the person's key under the same conditions, each
     * candidate harness measured through HarnessLoader.forBench ([BenchRunnerPort.agentFor]).
     */
    fun selfImprovePort(profile: () -> ModelProfile, provider: (BenchTask) -> ModelProvider): BenchRunnerPort {
        val agent = NativeBenchAgent(exec, provider)
        return BenchRunnerPort(runner, profile, agent, replay = false, conditions = { conditions() }, frozenDirs = frozen, agentFor = { agent.withHarness(it) })
    }

    /** « Lancer le banc » (real keys): refused with a French reason unless opted in, on Wi-Fi and charging. */
    suspend fun runReal(profile: ModelProfile, slice: BenchSlice, provider: (BenchTask) -> ModelProvider): BenchReport =
        runner.run(profile, slice, realAgent(provider), replay = false, conditions = conditions())

    /** One tuning round on real keys; [validate] is the person's « Valider » card. */
    suspend fun tuneReal(profile: ModelProfile, provider: (BenchTask) -> ModelProvider, validate: suspend (TuningDecision) -> Boolean) =
        tuner.round(profile, realAgent(provider), replay = false, validate = validate, conditions = conditions())

    fun curve(profileId: String): List<BenchStore.CurvePoint> = store.curve(profileId)
    fun learned(profileId: String): List<LearnedEntry> = log.forProfile(profileId)
    fun versions(profileId: String): List<ModelProfile> = profiles.history(profileId)
    suspend fun rollback(profileId: String, version: Int): Boolean = tuner.rollback(profileId, version)

    companion object {
        /**
         * Production wiring: bench assets from the APK; each task's repo in its own PRoot workspace
         * (files/outlaw-bench/ws/bench-<run8>-<nn> bound as /workspace/bench-<run8>-<nn>, never a person's project); the
         * agent's HOME and the judge under the Linux env's rootfs (/root/outlaw-bench, visible without a bind); scores in
         * files/bench. Null while the Linux environment is not installed.
         */
        fun android(context: Context, exec: LinuxExec, profiles: OutlawProfiles, optedIn: () -> Boolean, harnessDir: () -> File? = { null }): BenchHome? {
            val home = exec.guestHome() ?: return null
            val rootfs = home.parentFile ?: return null
            val sandbox = sandboxFor(context.filesDir, rootfs)
            val storeDir = File(context.filesDir, "bench")
            val store = BenchStore(storeDir)
            val runner = BenchRunner(BenchAssets.android(context.assets), exec, sandbox, store)
            val app = context.applicationContext
            return BenchHome(
                runner, store, LearnedLog(File(storeDir, "learned.json")), profiles, exec,
                conditions = { readConditions(app, optedIn()) },
                harnessDir = harnessDir,
                frozen = frozenDirs(sandbox, storeDir),
            )
        }

        /** Where the bench runs on the phone (see [android]); also the folders [BenchRunnerPort.frozenDirs] must hold. */
        fun sandboxFor(filesDir: File, rootfs: File): BenchSandbox = BenchSandbox(
            workspaces = File(filesDir, "outlaw-bench/ws"),
            root = ExecDir(File(rootfs, "root/outlaw-bench").apply { mkdirs() }, "/root/outlaw-bench"),
            systemDirs = BenchSandbox.systemDirsOf(rootfs),
            mountRoot = File(rootfs, "workspace"),
        )

        /** Every folder the bench writes (workspaces, HOMEs, judges, scores): frozen for self-improvement proposals. */
        fun frozenDirs(sandbox: BenchSandbox, storeDir: File): List<File> = listOf(sandbox.workspaces, sandbox.root.host, storeDir)

        fun readConditions(context: Context, optedIn: Boolean): BenchConditions {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            val wifi = caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            val battery = context.getSystemService(BatteryManager::class.java)
            return BenchConditions(optedIn = optedIn, onWifi = wifi, charging = battery?.isCharging == true)
        }
    }
}
