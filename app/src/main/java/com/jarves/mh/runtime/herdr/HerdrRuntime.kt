package com.jarves.mh.runtime.herdr

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.IBinder
import android.system.Os
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.jarves.mh.R
import com.jarves.mh.outlaw.herdr.Herdr
import com.jarves.mh.runtime.RuntimeInstaller
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 0.2.5 item 8: Herdr 0.9.5 for Android (herdr-linux-aarch64, static, Apache-2.0), pinned like MausBot. */
object HerdrPins {
    const val VERSION = "0.9.5"
    const val URL = "https://github.com/herdrdev/herdr/releases/download/v0.9.5/herdr-linux-aarch64"
    const val SHA256 = "17d7536f2da50859523680ef279dffcac8e4a235f4e46fe8da6c2ec44141897c"
    const val BYTES = 27_900_752L
    const val DOWNLOAD_MB_APPROX = 28
    const val GUEST_BINARY = "/opt/herdr/herdr"
    /** Short on purpose: a Unix socket path is at most 107 bytes, and the host side is rootfs + this. */
    const val GUEST_SOCKET = "/tmp/outlaw-herdr.sock"
    const val POLL_MS = 4_000L

    /** What `herdr server` runs with inside the PRoot (no terminal needed: measured headless on Nov 7). */
    val environment: Map<String, String> = linkedMapOf(
        "HOME" to "/root",
        "XDG_CONFIG_HOME" to "/root/.config",
        "HERDR_SOCKET_PATH" to GUEST_SOCKET,
        "TERM" to "xterm-256color",
        "NO_COLOR" to "1",
    )
}

/** Downloads the pinned binary (sha256 checked) into the PRoot; removing it keeps the person's projects. */
class HerdrInstaller(private val context: Context, private val installer: RuntimeInstaller) {
    private fun rootfs(): File = installer.installedRuntime().rootfs
    private fun binary(): File = File(rootfs(), HerdrPins.GUEST_BINARY.removePrefix("/"))
    private fun marker(): File = File(rootfs(), ".outlaw-herdr-version")

    fun isInstalled(): Boolean = runCatching { binary().canExecute() && marker().readText().trim() == HerdrPins.VERSION }.getOrDefault(false)

    suspend fun install(onProgress: (Float) -> Unit) {
        val tmp = File(context.cacheDir, "herdr-${HerdrPins.VERSION}.download")
        installer.downloadVerified(HerdrPins.URL, tmp, HerdrPins.SHA256) { bytes, _ -> onProgress((bytes.toFloat() / HerdrPins.BYTES).coerceIn(0f, 1f)) }
        val dest = binary().apply { parentFile?.mkdirs() }
        val staged = File(dest.parentFile, ".herdr.installing")
        tmp.copyTo(staged, overwrite = true); tmp.delete()
        Os.chmod(staged.absolutePath, 0b111101101)
        Os.rename(staged.absolutePath, dest.absolutePath)
        marker().writeText(HerdrPins.VERSION)
    }

    fun uninstall() {
        HerdrRuntime.stop(context)
        binary().parentFile?.deleteRecursively()
        marker().delete()
    }

    internal fun hostSocket(): File = File(rootfs(), HerdrPins.GUEST_SOCKET.removePrefix("/"))
}

/**
 * `herdr server` in the PRoot, kept alive by [HerdrService] (agents keep working when Outlaw closes), and the watcher that
 * turns Herdr's agent list into the native panel ([agents]) and one notification per change.
 */
object HerdrRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    @Volatile private var process: Process? = null
    @Volatile private var socket: File? = null
    private var watcher: Job? = null
    private val mutableAgents = MutableStateFlow<List<Herdr.Agent>>(emptyList())
    val agents: StateFlow<List<Herdr.Agent>> = mutableAgents.asStateFlow()
    private val mutableRunning = MutableStateFlow(false)
    val running: StateFlow<Boolean> = mutableRunning.asStateFlow()
    data class InstallState(val installing: Boolean = false, val progress: Float = 0f, val failed: Boolean = false, val tick: Int = 0)
    private val mutableInstall = MutableStateFlow(InstallState())
    val install: StateFlow<InstallState> = mutableInstall.asStateFlow()
    private var installJob: Job? = null

    fun install(context: Context) {
        if (installJob?.isActive == true) return
        val app = context.applicationContext
        installJob = scope.launch {
            mutableInstall.value = InstallState(installing = true, tick = mutableInstall.value.tick)
            val ok = runCatching { HerdrInstaller(app, RuntimeInstaller(app)).install { p -> mutableInstall.value = mutableInstall.value.copy(progress = p) } }.isSuccess
            mutableInstall.value = InstallState(failed = !ok, tick = mutableInstall.value.tick + 1)
            if (ok && HerdrPrefs.on(app)) start(app)
        }
    }

    fun cancelInstall() { installJob?.cancel(); mutableInstall.value = InstallState(tick = mutableInstall.value.tick + 1) }

    fun remove(context: Context) {
        val app = context.applicationContext
        scope.launch { HerdrInstaller(app, RuntimeInstaller(app)).uninstall(); mutableInstall.value = InstallState(tick = mutableInstall.value.tick + 1) }
    }

    /** When each pane entered its current state (for the panel's live timers). */
    val since = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @Synchronized fun start(context: Context) {
        if (process?.isAlive == true) return
        val app = context.applicationContext
        val installer = RuntimeInstaller(app)
        val herdr = HerdrInstaller(app, installer)
        if (!herdr.isInstalled()) return
        val runtime = installer.installedRuntime()
        socket = herdr.hostSocket().also { it.parentFile?.mkdirs(); it.delete() }
        val workspace = File(app.filesDir, "projects").apply { mkdirs() }
        process = installer.process(
            proot = runtime.proot, rootfs = runtime.rootfs, workspace = workspace,
            environment = HerdrPins.environment, guestCommand = listOf(HerdrPins.GUEST_BINARY, "server"),
            outputFile = File(app.cacheDir, "herdr-server.log"),
        )
        mutableRunning.value = true
        ContextCompat.startForegroundService(app, Intent(app, HerdrService::class.java))
        watcher?.cancel()
        watcher = scope.launch {
            while (isActive) {
                if (process?.isAlive != true) { mutableRunning.value = false; break }
                val line = call(Herdr.agentList())
                if (line != null && Herdr.errorOf(line) == null) {
                    val before = mutableAgents.value
                    val now = Herdr.parseAgents(line, lastLines(Herdr.parseAgents(line)))
                    val t = System.currentTimeMillis()
                    now.forEach { a -> if (before.firstOrNull { it.paneId == a.paneId }?.state != a.state) since[a.paneId] = t }
                    mutableAgents.value = now
                    Herdr.changes(before, now).forEach { notifyChange(app, it) }
                }
                delay(HerdrPins.POLL_MS)
            }
        }
    }

    @Synchronized fun stop(context: Context) {
        watcher?.cancel(); watcher = null
        process?.let { p -> p.destroy(); runCatching { if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) p.destroyForcibly() } }
        process = null
        mutableRunning.value = false
        mutableAgents.value = emptyList()
        context.applicationContext.stopService(Intent(context.applicationContext, HerdrService::class.java))
    }

    /** Agent to agent: [text] submitted to [target] through Herdr (it waits until that agent is done or blocked). */
    fun prompt(target: String, text: String): String? = call(Herdr.prompt(target, text), readTimeoutMs = 610_000)

    /** One request line on Herdr's socket, its one answer line (null when Herdr does not answer). */
    fun call(requestLine: String, readTimeoutMs: Int = 5_000): String? = runCatching {
        val path = socket ?: return null
        LocalSocket().use { s ->
            s.connect(LocalSocketAddress(path.absolutePath, LocalSocketAddress.Namespace.FILESYSTEM))
            s.soTimeout = readTimeoutMs
            s.outputStream.write(requestLine.toByteArray()); s.outputStream.flush()
            s.inputStream.bufferedReader().readLine()
        }
    }.getOrNull()

    /** The last line a blocked agent wrote, to tell a question from a block. */
    private fun lastLines(agents: List<Herdr.Agent>): Map<String, String> = agents.filter { it.state == Herdr.State.BLOQUE }.associate { a ->
        val line = call(Herdr.request("outlaw-read", "agent.read", org.json.JSONObject().put("target", a.paneId).put("source", "recent").put("lines", 6)))
        val text = runCatching {
            val r = org.json.JSONObject(line ?: "{}").optJSONObject("result")
            r?.optString("text")?.ifBlank { null } ?: r?.keys()?.asSequence()?.mapNotNull { k -> r.optJSONObject(k)?.optString("text")?.ifBlank { null } }?.firstOrNull().orEmpty()
        }.getOrDefault("")
        a.paneId to text.lines().lastOrNull { it.isNotBlank() }.orEmpty()
    }

    private fun notifyChange(context: Context, change: Herdr.Change) = runCatching {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return@runCatching
        manager.createNotificationChannel(NotificationChannel(CHANGES, HerdrWords.get(context, R.string.v025_herdr_channel_changes), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 31, HerdrWords.openApp(context).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val words = when (change.to) {
            Herdr.State.TRAVAILLE -> R.string.v025_herdr_now_working
            Herdr.State.BLOQUE -> R.string.v025_herdr_now_blocked
            Herdr.State.QUESTION -> R.string.v025_herdr_now_question
            Herdr.State.FINI -> R.string.v025_herdr_now_done
            Herdr.State.INACTIF -> R.string.v025_herdr_now_idle
        }
        val n = NotificationCompat.Builder(context, CHANGES)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(HerdrWords.get(context, words, change.agent.name))
            .setContentText(change.agent.cwd ?: change.agent.kind ?: "")
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true)
            .build()
        manager.notify(CHANGE_BASE + (change.agent.paneId.hashCode() and 0xFFF), n)
    }

    private const val CHANGES = "herdr_changes"
    private const val CHANGE_BASE = 6100
}

/** Herdr stays off until the person turns it on; once on, it comes back with the app. */
object HerdrPrefs {
    private const val FILE = "outlaw_herdr"
    fun on(context: Context): Boolean = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean("on", false)
    fun setOn(context: Context, value: Boolean) { context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean("on", value).apply() }
}

/** Keeps Herdr (and the agents in it) alive while Outlaw is closed; « Arrêter » stops it. */
class HerdrService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { HerdrRuntime.stop(applicationContext); stopSelf(); return START_NOT_STICKY }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, HerdrWords.get(this, R.string.v025_herdr_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 32, HerdrWords.openApp(this).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop = PendingIntent.getService(this, 33, Intent(this, HerdrService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        startForeground(NOTIFICATION_ID, NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(HerdrWords.get(this, R.string.v025_herdr_running))
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, HerdrWords.get(this, R.string.engm_stop), stop)
            .build())
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "herdr"
        private const val NOTIFICATION_ID = 61
        private const val ACTION_STOP = "com.jarves.mh.HERDR_STOP"
    }
}


/**
 * The words and the « open the app » intent of Herdr's notifications, without reaching up into the UI layer (arch rule H):
 * the app's own language is plugged in by the UI wiring ([get]); until then (a service started before any screen), the
 * phone's language. The app opens through its launcher intent.
 */
object HerdrWords {
    @Volatile var words: ((Context, Int, Array<out Any>) -> String)? = null

    fun get(context: Context, id: Int, vararg args: Any): String =
        words?.let { w -> runCatching { w(context, id, args) }.getOrNull() } ?: context.getString(id, *args)

    fun openApp(context: Context): Intent =
        (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent(Intent.ACTION_MAIN).setPackage(context.packageName))
}
