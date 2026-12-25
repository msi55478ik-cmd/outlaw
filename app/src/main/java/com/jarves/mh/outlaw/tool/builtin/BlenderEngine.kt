package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.engine.LocalEngine
import com.jarves.mh.outlaw.engine.LocalEngineInstall
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom

/**
 * 2.2 « Blender dans Outlaw » (Guest 11:55Z « on va les mettre dans Outlaw directement, connecté à tout »): a headless
 * Blender inside Outlaw's Linux (PRoot, Ubuntu 24.04 arm64), driven by the same `outlaw_bridge.py` in server mode on
 * 127.0.0.1. No Blender UI, ever: `blender -b … --python outlaw_bridge.py -- --outlaw-server`.
 *
 * - Install on demand (a tap; GPL, so downloaded, never in the APK): Ubuntu noble's arm64 `blender` 4.0.2 — blender.org
 *   publishes no linux-arm64 build (download.blender.org Blender5.2/ lists linux-x64 only, checked 2026-10-26). Measured
 *   from the noble arm64 indexes: 270 packages beyond a git/python base, [DOWNLOAD_MB] MB to download, [INSTALLED_MB] MB
 *   installed; translations, docs and man pages are left out (dpkg path-exclude). Progress from apt's Status-Fd.
 * - Started when an agent first calls a Blender tool, for the project of that call (its `blender/scene.blend` reopened,
 *   the newer autosave reloaded); kept warm between calls; it quits by itself after [IDLE_EXIT_S] s without a call and
 *   starts again on the next one. A crash (non-zero exit, dropped call, no answer) relaunches on the next call and
 *   reloads the autosave.
 * - The token is random per launch, written to a private file Blender reads once at start (then deleted): never in
 *   argv, the log, a tool output or [toString].
 * - No GPU in the PRoot: renders use Cycles CPU (`--gl no`, measured: Blender aborts on a Workbench render without
 *   OpenGL); 4 render threads; small previews.
 *
 * Non vérifié sur téléphone: Blender 4.0.2 starting under PRoot, start time, render times, memory.
 */
class BlenderEngine(
    private val exec: LinuxExec,
    private val addonSource: () -> String,
    private val freeBytes: (File) -> Long = { it.usableSpace },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val port: Int = PORT,
    private val random: SecureRandom = SecureRandom(),
    private val readyTimeoutMs: Long = START_TIMEOUT_MS,
    private val idleExitS: Int = IDLE_EXIT_S,
    private val texts: () -> BlenderTexts = { BlenderTexts.current },
) : LocalEngine, BlenderTarget {
    override val id: String = ID
    override val engine: Boolean = true

    private val _install = MutableStateFlow<LocalEngineInstall>(LocalEngineInstall.Checking)
    override val install: StateFlow<LocalEngineInstall> = _install.asStateFlow()

    private val lock = Mutex()
    @Volatile private var installJob: Job? = null
    @Volatile private var running: Running? = null
    private val tail = StringBuilder()

    /** One live Blender. Not a data class: its [toString] must not print the token. */
    private class Running(val token: String, val project: String) {
        lateinit var job: Job
        @Volatile var port: Int = 0
        @Volatile var exitCode: Int? = null
        /** A call to THIS instance broke (S4: the flag belongs to one launch, never to whatever runs next). */
        @Volatile var broken: Boolean = false
        override fun toString(): String = "BlenderEngine.Running(127.0.0.1:$port)"
    }

    override fun toString(): String = "BlenderEngine(127.0.0.1:$port)"

    // ------------------------------------------------------------------------------------------------ install

    override suspend fun refresh(): LocalEngineInstall {
        if (!exec.available()) return LocalEngineInstall.NoLinux.also { _install.value = it }
        if (installJob?.isActive == true) return _install.value
        val r = exec.run(VERSION_ARGV, exec.toolsDir(), timeoutMs = 60_000)
        val v = parseVersion(r.output)
        val s = if (r.ok && v != null) LocalEngineInstall.Installed(v)
        else LocalEngineInstall.NotInstalled(DOWNLOAD_MB, INSTALLED_MB, freeMb())
        if (installJob?.isActive != true) _install.value = s
        return s
    }

    override fun startInstall() {
        if (installJob?.isActive == true) return
        installJob = scope.launch {
            try {
                if (!exec.available()) { _install.value = LocalEngineInstall.NoLinux; return@launch }
                val free = freeMb()
                if (free in 0 until NEED_FREE_MB) { _install.value = LocalEngineInstall.NoSpace(NEED_FREE_MB, free); return@launch }
                _install.value = LocalEngineInstall.Installing(null, LocalEngineInstall.Installing.Step.PREPARE)
                val lines = AptProgress.Lines { p ->
                    _install.value = LocalEngineInstall.Installing(p,
                        if (p < 0.5f) LocalEngineInstall.Installing.Step.DOWNLOAD else LocalEngineInstall.Installing.Step.INSTALL)
                }
                val r = exec.run(listOf("sh", "-c", INSTALL_SCRIPT), exec.toolsDir(), timeoutMs = INSTALL_TIMEOUT_MS, onOutput = lines::feed)
                val v = parseVersion(r.output.takeLast(4_000))
                _install.value = when {
                    r.ok && v != null -> LocalEngineInstall.Installed(v)
                    r.timedOut -> LocalEngineInstall.Failed("timeout")
                    else -> LocalEngineInstall.Failed(failureDetail(r.output))
                }
            } catch (e: CancellationException) {
                _install.value = LocalEngineInstall.NotInstalled(DOWNLOAD_MB, INSTALLED_MB, freeMb())
                throw e
            }
        }
    }

    /**
     * S3: « Annuler » only while apt is still downloading. Once dpkg unpacks (apt's pmstatus lines, Step.INSTALL),
     * killing it would leave apt broken for every agent, so the install finishes and the button is gone (UI).
     * A cancel that arrives then is ignored.
     */
    override fun cancelInstall() {
        val s = _install.value
        if (s is LocalEngineInstall.Installing && s.step == LocalEngineInstall.Installing.Step.INSTALL) return
        installJob?.cancel()
    }

    private fun freeMb(): Long {
        val dir = exec.guestHome()?.parentFile ?: return -1
        return runCatching { freeBytes(dir) / 1_000_000L }.getOrDefault(-1)
    }

    // ------------------------------------------------------------------------------------------------ run

    override fun broken(reply: BlenderReply, client: BlenderPhoneClient?) {
        val r = if (client == null) running else client.instance as? Running
        r?.broken = true
    }

    override suspend fun endedQuietly(client: BlenderPhoneClient): Boolean {
        val r = client.instance as? Running ?: return false
        if (r.broken) return false
        withTimeoutOrNull(QUIET_EXIT_WAIT_MS) { while (r.job.isActive) delay(50) }
        return !r.job.isActive && r.exitCode == 0
    }

    override suspend fun connect(context: ToolContext): BlenderConnect = lock.withLock {
        val t = texts()
        if (!exec.available()) return@withLock BlenderConnect.Unavailable(
            "error: Blender runs inside Outlaw's Linux environment, which is not installed. Ask the person to install it " +
                "(Réglages › Linux), then Blender (Réglages › Connecteurs › Blender).", t.noLinux,
        )
        if (_install.value !is LocalEngineInstall.Installed) refresh()
        if (_install.value !is LocalEngineInstall.Installed) return@withLock BlenderConnect.Unavailable(
            "error: Blender is not installed in Outlaw yet (about $DOWNLOAD_MB MB to download, $INSTALLED_MB MB on the phone). " +
                "Ask the person to install it: Réglages › Connecteurs › Blender › Installer. You may call this tool again later " +
                "in the conversation: once it is installed it works, without waiting for the person to tell you; " +
                    "try it once per later message, never in a loop.", t.notInstalled,
        )
        val r = running
        val project = context.guestWorkspace
        if (r != null && r.job.isActive && r.project == project && !r.broken) {
            return@withLock BlenderConnect.Ready(BlenderPhoneClient(r.port, { r.token }, instance = r))
        }
        val crashed = r != null && r.project == project && (r.broken || (r.exitCode ?: 0) != 0)
        if (r != null) stopLocked(r)
        val started = launchBlender(context) ?: return@withLock BlenderConnect.Unavailable(
            "error: Outlaw's Blender did not start" + lastLines().let { if (it.isBlank()) "" else ": $it" } +
                ". Tell the person; Réglages › Connecteurs › Blender can reinstall it.", t.startFailed,
        )
        running = started
        val client = BlenderPhoneClient(started.port, { started.token }, instance = started)
        val restored = restoreAutosave(context, client, crashed)
        BlenderConnect.Ready(client, restored)
    }

    /** Reloads the crash copy when it is newer than the project's scene.blend; a sentence for the model when it did. */
    private suspend fun restoreAutosave(context: ToolContext, client: BlenderPhoneClient, crashed: Boolean): String? {
        val dir = File(context.hostWorkspace, PROJECT_DIR)
        val auto = File(dir, AUTOSAVE)
        val scene = File(dir, SCENE)
        if (!auto.isFile || (scene.isFile && scene.lastModified() >= auto.lastModified())) {
            return if (crashed) "Outlaw's Blender had stopped and was relaunched on the project's last saved scene." else null
        }
        val r = client.callIo("load_autosave", JSONObject(), 60_000)
        return if (r is BlenderReply.Ok) {
            if (crashed) "Outlaw's Blender had stopped (crash or Android) and was relaunched: it reopened the copy saved " +
                "after the last successful script. Check with blender_scene_info before going on."
            else "Outlaw's Blender reopened the copy saved after the last successful script (newer than scene.blend)."
        } else null
    }

    private suspend fun launchBlender(context: ToolContext): Running? = withContext(Dispatchers.IO) {
        val home = exec.guestHome() ?: return@withContext null
        val dir = File(home, HOME_DIR).apply { mkdirs() }
        val addon = File(dir, ADDON)
        val src = addonSource()
        if (!addon.isFile || addon.readText() != src) addon.writeText(src)
        val token = newToken()
        val tokenFile = File(dir, TOKEN)
        writePrivate(tokenFile, token)
        val ready = File(dir, READY).apply { delete() }
        val projectHost = File(context.hostWorkspace, PROJECT_DIR).apply { mkdirs() }
        val scene = File(projectHost, SCENE)
        val argv = launchArgv(
            guestDir = "$GUEST_HOME/$HOME_DIR", projectGuest = context.guestWorkspace, openScene = scene.isFile,
            port = port, idleExitS = idleExitS,
        )
        val run = Running(token, context.guestWorkspace)
        synchronized(tail) { tail.setLength(0) }
        run.job = scope.launch {
            val res = exec.run(argv, ExecDir(context.hostWorkspace, context.guestWorkspace), timeoutMs = MAX_RUN_MS, onOutput = ::keepTail)
            run.exitCode = res.exitCode
        }
        val ok = withTimeoutOrNull(readyTimeoutMs) {
            while (!ready.isFile && run.job.isActive) delay(READY_POLL_MS)
            ready.isFile
        } == true
        tokenFile.delete()
        val info = if (ok) runCatching { JSONObject(ready.readText()) }.getOrNull() else null
        ready.delete()
        val bound = info?.optInt("port", 0) ?: 0
        if (info?.optBoolean("ok") != true || bound !in 1..65535 || (port != 0 && bound != port)) {
            info?.optString("error")?.takeIf { it.isNotBlank() }?.let(::keepTail)
            run.job.cancel()
            return@withContext null
        }
        run.port = bound
        run
    }

    override suspend fun stop() = lock.withLock { running?.let { stopLocked(it) }; Unit }

    private suspend fun stopLocked(r: Running) {
        running = null
        if (r.job.isActive) {
            runCatching { BlenderPhoneClient(r.port, { r.token }, connectTimeoutMs = 1_000).callIo("quit", JSONObject(), 3_000) }
            withTimeoutOrNull(STOP_GRACE_MS) { while (r.job.isActive) delay(100) }
            r.job.cancel()
        }
    }

    private fun newToken(): String {
        val b = ByteArray(16).also(random::nextBytes)
        return b.joinToString("") { "%02x".format(it) }
    }

    private fun keepTail(chunk: String) = synchronized(tail) {
        tail.append(chunk)
        if (tail.length > TAIL_CHARS) tail.delete(0, tail.length - TAIL_CHARS)
    }

    private fun lastLines(): String = synchronized(tail) { failureDetail(tail.toString()) }

    companion object {
        const val ID = "blender"
        /** 0 = Blender picks a free loopback port and writes it in its ready file (no clash with the Blender app's 9876,
         *  Outlaw's Godot or anything else on the phone). */
        const val PORT = 0
        const val DOWNLOAD_MB = 227L
        const val INSTALLED_MB = 764L
        /** The install plus apt's archive cache before `apt-get clean`, with a margin. */
        const val NEED_FREE_MB = 1_200L
        const val IDLE_EXIT_S = 600
        /** First start under PRoot loads ~360 libraries through ptrace (non vérifié sur téléphone). */
        const val START_TIMEOUT_MS = 120_000L
        const val THREADS = 4
        const val INSTALL_TIMEOUT_MS = 60 * 60_000L
        const val MAX_RUN_MS = 12 * 60 * 60_000L
        const val STOP_GRACE_MS = 3_000L
        /** How long a NotFound/Dropped call waits to learn whether Blender ended on its idle limit (exit 0). */
        const val QUIET_EXIT_WAIT_MS = 1_500L
        const val READY_POLL_MS = 200L
        const val TAIL_CHARS = 4_000

        const val GUEST_HOME = "/root"
        const val HOME_DIR = ".outlaw/blender"
        const val ADDON = "outlaw_bridge.py"
        const val TOKEN = "token"
        const val READY = "ready.json"
        /** In the project: the .blend, the autosave (and renders under [BlenderPhone.RENDER_DIR]). */
        const val PROJECT_DIR = "blender"
        const val SCENE = "scene.blend"
        const val AUTOSAVE = "outlaw_autosave.blend"

        val VERSION_ARGV = listOf("sh", "-c", "command -v blender >/dev/null 2>&1 && blender --version 2>/dev/null | head -n 1")

        /** Light install: Ubuntu's arm64 Blender without translations, docs and man pages; apt's progress on stdout. */
        val INSTALL_SCRIPT: String = listOf(
            "set -e",
            "export DEBIAN_FRONTEND=noninteractive",
            "mkdir -p /etc/dpkg/dpkg.cfg.d",
            // N4: the exclusions apply to this install only (removed on any exit, success or failure)
            "trap 'rm -f /etc/dpkg/dpkg.cfg.d/outlaw-blender-light' EXIT",
            "printf '%s\\n' 'path-exclude=/usr/share/locale/*/LC_MESSAGES/blender.mo' 'path-exclude=/usr/share/doc/blender*' " +
                "'path-exclude=/usr/share/man/*' > /etc/dpkg/dpkg.cfg.d/outlaw-blender-light",
            // A cancelled earlier attempt can leave dpkg half-done: repair first.
            "dpkg --configure -a || true",
            "apt-get -o DPkg::Lock::Timeout=120 update",
            "apt-get -o DPkg::Lock::Timeout=120 -o APT::Status-Fd=1 install -y --no-install-recommends blender",
            "apt-get clean",
            "blender --version 2>/dev/null | head -n 1",
        ).joinToString("\n")

        fun parseVersion(out: String): String? = Regex("""Blender (\d+\.\d+(?:\.\d+)?)""").find(out)?.groupValues?.get(1)

        /** The launch line. The token is NOT in it (a file Blender reads once). */
        fun launchArgv(guestDir: String, projectGuest: String, openScene: Boolean, port: Int, idleExitS: Int): List<String> {
            val blenderDir = "$projectGuest/$PROJECT_DIR"
            // N3: --disable-autoexec: a .blend's own scripts and drivers never run, whatever file is opened.
            return listOf("blender", "-b", "--factory-startup", "--disable-autoexec", "-noaudio") +
                (if (openScene) listOf("$blenderDir/$SCENE") else emptyList()) +
                listOf(
                    "--python", "$guestDir/$ADDON", "--",
                    "--outlaw-server", "--port", port.toString(),
                    "--token-file", "$guestDir/$TOKEN", "--ready-file", "$guestDir/$READY",
                    "--project-dir", blenderDir, "--handoff-dir", "$projectGuest/${LocalEngine.HANDOFF_DIR}",
                    "--idle-exit", idleExitS.toString(), "--threads", THREADS.toString(), "--gl", "no",
                )
        }

        /** The last meaningful lines of a failed command, for the card (no apt progress lines). */
        fun failureDetail(out: String): String = out.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("dlstatus:") && !it.startsWith("pmstatus:") && !it.startsWith("Get:") }
            .toList().takeLast(2).joinToString(" · ").take(240)

        /** Owner-only file (Android app storage is private already; this also covers a shared PRoot). */
        fun writePrivate(f: File, text: String) {
            f.delete()
            f.createNewFile()
            f.setReadable(false, false); f.setWritable(false, false)
            f.setReadable(true, true); f.setWritable(true, true)
            f.writeText(text)
        }

        @Volatile private var app: BlenderEngine? = null

        /** One engine per app process (it owns the Blender process and its port). */
        fun forApp(context: android.content.Context, exec: LinuxExec): BlenderEngine = app ?: synchronized(this) {
            app ?: BlenderEngine(exec, addonSource = {
                context.assets.open("blender/$ADDON").use { it.readBytes().toString(Charsets.UTF_8) }
            }).also { app = it }
        }

        /** For Réglages: the same engine, on Outlaw's Linux (creates no Blender process). */
        fun forApp(context: android.content.Context): BlenderEngine = app ?: forApp(
            context,
            com.jarves.mh.tools.impl.ProotLinuxExec(context.applicationContext, com.jarves.mh.runtime.RuntimeInstaller(context.applicationContext)),
        )

        /** The engine if one was made (the Réglages card reads it without creating a Blender). */
        fun current(): BlenderEngine? = app
    }
}

/** apt's machine-readable progress (`-o APT::Status-Fd=1`): download is the first half, unpack/configure the second. */
object AptProgress {
    fun parse(line: String): Float? {
        val p = line.trim().split(':', limit = 4)
        if (p.size < 3) return null
        val pct = p[2].toFloatOrNull() ?: return null
        val v = when (p[0]) {
            "dlstatus" -> pct / 200f
            "pmstatus" -> 0.5f + pct / 200f
            else -> return null
        }
        return v.coerceIn(0f, 1f)
    }

    /** Splits output chunks into lines (a chunk can end mid-line) and reports progress that only moves forward. */
    class Lines(private val onProgress: (Float) -> Unit) {
        private val buf = StringBuilder()
        private var last = -1f
        fun feed(chunk: String) {
            buf.append(chunk)
            while (true) {
                val i = buf.indexOf("\n")
                if (i < 0) break
                val line = buf.substring(0, i)
                buf.delete(0, i + 1)
                val p = parse(line) ?: continue
                if (p > last) { last = p; onProgress(p) }
            }
            if (buf.length > 8_192) buf.setLength(0)
        }
    }
}
