package com.jarves.mh.runtime.mausbot

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.util.Base64
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import android.system.Os
import android.system.OsConstants
import com.jarves.mh.MainActivity
import com.jarves.mh.R
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

enum class MausBotStatus { STOPPED, STARTING, RUNNING, FAILED }

enum class MausBotFailure { PORT_IN_USE, TIMEOUT, EXITED, NOT_LOCKED_DOWN, PAIRING_REFUSED, PATCH_MISMATCH, STOP_FAILED }

/** [pairUrl] is the one-time sign-in link for the WebView: kept in memory only and never printed (see toString). */
class MausBotServerState(
    val status: MausBotStatus = MausBotStatus.STOPPED,
    val url: String? = null,
    val pairUrl: String? = null,
    val failure: MausBotFailure? = null,
    val detail: String? = null,
) {
    fun withoutPairing() = MausBotServerState(status, url, null, failure, detail)
    override fun toString(): String = "MausBotServerState(status=$status, url=$url, failure=$failure, pairing=${if (pairUrl == null) "none" else "held"})"
}

/**
 * Runs MausBot's server inside the PRoot on 127.0.0.1:8799 while the MausBot screen is open (kept alive by
 * [MausBotServerService]), locked down per [MausBotServeSpec] and signed in through a single-use pairing code.
 * Any doubt (port already taken by someone else, the lock-down not in force, pairing refused) stops it: fail closed.
 */
object MausBotServer {
    private const val START_TIMEOUT_MS = 120_000L

    private val mutableState = MutableStateFlow(MausBotServerState())
    val state: StateFlow<MausBotServerState> = mutableState.asStateFlow()
    private val lock = Mutex()
    @Volatile private var process: Process? = null
    /** The node pid the server reported on health (after its nonce matched): killed if it outlives PRoot (ENGM3-d). */
    @Volatile private var nodePid: Int? = null

    /**
     * B4.4 E: the owner token and nonce of the server we started, in memory only (never shown, never logged), so a new
     * WebView or one MausBot signed out can get a fresh single-use /pair link ([freshPairUrl]). Cleared on stop.
     */
    @Volatile private var ownerToken: String? = null
    @Volatile private var serverNonce: String? = null

    /** The WebView has used the pairing link: forget it (called from an effect, never during composition). */
    fun consumePairing() { mutableState.value = mutableState.value.withoutPairing() }

    /**
     * B4.4 E: a fresh single-use /pair link from the server we started — only while it runs and still answers with our
     * nonce — else null. Minted with the owner token like the first one; the link goes to MausBot's WebView only.
     */
    suspend fun freshPairUrl(): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            val owner = ownerToken ?: return@withLock null
            val nonce = serverNonce ?: return@withLock null
            val base = "http://${MausBotPins.HOST}:${MausBotPins.PORT}"
            if (mutableState.value.status != MausBotStatus.RUNNING || process?.isAlive != true) return@withLock null
            if (!MausBotStartChecks.isOurServer(healthBody(base), nonce)) return@withLock null
            mintPairUrl(base, owner, ::call)
        }
    }

    /** POST the pairing path with the owner header; the /pair link for a well-formed code, else null. */
    internal fun mintPairUrl(base: String, owner: String, call: (method: String, url: String, owner: String?) -> Pair<Int, String>): String? {
        val (code, body) = call("POST", base.trimEnd('/') + MausBotPins.PAIRING_PATH, owner)
        val pairing = runCatching { JSONObject(body).getString("code") }.getOrNull()
        if (code !in 200..299 || pairing == null || !MausBotSecrets.isPairingCode(pairing)) return null
        return MausBotSecrets.pairUrl(pairing)
    }

    suspend fun start(context: Context, installer: RuntimeInstaller, mausBot: MausBotInstaller): MausBotServerState = lock.withLock {
        val current = mutableState.value
        if (current.status == MausBotStatus.RUNNING && process?.isAlive == true) return current
        stopLocked(context)
        check(mausBot.isInstalled()) { "MausBot is not installed" }
        val base = "http://${MausBotPins.HOST}:${MausBotPins.PORT}"
        // ENGM3-a (MUST-1): the session-less allow-list patch must be exactly the pinned one, else MausBot never starts.
        if (!mausBot.isPatchVerified()) return fail(context, MausBotFailure.PATCH_MISMATCH, null)
        // Another app already listening on 8799 could pose as MausBot: refuse rather than show it.
        if (!portFree(MausBotPins.PORT)) return fail(context, MausBotFailure.PORT_IN_USE, null)
        val spec = MausBotServeSpec.create()
        if (!MausBotServeSpec.isLockedDown(spec)) return fail(context, MausBotFailure.NOT_LOCKED_DOWN, null)
        mutableState.value = MausBotServerState(MausBotStatus.STARTING, base + "/")
        val runtime = installer.installedRuntime()
        val workspace = File(context.filesDir, "mausbot-workspace").apply { mkdirs() }
        val log = File(context.cacheDir, "mausbot-server.log")
        // ENGM3-c (SHOULD-3): a per-start nonce only this node knows; its health must echo it before we trust it.
        val nonce = MausBotStartChecks.newNonce()
        val started = installer.process(
            proot = runtime.proot,
            rootfs = runtime.rootfs,
            workspace = workspace,
            environment = spec.environment + (MausBotStartChecks.NONCE_ENV to nonce),
            guestCommand = spec.command,
            outputFile = log,
        )
        process = started
        val owner = randomOwnerToken()
        runCatching { started.outputStream.use { it.write((owner + "\n").toByteArray()); it.flush() } }
        ContextCompat.startForegroundService(context, Intent(context, MausBotServerService::class.java))
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        var health: String? = null
        while (System.currentTimeMillis() < deadline && started.isAlive) {
            health = healthBody(base)
            if (health != null) break
            delay(800)
        }
        if (health == null || !started.isAlive) {
            val tail = MausBotSecrets.redact(runCatching { log.readText().takeLast(600) }.getOrDefault(""), owner).trim()
            return fail(context, if (started.isAlive) MausBotFailure.TIMEOUT else MausBotFailure.EXITED, tail)
        }
        // Whoever answers must be the node we just started (nonce), still alive: else another app holds 8799.
        if (!MausBotStartChecks.isOurServer(health, nonce) || !started.isAlive) return fail(context, MausBotFailure.PORT_IN_USE, null)
        nodePid = MausBotStartChecks.nodePid(health)
        // Self-check: without the owner token a local caller must be refused a pairing code.
        if (call("POST", base + MausBotPins.PAIRING_PATH, null).first in 200..299) return fail(context, MausBotFailure.NOT_LOCKED_DOWN, null)
        // ENGM3-b (MUST-1) fail-closed self-check: what any other app could send without a session must be refused.
        val probes = MausBotStartChecks.SESSIONLESS_PROBES.map { (method, path) -> call(method, base + path, null).first }
        if (!MausBotStartChecks.lockedDown(probes)) return fail(context, MausBotFailure.NOT_LOCKED_DOWN, null)
        val pairUrl = mintPairUrl(base, owner, ::call) ?: return fail(context, MausBotFailure.PAIRING_REFUSED, null)
        // Still our node before the WebView opens the pairing link.
        if (!started.isAlive || !MausBotStartChecks.isOurServer(healthBody(base), nonce)) return fail(context, MausBotFailure.PORT_IN_USE, null)
        ownerToken = owner
        serverNonce = nonce
        // 0.2.5 item 7: MausBot's « À traiter » reaches Outlaw's notifications while it runs.
        MausBotInboxPoller.start(context, owner)
        MausBotServerState(MausBotStatus.RUNNING, base + "/", pairUrl).also { mutableState.value = it }
    }

    suspend fun stop(context: Context) = lock.withLock { stopLocked(context) }

    fun checkAlive() {
        if (mutableState.value.status == MausBotStatus.RUNNING && process?.isAlive != true) {
            mutableState.value = MausBotServerState(MausBotStatus.STOPPED)
        }
    }

    private fun fail(context: Context, failure: MausBotFailure, detail: String?): MausBotServerState {
        stopLocked(context)
        // A stop that could not silence 8799 is the more urgent thing to say.
        if (mutableState.value.failure == MausBotFailure.STOP_FAILED) return mutableState.value
        return MausBotServerState(MausBotStatus.FAILED, failure = failure, detail = detail?.ifBlank { null }).also { mutableState.value = it }
    }

    private fun stopLocked(context: Context) {
        val running = process
        val pid = nodePid
        running?.let {
            it.destroy()
            val until = System.currentTimeMillis() + 3_000
            while (it.isAlive && System.currentTimeMillis() < until) Thread.sleep(50)
            if (it.isAlive) it.destroyForcibly()
        }
        MausBotInboxPoller.stop()
        process = null
        nodePid = null
        ownerToken = null
        serverNonce = null
        // ENGM3-d (SHOULD-2): PRoot gone is not enough; node must be dead and 8799 silent (checked only for a server we ran).
        val clean = running == null || MausBotStartChecks.ensureDead(
            nodePid = pid,
            isAlive = ::isNodeAlive,
            kill = { target -> runCatching { Os.kill(target, OsConstants.SIGKILL) } },
            portAnswers = { portAnswers(MausBotPins.PORT) },
            sleep = { Thread.sleep(it) },
        )
        mutableState.value = if (clean) MausBotServerState() else MausBotServerState(MausBotStatus.FAILED, failure = MausBotFailure.STOP_FAILED)
        context.stopService(Intent(context, MausBotServerService::class.java))
    }

    private fun isNodeAlive(pid: Int): Boolean =
        runCatching { File("/proc/$pid/cmdline").readText().contains("node") }.getOrDefault(false)

    private fun portAnswers(port: Int): Boolean = runCatching {
        Socket().use { it.connect(InetSocketAddress(MausBotPins.HOST, port), 300) }
        true
    }.getOrDefault(false)

    /** The health body when 8799 answers 2xx, else null (identity is decided by [MausBotStartChecks.isOurServer]). */
    internal fun healthBody(base: String): String? = runCatching {
        val c = URL(base + MausBotPins.HEALTH_PATH).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 1_500; c.readTimeout = 3_000
            if (c.responseCode in 200..299) c.inputStream.bufferedReader().readText() else null
        } finally { c.disconnect() }
    }.getOrNull()

    private fun call(method: String, url: String, owner: String?): Pair<Int, String> = runCatching {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 2_000; c.readTimeout = 5_000
            if (owner != null) c.setRequestProperty(MausBotPins.OWNER_HEADER, owner)
            if (method == "POST") {
                c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write("""{"label":"Outlaw"}""".toByteArray()) }
            }
            val status = c.responseCode
            status to (if (status in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        } finally { c.disconnect() }
    }.getOrDefault(-1 to "")

    private fun portFree(port: Int): Boolean =
        runCatching { ServerSocket(port, 1, InetAddress.getByName(MausBotPins.HOST)).close(); true }.getOrDefault(false)

    private fun randomOwnerToken(): String {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}

/** Keeps the app process (and MausBot) alive while the MausBot screen is open, like OpenCode's. */
class MausBotServerService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Thread { kotlinx.coroutines.runBlocking { MausBotServer.stop(applicationContext) } }.start()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, AppStrings.get(this, R.string.engm_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val open = PendingIntent.getActivity(
            this, 21,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 22,
            Intent(this, MausBotServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(AppStrings.get(this, R.string.engm_running_title))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, AppStrings.get(this, R.string.engm_stop), stop)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "mausbot"
        private const val NOTIFICATION_ID = 52
        private const val ACTION_STOP = "com.jarves.mh.MAUSBOT_STOP"
    }
}
