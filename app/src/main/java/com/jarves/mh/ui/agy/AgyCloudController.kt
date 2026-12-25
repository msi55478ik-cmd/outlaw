package com.jarves.mh.ui.agy

import android.content.Context
import com.jarves.mh.cloud.AgyCloudClient
import com.jarves.mh.cloud.CloudEnvStore
import com.jarves.mh.cloud.CloudError
import com.jarves.mh.cloud.CloudException
import com.jarves.mh.cloud.CloudFile
import com.jarves.mh.cloud.CloudJob
import com.jarves.mh.cloud.CloudJobKind
import com.jarves.mh.cloud.CloudJobs
import com.jarves.mh.cloud.CloudOffload
import com.jarves.mh.cloud.CloudPaths
import com.jarves.mh.cloud.CloudVmState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** What the « Ordinateur cloud » card shows (pure, so goldens can show each state). */
data class AgyCloudUi(
    val hasKey: Boolean = false,
    val hasProject: Boolean = false,
    val vm: CloudVmState = CloudVmState.NONE,
    val envShort: String? = null,
    val budget: Long = AgyCloudClient.DEFAULT_BUDGET,
    /** null = idle; else « start », « upload », « run », « download », « files », « status ». */
    val busy: String? = null,
    val result: String? = null,
    val error: CloudError? = null,
    val files: List<CloudFile>? = null,
    val lastFile: String? = null,
    /** What « Envoyer le projet » / « Compiler l’APK » would send, waiting for the person's tap (nothing has left yet). */
    val pending: PendingUpload? = null,
)

/**
 * The pre-upload summary: [plan] is exactly what will be sent; [apk] = the build follows the upload; [changed] = the
 * folder changed after an earlier summary, so this one replaces it (nothing was sent).
 */
data class PendingUpload(val plan: CloudJobs.UploadPlan, val apk: Boolean, val changed: Boolean = false)

/**
 * v22-ag: the card's logic. One VM per project (id in the app's private files), the person's Gemini key from the
 * Coffre ([key]). Every network call runs on Dispatchers.IO and only after a tap; [refresh] reads local state only.
 * One controller per app process ([MainViewModel] holds it), so a rotation keeps the running job and its Annuler; the
 * view model calls [cancel] when it is cleared, and a remote run the app lost track of is cancelled at the next job.
 */
class AgyCloudController(
    private val scope: CoroutineScope,
    private val key: () -> String?,
    private val project: () -> Pair<String, File>?,
    private val dataDir: File,
    private val prefs: android.content.SharedPreferences?,
    private val client: AgyCloudClient = AgyCloudClient(key),
    private val pollMs: Long = 5_000L,
    private val io: kotlin.coroutines.CoroutineContext = Dispatchers.IO,
    /** A cloud task the card waits on longer than this is cancelled remotely (the same bound as a heavy job). */
    private val maxWaitMs: Long = 90 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The offload used by « Compiler l’APK » and to make the VM (tests pass one with a fake clock/sleep). */
    private val offload: (CloudEnvStore, () -> Long, (Long) -> Unit) -> CloudOffload = { st, budget, sleep ->
        CloudOffload(client, st, budget, sleep = sleep, pollMs = pollMs, clock = clock)
    },
) {
    private val store = CloudEnvStore(File(dataDir, "envs.json"))
    private val _ui = MutableStateFlow(AgyCloudUi(budget = prefs?.getLong(PREF_BUDGET, AgyCloudClient.DEFAULT_BUDGET) ?: AgyCloudClient.DEFAULT_BUDGET))
    val ui: StateFlow<AgyCloudUi> = _ui.asStateFlow()

    /** The running job and its own stop flag (a blocking call cannot see coroutine cancellation). */
    private class Running(val job: Job, val stop: AtomicBoolean) {
        @Volatile var ended = false
    }
    @Volatile private var running: Running? = null

    /** Guards [running]'s end against Annuler, so « Arrêt en cours… » can never outlive the job it names. */
    private val lock = Any()

    companion object {
        const val PREF_BUDGET = "agy_cloud_budget"
        fun create(context: Context, scope: CoroutineScope, key: () -> String?, project: () -> Pair<String, File>?): AgyCloudController {
            val dir = File(context.filesDir, "agy-cloud")
            val c = AgyCloudController(scope, key, project, dir, context.getSharedPreferences("agy_cloud", Context.MODE_PRIVATE))
            // A tar a killed process left (up to 400 MB, either name) is garbage; the sweep keeps any tar this process
            // wrote and is skipped while a job of this process runs (another lane's offload included); a leftover skipped
            // then goes at the next start.
            // Off the main thread (the controller is made at the first composition).
            scope.launch(Dispatchers.IO) { CloudJobs.sweepLeftovers(dir) }
            return c
        }
    }

    /** Local state only (key present, project open, a VM id remembered): no network. */
    fun refresh() {
        scope.launch(io) {
            val hasKey = runCatching { !key().isNullOrBlank() }.getOrDefault(false)
            val p = runCatching { project() }.getOrNull()
            val env = p?.let { store.get(it.first) }
            _ui.update {
                it.copy(
                    hasKey = hasKey, hasProject = p != null,
                    vm = if (env == null) CloudVmState.NONE else if (it.vm == CloudVmState.NONE || it.envShort != env.take(8)) CloudVmState.SLEEPING else it.vm,
                    envShort = env?.take(8),
                )
            }
        }
    }

    fun setBudget(tokens: Long) {
        prefs?.edit()?.putLong(PREF_BUDGET, tokens)?.apply()
        _ui.update { it.copy(budget = tokens) }
    }

    private fun newOffload(stop: AtomicBoolean) = offload(store, { _ui.value.budget }) { ms ->
        // A blocking wait that still hears Annuler within a tenth of a second.
        val end = clock() + ms
        while (!stop.get() && clock() < end) Thread.sleep(minOf(100L, ms))
    }

    /** One task for the agent in this project's VM (made on first use), run in the background and polled. */
    fun runTask(text: String) {
        if (text.isBlank()) return
        launch("run") { p, stop ->
            val env = newOffload(stop).liveEnv(p.first, stop::get) { s -> if (!stop.get()) _ui.update { it.copy(busy = s) } } ?: return@launch
            if (!stop.get()) _ui.update { it.copy(busy = "run") }
            var r = client.run(text.trim(), env, _ui.value.budget, background = true)
            val runId = r.id
            CloudOffload.track(store, p.first, runId)
            _ui.update { it.copy(vm = CloudVmState.ACTIVE, envShort = env.take(8)) }
            var misses = 0
            val started = clock()
            try {
                while (!r.done) {
                    if (stop.get()) {
                        runCatching { client.cancel(r.id) }
                        return@launch
                    }
                    if (clock() - started > maxWaitMs) {
                        runCatching { client.cancel(r.id) }
                        throw CloudException(CloudError.TIMEOUT, "")
                    }
                    delay(pollMs shl misses.coerceAtMost(4))
                    r = try {
                        client.interaction(r.id).also { misses = 0 }
                    } catch (e: CloudException) {
                        if ((e.error == CloudError.NETWORK || e.error == CloudError.SERVER) && ++misses <= CloudOffload.MAX_POLL_MISSES) continue
                        runCatching { client.cancel(r.id) }
                        throw e
                    }
                }
            } catch (e: CancellationException) {
                // The app is closing (view model cleared): Google must not keep spending the budget unwatched.
                val id = r.id
                withContext(NonCancellable) { runCatching { client.cancel(id) } }
                throw e
            } finally {
                CloudOffload.untrack(store, p.first, runId)
            }
            _ui.update { it.copy(result = r.text.ifBlank { r.status }) }
        }
    }

    /**
     * « Envoyer des fichiers »: first only counts what would leave the phone ([CloudJobs.plan]: files, size, secrets
     * kept back) and shows it ([AgyCloudUi.pending]); nothing is sent before [confirmUpload].
     */
    fun sendProject() = prepare(apk = false)

    /** « Compiler l’APK dans le cloud »: the same summary first, then upload + build + download on [confirmUpload]. */
    fun buildApk() = prepare(apk = true)

    private fun prepare(apk: Boolean) = launch("plan") { p, stop ->
        val plan = CloudJobs.plan(p.second, cancelled = stop::get)
        if (!stop.get()) _ui.update { it.copy(pending = PendingUpload(plan, apk)) }
    }

    /** The person's tap on the summary: sends exactly what it listed (or shows the new summary if the folder changed). */
    fun confirmUpload() {
        val pending = _ui.value.pending ?: return
        if (pending.plan.tooBig) return
        if (running?.ended == false) return
        _ui.update { it.copy(pending = null) }
        if (pending.apk) uploadAndBuild(pending) else upload(pending)
    }

    fun dismissUpload() = _ui.update { it.copy(pending = null) }

    private fun upload(pending: PendingUpload) = launch("upload") { p, stop ->
        val env = newOffload(stop).liveEnv(p.first, stop::get) { s -> if (!stop.get()) _ui.update { it.copy(busy = s) } } ?: return@launch
        if (!stop.get()) _ui.update { it.copy(busy = "upload") }
        val tar = File(dataDir.apply { mkdirs() }, "${CloudJobs.TAR_PREFIX}${System.nanoTime()}.tar")
        try {
            val packed = CloudJobs.pack(p.second, tar, expectedBytes = pending.plan.bytes, cancelled = stop::get)
            if (packed != pending.plan) {
                _ui.update { it.copy(pending = PendingUpload(packed, apk = false, changed = true)) }
                return@launch
            }
            if (!stop.get()) client.upload(env, CloudJobs.REMOTE_DIR + "/", tar, extract = true, cancelled = stop::get)
        } finally {
            tar.delete()
        }
        if (!stop.get()) _ui.update { it.copy(result = null, vm = CloudVmState.ACTIVE, envShort = env.take(8)) }
    }

    /** Lists the VM's files (for « Récupérer »). */
    fun listFiles() = launch("files") { p, _ ->
        val env = liveEnv(p.first)
        if (env == null) {
            _ui.update { it.copy(files = emptyList(), vm = CloudVmState.EXPIRED) }
            return@launch
        }
        _ui.update { it.copy(files = client.files(env, "workspace").filter { f -> !f.directory }.take(300)) }
    }

    fun closeFiles() = _ui.update { it.copy(files = null) }

    /** Downloads one VM file into the project's cloud/ folder. */
    fun fetch(path: String) = launch("download") { p, _ ->
        val env = liveEnv(p.first) ?: return@launch
        val dest = CloudPaths.localTarget(p.second, path, directory = false)
        // A .part left by a killed process (only one job runs at a time).
        dest.parentFile?.listFiles { f -> f.name.startsWith(".") && f.name.endsWith(".part") }?.forEach { it.delete() }
        client.download(env, path, dest)
        _ui.update { it.copy(files = null, lastFile = "cloud/" + dest.name) }
    }

    /** Builds the debug APK in the VM and brings it back (heavy job offload), after [confirmUpload]. */
    private fun uploadAndBuild(pending: PendingUpload) = launch("run") { p, stop ->
        val r = newOffload(stop).run(
            p.first, CloudJob(CloudJobKind.GRADLE_APK, p.second, "app/build/outputs/apk/debug/app-debug.apk"), dataDir.apply { mkdirs() },
            cancelled = stop::get, progress = { s -> if (!stop.get()) _ui.update { it.copy(busy = s) } }, approved = pending.plan,
        )
        when (r.summary) {
            CloudOffload.CHANGED -> _ui.update { it.copy(pending = PendingUpload(r.plan ?: pending.plan, apk = true, changed = true)) }
            CloudOffload.TIMEOUT -> throw CloudException(CloudError.TIMEOUT, "")
            CloudOffload.CANCELLED -> Unit
            else -> _ui.update { it.copy(result = r.summary, lastFile = r.artifact?.let { f -> "cloud/" + f.name }) }
        }
    }

    fun deleteVm() = launch("status") { p, _ ->
        store.get(p.first)?.let { client.delete(it) }
        store.put(p.first, null)
        _ui.update { it.copy(vm = CloudVmState.NONE, envShort = null, files = null) }
    }

    /**
     * Annuler: raises the job's stop flag. The job checks it between steps, every 64 KB of an upload and at each poll,
     * then cancels the remote run itself (cancelling the coroutine instead would skip that remote cancel and leave
     * Google's run spending tokens). Also called by the view model when the app closes.
     */
    fun cancel() = synchronized(lock) {
        val r = running ?: return@synchronized
        r.stop.set(true)
        if (!r.ended) _ui.update { it.copy(busy = "cancel") }
    }

    private fun liveEnv(project: String): String? {
        val env = store.get(project) ?: return null
        if (client.environment(env) == null) {
            store.put(project, null)
            return null
        }
        return env
    }

    /** Starts [block] unless a job is still running (a cancelled job counts until it has really ended). */
    private fun launch(step: String, block: suspend (Pair<String, File>, AtomicBoolean) -> Unit) = synchronized(lock) {
        if (running?.ended == false) return@synchronized
        val stop = AtomicBoolean(false)
        _ui.update { it.copy(busy = step, error = null, result = null, lastFile = null) }
        val job = scope.launch(io, start = CoroutineStart.LAZY) {
            try {
                val hasKey = !key().isNullOrBlank()
                val p = project()
                _ui.update { it.copy(hasKey = hasKey, hasProject = p != null) }
                if (hasKey && p != null) block(p, stop)
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudException) {
                if (!stop.get()) _ui.update { it.copy(error = e.error) }
            } catch (e: java.io.IOException) {
                // A full disk (ENOSPC while writing the tar or a download) is not a network problem.
                val full = e.message.orEmpty().let { m -> "ENOSPC" in m || "No space left" in m }
                if (!stop.get()) _ui.update { it.copy(error = if (full) CloudError.DISK else CloudError.NETWORK) }
            } catch (e: org.json.JSONException) {
                _ui.update { it.copy(error = CloudError.API_CHANGED) }
            } catch (e: Exception) {
                if (!stop.get()) _ui.update { it.copy(error = CloudError.FAILED) }
            }
        }
        val self = Running(job, stop)
        running = self
        job.invokeOnCompletion {
            synchronized(lock) {
                self.ended = true
                if (running === self) _ui.update { it.copy(busy = null) }
            }
        }
        job.start()
    }
}
