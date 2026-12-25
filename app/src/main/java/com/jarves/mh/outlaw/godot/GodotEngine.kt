package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.engine.LocalEngine
import com.jarves.mh.outlaw.engine.LocalEngineInstall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import com.jarves.mh.runtime.GuestQuiet
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.ZipInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** The official Godot build Outlaw downloads on demand (MIT; never in the APK). Measured 2026-10-26 on 4.7.2-stable. */
object GodotDist {
    const val VERSION = "4.7.2"
    const val VERSION_DIR = "4.7.2.stable"
    private const val BASE = "https://github.com/godotengine/godot/releases/download/4.7.2-stable/"
    const val ZIP_URL = BASE + "Godot_v4.7.2-stable_linux.arm64.zip"
    const val ZIP_ENTRY = "Godot_v4.7.2-stable_linux.arm64"
    /** From the release's SHA512-SUMS.txt. */
    const val ZIP_SHA512 = "dd59918da086bd49bde2f5450b5e567ff8650cbde9abbd7b8f4ca1197ff8c609baa38834666d032deafb47099078d7822279e2a0e06e5665745468f26533e7e2"
    const val DOWNLOAD_MB = 77L
    const val INSTALLED_MB = 138L
    /** Room kept free besides the files themselves (the zip sits next to the binary while it unpacks). */
    const val MARGIN_MB = 150L

    /** The 1.28 GB template bundle: Outlaw reads only the entries it needs with HTTP range requests ([RangeZip]). */
    const val TPZ_URL = BASE + "Godot_v4.7.2-stable_export_templates.tpz"

    enum class Template(val entry: String, val file: String, val crc: Long, val bytes: Long) {
        VERSION_TXT("templates/version.txt", "version.txt", 0x44969cbdL, 13L),
        WEB("templates/web_nothreads_release.zip", "web_nothreads_release.zip", 0x795d38e9L, 10_245_903L),
        ANDROID("templates/android_release.apk", "android_release.apk", 0xda68e8d4L, 104_803_333L),
    }
}

/** Downloads, abstracted for tests. Implementations never log URLs with secrets (these URLs carry none). */
interface GodotDownloader {
    /** Whole file to [dest]; [onBytes] (done, total or null); returns normally or throws IOException/CancellationException. */
    suspend fun download(url: String, dest: File, onBytes: (Long, Long?) -> Unit)
    /** Total size of [url] (follows redirects). */
    suspend fun length(url: String): Long
    /** Bytes [from]..[toInclusive] of [url]. */
    suspend fun range(url: String, from: Long, toInclusive: Long): ByteArray
}

/** What a Godot tool gets: a client for this project's bridge, or why there is none (said to the model and the card). */
sealed interface GodotConnect {
    data class Ready(val client: GodotBridgeClient) : GodotConnect
    data class Unavailable(val content: String, val summary: String) : GodotConnect
    /**
     * R5: the project's autoloads (Godot runs them before the bridge's own code) need the person's OK or cannot be
     * checked; Godot was not started ([GodotAutoloads]).
     */
    data class AutoloadsNeedApproval(val verdict: GodotAutoloads.Verdict) : GodotConnect
}

/** The part of [GodotEngine] the tools use (a fake in tests). */
interface GodotTarget {
    suspend fun connect(context: ToolContext): GodotConnect
    /** A call to [client] ended with [reply]; a dead bridge is restarted on the next connect (only if [client] is the current one). */
    fun broken(reply: GodotReply, client: GodotBridgeClient? = null)
    /** Host folder of the Godot project inside an Outlaw project (« godot/ »). */
    fun projectDir(context: ToolContext): File = File(context.hostWorkspace, GodotEngine.PROJECT_DIR)
    suspend fun ensureTemplate(t: GodotDist.Template, onProgress: (Float) -> Unit = {}): Result<Unit> = Result.success(Unit)
    /** R5: the person said yes on the autoload card ([GodotAutoloads.Verdict.Flagged.approvalId]): the next start may run those exact bytes. */
    fun approveAutoloads(id: String) {}
}

/**
 * 2.2 « Godot dans Outlaw »: Godot 4 headless in Outlaw's Linux (PRoot), on the same [LocalEngine] contract as the
 * Blender engine (lane v22-bl). Installed by a tap (77 MB download, 138 MB on disk, SHA-512 checked), started when an
 * agent first needs it (`godot --headless -s outlaw_godot_bridge.gd`, ~110 MB RAM measured on x86), kept warm while a
 * mission runs, stopped by the bridge itself after [IDLE_MIN] idle minutes. Export templates come later, one at a time.
 *
 * Non vérifié sur téléphone: the PRoot run, the arm64 binary under PRoot, memory on the itel.
 */
class GodotEngine(
    private val exec: LinuxExec,
    private val downloader: GodotDownloader,
    private val bridgeSource: () -> String,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val readyTimeoutMs: Long = 30_000,
    private val random: SecureRandom = SecureRandom(),
    /** The pinned build (tests pin their own small archive). */
    private val zipUrl: String = GodotDist.ZIP_URL,
    private val zipSha512: String = GodotDist.ZIP_SHA512,
    private val zipEntry: String = GodotDist.ZIP_ENTRY,
    /**
     * Outlaw's app-private file for the approval key (never inside the Linux home): the bridge keys the person's
     * remembered yeses with it, so a child process cannot forge them, and they stay valid after a restart.
     * Null (tests that don't care) = a fresh key per engine.
     */
    private val approvalKeyFile: File? = null,
    /**
     * R6: Outlaw's app-private file of the autoload cards the person said yes to (approval ids over paths + SHA-256), so
     * a yes holds after an app restart. Never inside the Linux home. Null (tests that don't care) = memory only.
     */
    private val approvedAutoloadsFile: File? = null,
) : LocalEngine, GodotTarget {
    override val id: String = "godot"

    private val state = MutableStateFlow<LocalEngineInstall>(LocalEngineInstall.Checking)
    override val install: StateFlow<LocalEngineInstall> = state

    private var installJob: Job? = null
    private val runLock = Mutex()
    @Volatile private var running: Running? = null

    private class Running(val project: String, val client: GodotBridgeClient, val job: Job, val token: String)

    private fun home(): File? = exec.guestHome()
    private fun dir(home: File) = File(home, INSTALL_REL)
    private fun bin(home: File) = File(dir(home), "godot")
    private fun marker(home: File) = File(dir(home), "installed.json")
    private fun templatesDir(home: File) = File(home, ".local/share/godot/export_templates/${GodotDist.VERSION_DIR}")

    private fun freeMb(home: File): Long = (home.usableSpace / 1_000_000L)

    override suspend fun refresh(): LocalEngineInstall = withContext(Dispatchers.IO) {
        val s = computeState()
        if (installJob?.isActive != true) state.value = s
        s
    }

    private fun computeState(): LocalEngineInstall {
        if (!exec.available()) return LocalEngineInstall.NoLinux
        val home = home() ?: return LocalEngineInstall.NoLinux
        val m = marker(home)
        if (m.isFile && bin(home).isFile) {
            val v = runCatching { JSONObject(m.readText()).optString("version") }.getOrNull()
            if (!v.isNullOrBlank()) return LocalEngineInstall.Installed(v)
        }
        val free = freeMb(home)
        val need = GodotDist.DOWNLOAD_MB + GodotDist.INSTALLED_MB + GodotDist.MARGIN_MB
        return if (free < need) LocalEngineInstall.NoSpace(need, free)
        else LocalEngineInstall.NotInstalled(GodotDist.DOWNLOAD_MB, GodotDist.INSTALLED_MB, free)
    }

    override fun startInstall() {
        if (installJob?.isActive == true) return
        installJob = scope.launch {
            try {
                doInstall()
            } catch (e: CancellationException) {
                cleanupPartial()
                state.value = computeState()
                throw e
            } catch (e: Exception) {
                cleanupPartial()
                state.value = LocalEngineInstall.Failed(reason(e))
            }
        }
    }

    override fun cancelInstall() {
        installJob?.cancel()
    }

    private fun cleanupPartial() {
        val home = home() ?: return
        File(dir(home), ZIP_PART).delete()
        File(dir(home), "godot.part").delete()
    }

    private suspend fun doInstall() {
        val before = computeState()
        if (before is LocalEngineInstall.Installed) { state.value = before; return }
        if (before is LocalEngineInstall.NoLinux || before is LocalEngineInstall.NoSpace) { state.value = before; return }
        val home = home() ?: return
        state.value = LocalEngineInstall.Installing(null, LocalEngineInstall.Installing.Step.PREPARE)
        val d = dir(home)
        if (!GodotSafePaths.ensureDir(home, d)) { state.value = LocalEngineInstall.Failed("unsafe_path"); return }
        val zip = File(d, ZIP_PART)
        state.value = LocalEngineInstall.Installing(0f, LocalEngineInstall.Installing.Step.DOWNLOAD)
        var last = 0f
        downloader.download(zipUrl, zip) { done, total ->
            val t = total ?: (GodotDist.DOWNLOAD_MB * 1_000_000L)
            val p = (done.toFloat() / t.coerceAtLeast(1L)).coerceIn(0f, 1f) * 0.8f
            if (p > last + 0.005f) { last = p; state.value = LocalEngineInstall.Installing(p, LocalEngineInstall.Installing.Step.DOWNLOAD) }
        }
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        state.value = LocalEngineInstall.Installing(0.82f, LocalEngineInstall.Installing.Step.INSTALL)
        val ctx = kotlinx.coroutines.currentCoroutineContext()
        if (!sha512(zip) { ctx.ensureActive() }.equals(zipSha512, ignoreCase = true)) {
            zip.delete()
            throw IOException("checksum")
        }
        val part = File(d, "godot.part")
        ZipInputStream(zip.inputStream().buffered()).use { zin ->
            var found = false
            while (true) {
                val e = zin.nextEntry ?: break
                if (!e.isDirectory && e.name == zipEntry) {
                    part.outputStream().use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            ctx.ensureActive()   // a cancel during the 138 MB unpack stops it (critic r1 SHOULD-4)
                            val n = zin.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                        }
                    }
                    found = true
                    break
                }
            }
            if (!found) throw IOException("archive")
        }
        zip.delete()
        val b = bin(home)
        b.delete()
        if (!part.renameTo(b)) throw IOException("rename")
        b.setExecutable(true, true)
        state.value = LocalEngineInstall.Installing(0.95f, LocalEngineInstall.Installing.Step.INSTALL)
        writeSupportFiles(home)
        marker(home).writeText(JSONObject().put("version", GodotDist.VERSION).put("sha512", zipSha512).toString())
        state.value = LocalEngineInstall.Installed(GodotDist.VERSION)
    }

    /**
     * The bridge script, and what Godot's Android export only CHECKS for (measured): an « Android SDK » with adb and
     * apksigner, and a « Java SDK » with bin/java. Stubs, 3 small shell files: the APK comes out unsigned and Outlaw signs
     * it in the app ([GameApkSigner]), so no SDK and no Java go into the phone's Linux.
     */
    internal fun writeSupportFiles(home: File) {
        val d = dir(home)
        File(d, BRIDGE_FILE).writeText(bridgeSource())
        val sdk = File(d, "stub-sdk")
        stub(File(sdk, "platform-tools/adb"), "echo 'Outlaw: no adb (export only)' >&2; exit 1")
        stub(File(sdk, "build-tools/35.0.0/apksigner"), "echo 'Outlaw signs the APK in the app' >&2; exit 1")
        stub(File(d, "stub-java/bin/java"), "echo 'Outlaw: no Java here' >&2; exit 1")
        stub(File(d, "stub-java/bin/keytool"), "exit 1")
        val settings = File(home, ".config/godot/editor_settings-4.7.tres")
        settings.parentFile?.mkdirs()
        settings.writeText(
            "[gd_resource type=\"EditorSettings\" format=3]\n\n[resource]\n" +
                "export/android/android_sdk_path = \"$GUEST_HOME/$INSTALL_REL/stub-sdk\"\n" +
                "export/android/java_sdk_path = \"$GUEST_HOME/$INSTALL_REL/stub-java\"\n",
        )
    }

    private fun stub(f: File, body: String) {
        f.parentFile?.mkdirs()
        f.writeText("#!/bin/sh\n$body\n")
        f.setExecutable(true, true)
    }

    override suspend fun ensureTemplate(t: GodotDist.Template, onProgress: (Float) -> Unit): Result<Unit> = withContext(Dispatchers.IO) {
        val home = home() ?: return@withContext Result.failure(IOException("no_linux"))
        val td = templatesDir(home)
        // Steer 5: the agent's Linux code could link this folder anywhere the app can write; never download through a link.
        if (!GodotSafePaths.ensureDir(home, td) || listOf(GodotDist.Template.VERSION_TXT, t).any { java.nio.file.Files.isSymbolicLink(File(td, it.file).toPath()) }) {
            return@withContext Result.failure(IOException("unsafe_path"))
        }
        val wanted = listOf(GodotDist.Template.VERSION_TXT, t)
        // A file counts only with its size AND the CRC marker written after a verified extraction (critic r1 SHOULD-3).
        val missing = wanted.filter { !templateOk(File(td, it.file), it) }
        if (missing.isEmpty()) return@withContext Result.success(Unit)
        val needMb = missing.sumOf { it.bytes } / 1_000_000L + 50L
        if (freeMb(home) < needMb) return@withContext Result.failure(IOException("no_space:$needMb"))
        try {
            RangeZip.extract(downloader, GodotDist.TPZ_URL, missing.associate { it.entry to (File(td, it.file) to it.crc) }, onProgress)
            missing.forEach { File(td, it.file + CRC_MARK).writeText("%08x".format(it.crc)) }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun templateOk(f: File, t: GodotDist.Template): Boolean =
        f.length() == t.bytes && runCatching { File(f.path + CRC_MARK).readText().trim() }.getOrNull() == "%08x".format(t.crc)

    /** Connects to this project's bridge, starting Godot when needed. */
    override suspend fun connect(context: ToolContext): GodotConnect = runLock.withLock {
        val st = computeState()
        if (st !is LocalEngineInstall.Installed) {
            return@withLock GodotConnect.Unavailable(
                "error: Godot is not installed in Outlaw yet (${GodotDist.DOWNLOAD_MB} MB download). Tell the person: " +
                    "« Installe Godot dans Réglages › Connecteurs › Godot ». You may call this tool again later in the conversation: " +
                    "once it is installed it works, without waiting for the person to tell you; " +
                    "try it once per later message, never in a loop.",
                GodotTexts.current.notInstalled,
            )
        }
        val home = home() ?: return@withLock GodotConnect.Unavailable("error: Outlaw's Linux is not installed", GodotTexts.current.noLinux)
        val project = projectDir(context)
        val guestProject = context.guestWorkspace.trimEnd('/') + "/" + PROJECT_DIR
        val r = running
        if (r != null && r.job.isActive && r.project == guestProject) {
            if (withContext(Dispatchers.IO) { r.client.verifiedPing(5_000) }) return@withLock GodotConnect.Ready(r.client)
        }
        r?.let { stopRunning(it) }
        ensureProject(project, context.projectSlug)
        val runDir by lazy { File(home, RUN_REL).apply { mkdirs() } }
        val key by lazy { approvalKey() }
        // R8b (critic R8-final SHOULD 1): the verdict below is pinned to every file-system observation the pre-flight made.
        // Just before each start and once the bridge is up, the pin is read again; anything different means Godot may be
        // loading bytes nobody checked, so that Godot is stopped and the check runs again from the new bytes. Files still
        // changing after START_TRIES checks are Unresolved: nothing is started on them. Each try has its own ready
        // deadline, so a project that keeps changing can hold this call for up to START_TRIES × readyTimeoutMs.
        // F4 closes what R8b left open (a change made and undone inside Godot's start-up, a lasting swap whose start-up code
        // ran once): see the quiet window below.
        var moved: List<String> = emptyList()
        var quietBroken: String? = null
        for (attempt in 1..START_TRIES) {
            // F4 (closes critic R8b SHOULD 1): the whole try, from the check to the pin read once the bridge is up, runs in a
            // quiet window: every other process this app started is paused, no other guest process starts, and Outlaw's own
            // file writes wait (GuestQuiet). Nothing but this Godot can change the files between the check and Godot's own
            // reads, so a change made and undone inside the start-up can no longer slip by, and a lasting swap can no longer
            // run its start-up code once before being caught. The pin is still re-read (it now also catches a window that
            // broke, e.g. past its deadline). The window ends with the try, so a waiting card never holds the others paused.
            val candidates = PORTS.map { argv(guestProject, it) }
            // Steer (F4 review): only the processes that can write into this project are paused (GuestQuiet scope).
            val step = GuestQuiet.hold(readyTimeoutMs + QUIET_SLACK_MS, allowSpawn = { spawn ->
                candidates.any { c -> spawn.size >= c.size && spawn.subList(spawn.size - c.size, spawn.size) == c }
            }, scope = project) { window -> startOnce(context, home, project, guestProject, { runDir }, { key }, window) }
            when (step) {
                is Step.Done -> return@withLock step.result
                is Step.Moved -> { moved = step.paths; quietBroken = null }
                is Step.QuietBroken -> quietBroken = step.reason
            }
        }
        quietBroken?.let { why ->
            return@withLock GodotConnect.Unavailable(
                "error: Godot did not start: Outlaw could not keep the project still while Godot started ($why). Retry once.",
                GodotTexts.current.noStart,
            )
        }
        GodotConnect.AutoloadsNeedApproval(GodotAutoloads.Verdict.Unresolved(moved.map { "$it ${GodotAutoloads.CHANGED_MARK}" }))
    }

    private sealed interface Step {
        data class Done(val result: GodotConnect) : Step
        data class Moved(val paths: List<String>) : Step
        data class QuietBroken(val reason: String) : Step
    }

    /** One start inside a quiet window (F4): the check, the start, the bridge's proof, the pin read again. */
    private suspend fun startOnce(
        context: ToolContext,
        home: File,
        project: File,
        guestProject: String,
        runDirOf: () -> File,
        keyOf: () -> String,
        window: GuestQuiet.Window,
    ): Step {
        window.broken?.let { return Step.QuietBroken(it) }
        var moved: List<String>
        // R5: Godot runs the project's autoloads before the bridge's own code, so they are checked here, before the start.
        val pinned = withContext(Dispatchers.IO) { GodotAutoloads.pinnedPreflight(project, dir(home)) }
        val pre = pinned.verdict
        when (pre) {
            is GodotAutoloads.Verdict.Clean -> Unit
            is GodotAutoloads.Verdict.Flagged -> if (!autoloadApproved(project, pre.approvalId)) {
                synchronized(shownCards) { shownCards[pre.approvalId] = project to context.projectId }
                return Step.Done(GodotConnect.AutoloadsNeedApproval(pre))
            }
            is GodotAutoloads.Verdict.Unresolved -> return Step.Done(GodotConnect.AutoloadsNeedApproval(pre))
        }
        // R6 (one card, not two): the bytes the person said yes to on the autoload card reach the bridge, which checks
        // each SHA-256 again and treats those exact contents as approved, so its own project scan does not ask again.
        val approvedLines = (pre as? GodotAutoloads.Verdict.Flagged)?.files.orEmpty()
            .filter { f -> f.path.none { it < ' ' || it == '\u007f' } }   // a line per file: no path can add a line of its own
            .joinToString("") { "a ${it.path} ${it.sha256}\n" }
        var lastErr: String? = null
        // One deadline for the whole start, whatever the number of ports tried (critic r1: one per port tripled it).
        val deadline = System.currentTimeMillis() + readyTimeoutMs
        for (port in PORTS) {
            if (System.currentTimeMillis() >= deadline) break
            moved = withContext(Dispatchers.IO) { pinned.pin.changed() }
            if (moved.isNotEmpty()) return Step.Moved(moved)
            val tokenFile = File(runDirOf(), "token")
            val readyFile = File(runDirOf(), "ready.json").apply { delete() }
            val token = newToken()
            writePrivate(tokenFile, token + "\n" + keyOf() + "\n" + approvedLines)
            val argv = argv(guestProject, port)
            val job = scope.launch {
                exec.run(argv, ExecDir(project, guestProject), env = emptyMap(), timeoutMs = MAX_RUN_MS)
            }
            var ready = -1
            var err: String? = null
            while (System.currentTimeMillis() < deadline && job.isActive) {
                if (readyFile.isFile) {
                    val o = runCatching { JSONObject(readyFile.readText()) }.getOrNull()
                    if (o != null) {
                        if (o.optBoolean("ok")) ready = o.optInt("port", -1) else err = o.optString("error")
                        break
                    }
                }
                delay(150)
            }
            tokenFile.delete()
            if (ready > 0) {
                val client = GodotBridgeClient(ready, { token })
                // Steer 4 / round-3 S1: only a process that proves it holds the token, before the token is sent, is Outlaw's
                // bridge (a squatter on the port never sees the token).
                if (withContext(Dispatchers.IO) { client.verifiedPing(5_000) }) {
                    // R8b: what this Godot loaded at start must still be what was checked; else it is never used.
                    moved = withContext(Dispatchers.IO) { pinned.pin.changed() }
                    if (moved.isNotEmpty() || !window.intact) {
                        runCatching { client.callIo("shutdown", timeoutMs = 3_000) }
                        job.cancel()
                        return if (moved.isNotEmpty()) Step.Moved(moved) else Step.QuietBroken(window.broken ?: "broken")
                    }
                    synchronized(this) { running = Running(guestProject, client, job, token) }
                    return Step.Done(GodotConnect.Ready(client))
                }
                err = "not_the_bridge"
            }
            job.cancel()
            lastErr = err
            if (err != "port_taken") break   // another port only helps when this one was taken
        }
        return Step.Done(GodotConnect.Unavailable(
            "error: Godot did not start" + (lastErr?.let { " ($it)" } ?: "") + ". It may be short on memory: ask the person to close other apps, then retry once.",
            if (lastErr == "port_taken") GodotTexts.current.portTaken else GodotTexts.current.noStart,
        ))
    }

    internal fun argv(guestProject: String, port: Int = PORT): List<String> = listOf(
        "$GUEST_HOME/$INSTALL_REL/godot", "--headless", "--path", guestProject,
        "-s", "$GUEST_HOME/$INSTALL_REL/$BRIDGE_FILE", "--",
        "--port=$port", "--idle-min=$IDLE_MIN",
        "--token-file=$GUEST_HOME/$RUN_REL/token", "--ready-file=$GUEST_HOME/$RUN_REL/ready.json",
    )

    /**
     * The autoload cards the person said yes to, kept in [approvedAutoloadsFile] (app-private, owner-only) so a yes holds
     * after an app restart. R7 (critic R6 SHOULD 4): each yes is tied to its project — the stored key is SHA-256 of the
     * project root + the card id (itself over every path + SHA-256 of its bytes) — so the same bytes in another project
     * ask again, and [forgetProject] drops a deleted project's yeses. The id → project link comes from the connect that
     * showed the card; a yes for a card this process never showed approves nothing.
     */
    internal val yesStore = AutoloadYesStore(approvedAutoloadsFile)
    private val shownCards = HashMap<String, Pair<File, String>>()

    private fun autoloadApproved(project: File, id: String): Boolean = yesStore.contains(project, id)

    override fun approveAutoloads(id: String) {
        if (!id.matches(KEY_RE)) return
        val (project, ownerId) = synchronized(shownCards) { shownCards[id] } ?: return
        yesStore.add(project, id, ownerId)
    }

    /** R7: the project at [project] was deleted: its autoload yeses go with it. */
    fun forgetProject(project: File) = yesStore.forget(project)

    override fun broken(reply: GodotReply, client: GodotBridgeClient?) {
        if (reply != GodotReply.Dropped && reply != GodotReply.NotFound && reply != GodotReply.BadToken) return
        // A late failure of an older client must not kill a Godot started since (critic r1 SHOULD-6).
        val dead = synchronized(this) {
            val r = running ?: return
            if (client != null && r.client !== client) return
            running = null
            r
        }
        dead.job.cancel()
    }

    private suspend fun stopRunning(r: Running) {
        runCatching { r.client.callIo("shutdown", timeoutMs = 3_000) }
        r.job.cancel()
        running = null
    }

    override suspend fun stop() {
        runLock.withLock { running?.let { stopRunning(it) } }
    }

    /**
     * 64 hex chars, created once in [approvalKeyFile] (owner-only, app storage) and reused; a fresh one when there is no
     * file. It reaches the bridge through the run folder's token file (line 2), which the bridge deletes after reading.
     * Honest limit (round-3 S2): inside the Linux everything runs as one user, so a process already running there during
     * the start could read that file; the key keys the bridge's remembered approvals, not the per-card approval ids.
     */
    private fun approvalKey(): String {
        val f = approvalKeyFile ?: return newToken() + newToken()
        val have = runCatching { f.readText().trim() }.getOrNull()
        if (have != null && have.matches(KEY_RE)) return have
        val k = newToken() + newToken()
        f.parentFile?.mkdirs()
        writePrivate(f, k)
        return k
    }

    private fun newToken(): String {
        val b = ByteArray(16)
        random.nextBytes(b)
        return b.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val PROJECT_DIR = "godot"
        const val PORT = 9877
        /** 9877 first (the protocol's default); two spares if another app holds it. Blender's engine uses 9878. */
        val PORTS = listOf(PORT, 9887, 9897)
        /** R8b: pre-flight checks per connect when the project keeps changing under it; then Unresolved, nothing started. */
        const val START_TRIES = 3
        /** F4: how much longer than the ready deadline a quiet window may last (the check and the pin reads). */
        const val QUIET_SLACK_MS = 10_000L
        /** R6: how many autoload yeses Outlaw keeps (each is one exact set of files). */
        const val AUTOLOAD_YES_MAX = 64
        const val IDLE_MIN = 10
        const val GUEST_HOME = "/root"
        const val INSTALL_REL = ".local/share/outlaw-godot/" + GodotDist.VERSION
        const val RUN_REL = ".outlaw/godot-run"
        const val BRIDGE_FILE = "outlaw_godot_bridge.gd"
        private const val ZIP_PART = "godot.zip.part"
        private const val CRC_MARK = ".crc"
        private const val MAX_RUN_MS = 6L * 3_600_000L
        private val KEY_RE = Regex("[0-9a-f]{64}")

        /** A new Godot project for an Outlaw project: phone portrait, Compatibility renderer (GLES3/WebGL2, light). */
        fun ensureProject(dir: File, slug: String) {
            dir.mkdirs()
            val f = File(dir, "project.godot")
            if (f.isFile) return
            val name = slug.replace("\"", "").ifBlank { "Jeu" }.take(60)
            f.writeText(
                "config_version=5\n\n[application]\nconfig/name=\"$name\"\n\n[display]\nwindow/size/viewport_width=720\n" +
                    "window/size/viewport_height=1280\nwindow/handheld/orientation=1\nwindow/stretch/mode=\"canvas_items\"\n\n" +
                    "[rendering]\nrenderer/rendering_method=\"gl_compatibility\"\nrenderer/rendering_method.mobile=\"gl_compatibility\"\n" +
                    "textures/vram_compression/import_etc2_astc=true\n",
            )
        }

        fun sha512(f: File, check: () -> Unit = {}): String {
            val md = MessageDigest.getInstance("SHA-512")
            f.inputStream().use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    check()
                    val n = input.read(buf)
                    if (n < 0) break
                    md.update(buf, 0, n)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun writePrivate(f: File, text: String) {
            f.delete()
            f.createNewFile()
            f.setReadable(false, false); f.setWritable(false, false)
            f.setReadable(true, true); f.setWritable(true, true)
            f.writeText(text)
        }

        /** A short reason for the card (never a URL, never a stack trace). */
        fun reason(e: Throwable): String = when (e.message) {
            "checksum" -> "checksum"
            "archive" -> "archive"
            else -> when (e) {
                is java.net.UnknownHostException, is java.net.ConnectException -> "network"
                is java.net.SocketTimeoutException -> "timeout"
                is IOException -> if ((e.message ?: "").contains("ENOSPC") || (e.message ?: "").contains("No space")) "no_space" else "io"
                else -> "error"
            }
        }

        @Volatile private var app: GodotEngine? = null

        /** One engine per app process (it owns the Godot process and its port). */
        fun forApp(context: android.content.Context, exec: LinuxExec): GodotEngine = app ?: synchronized(this) {
            app ?: GodotEngine(exec, HttpGodotDownloader(), bridgeSource = {
                context.assets.open("godot/$BRIDGE_FILE").use { it.readBytes().toString(Charsets.UTF_8) }
            }, approvalKeyFile = File(context.applicationContext.noBackupFilesDir, "godot-approval.key"),
                approvedAutoloadsFile = File(context.applicationContext.noBackupFilesDir, "godot-autoloads-approved")).also { app = it }
        }

        /** For Réglages: the same engine, on Outlaw's Linux (creates no Godot process). */
        fun forApp(context: android.content.Context): GodotEngine = app ?: forApp(
            context,
            com.jarves.mh.tools.impl.ProotLinuxExec(context.applicationContext, com.jarves.mh.runtime.RuntimeInstaller(context.applicationContext)),
        )

        fun current(): GodotEngine? = app

        /**
         * R7 (critic R6 SHOULD 4): Outlaw deleted the project at [workspaceDir]: its autoload yeses are dropped, from the
         * running engine or straight from the app-private file when no engine was made in this process.
         */
        fun forgetProject(context: android.content.Context, workspaceDir: File, projectId: String = "") {
            val store = app?.yesStore ?: AutoloadYesStore(File(context.applicationContext.noBackupFilesDir, "godot-autoloads-approved"))
            store.forgetWorkspace(workspaceDir, projectId)
        }
    }
}

/**
 * R7 (critic R6 SHOULD 4, NIT 4): the persisted autoload yeses, one line « <project key> <card id> » (both 64 hex). The
 * project key is SHA-256 of the project root's normalised path, so a yes holds for that project only. Newest last,
 * bounded to [MAX] (the oldest goes first). Written to a temp file then renamed, so a crash mid-write cannot lose the
 * list. An unreadable file or a junk line means a card again (fails safe); R6's lines without a project are dropped.
 */
internal class AutoloadYesStore(private val file: File?) {
    private val keys = LinkedHashSet<String>()
    private var loaded = false

    private fun load() {
        if (loaded) return
        loaded = true
        val f = file ?: return
        runCatching { f.readLines() }.getOrNull()?.map { it.trim() }?.filter { it.matches(LINE) }?.forEach { keys += it }
    }

    private fun save() {
        val f = file ?: return
        runCatching {
            f.parentFile?.mkdirs()
            val tmp = File(f.path + ".tmp")
            GodotEngine.writePrivate(tmp, keys.joinToString("") { "$it\n" })
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }

    fun contains(project: File, id: String): Boolean = synchronized(keys) {
        load(); val prefix = "${projectKey(project)} $id"
        keys.any { it == prefix || it.startsWith("$prefix ") }
    }

    fun add(project: File, id: String, ownerId: String = "") = synchronized(keys) {
        load()
        val k = "${projectKey(project)} $id" + if (ownerId.isEmpty()) "" else " ${ownerKey(ownerId)}"
        keys.remove(k)
        keys += k
        while (keys.size > MAX) keys.remove(keys.first())
        save()
    }

    fun forget(project: File) = synchronized(keys) {
        load()
        val p = projectKey(project) + " "
        if (keys.removeAll { it.startsWith(p) }) save()
    }

    /** Delete every yes tied to this owning project, including worktrees outside the workspace. Older unlabelled yeses
     * are swept by their actual project directory under the workspace (before the directory is deleted). */
    fun forgetWorkspace(workspaceDir: File, ownerId: String = "") = synchronized(keys) {
        load()
        val root = workspaceDir.canonicalFile
        val projectKeys = HashSet<String>()
        projectKeys += projectKey(File(root, GodotEngine.PROJECT_DIR))
        root.walkTopDown().onEnter { it == root || !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .filter { it.isDirectory && it.name == GodotEngine.PROJECT_DIR }
            .take(4000).forEach { projectKeys += projectKey(it) }
        val owner = if (ownerId.isEmpty()) "" else " ${ownerKey(ownerId)}"
        if (keys.removeAll { line -> line.substringBefore(' ') in projectKeys || (owner.isNotEmpty() && line.endsWith(owner)) }) save()
    }

    companion object {
        const val MAX = 64
        private val LINE = Regex("[0-9a-f]{64} [0-9a-f]{64}(?: [0-9a-f]{64})?")
        private fun hash(s: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        fun ownerKey(id: String): String = hash("outlaw-godot-owner\n$id")
        fun projectKey(project: File): String = hash("outlaw-godot-project\n" + project.canonicalFile.path)
    }
}
