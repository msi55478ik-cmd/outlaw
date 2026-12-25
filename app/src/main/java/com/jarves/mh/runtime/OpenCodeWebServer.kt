package com.jarves.mh.runtime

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
import com.jarves.mh.MainActivity
import com.jarves.mh.R
import com.jarves.mh.ui.AppStrings
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.security.SecureRandom
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class OpenCodeServerStatus { STOPPED, STARTING, RUNNING, FAILED }

data class OpenCodeServerState(
    val status: OpenCodeServerStatus = OpenCodeServerStatus.STOPPED,
    /** Loopback URL of the running web UI, e.g. http://127.0.0.1:41234/ */
    val url: String? = null,
    /** Basic-auth credentials for the WebView (random per start, never persisted). */
    val username: String = OpenCodeWebServer.USERNAME,
    val password: String? = null,
    val projectId: String? = null,
    /** Headline, then (after a newline) a plain-language explanation; never the raw log. */
    val message: String? = null,
    /** Why the start failed (typed), when it failed. */
    val failure: OpenCodeFailure? = null,
    /** The raw log tail behind "Détails" (lane D's OpenCode screen shows it on demand). */
    val detail: String? = null,
)

enum class OpenCodeFailure {
    PORT_IN_USE, TIMEOUT, EXITED;

    companion object {
        /** Reads opencode's own last log lines (the one place its words are parsed). */
        fun classify(tail: String, processAlive: Boolean): OpenCodeFailure = when {
            tail.contains("EADDRINUSE", ignoreCase = true) || tail.contains("address already in use", ignoreCase = true) -> PORT_IN_USE
            processAlive -> TIMEOUT
            else -> EXITED
        }
    }
}

/**
 * Runs `opencode web` inside the Ubuntu PRoot runtime, bound to 127.0.0.1 on a random port and
 * protected with a random basic-auth password, with the active project as working directory.
 * One server at a time; switching projects restarts it. Kept alive by [OpenCodeServerService].
 */
object OpenCodeWebServer {
    const val USERNAME = "opencode"
    private const val HEALTH_PATH = "/global/health"
    private const val START_TIMEOUT_MS = 90_000L

    private val mutableState = MutableStateFlow(OpenCodeServerState())
    val state: StateFlow<OpenCodeServerState> = mutableState.asStateFlow()

    private val lock = Mutex()
    @Volatile private var process: Process? = null

    suspend fun start(
        context: Context,
        installer: RuntimeInstaller,
        workspace: File,
        guestWorkspacePath: String,
        projectId: String,
    ): OpenCodeServerState = lock.withLock {
        val current = mutableState.value
        if (current.status == OpenCodeServerStatus.RUNNING && current.projectId == projectId &&
            process?.isAlive == true && current.url != null && isHealthy(current.url, current.password)
        ) return current
        stopLocked(context)
        check(installer.isOpenCodeInstalled()) { AppStrings.get(context, R.string.hci_opencode_not_installed) }
        val port = freeLoopbackPort()
        val password = randomPassword()
        val url = "http://127.0.0.1:$port/"
        mutableState.value = OpenCodeServerState(OpenCodeServerStatus.STARTING, url, USERNAME, password, projectId)
        val runtime = installer.installedRuntime()
        // 0.2.6 item 4: the built-in UI/UX skill (flawless-ui-ux, offline copy) in ~/.config/opencode/skills.
        BuiltinUiSkill.forGuest(context, runtime.rootfs, listOf("opencode"))
        val log = File(context.cacheDir, "opencode-web.log")
        val started = installer.process(
            proot = runtime.proot,
            rootfs = runtime.rootfs,
            workspace = workspace,
            environment = mapOf(
                "OPENCODE_SERVER_USERNAME" to USERNAME,
                "OPENCODE_SERVER_PASSWORD" to password,
                // Nothing to open inside PRoot: the app shows the UI itself.
                "BROWSER" to "true",
                "NO_COLOR" to "1",
            ),
            guestCommand = listOf(
                RuntimeInstaller.OPENCODE_GUEST_PATH, "web",
                "--hostname", "127.0.0.1",
                "--port", port.toString(),
            ),
            guestWorkspacePath = guestWorkspacePath,
            outputFile = log,
        )
        process = started
        ContextCompat.startForegroundService(context, Intent(context, OpenCodeServerService::class.java))
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (!started.isAlive) break
            if (isHealthy(url, password)) {
                return OpenCodeServerState(OpenCodeServerStatus.RUNNING, url, USERNAME, password, projectId)
                    .also { mutableState.value = it }
            }
            delay(700)
        }
        val tail = runCatching { log.readText().takeLast(600) }.getOrDefault("").trim()
        val failure = OpenCodeFailure.classify(tail, started.isAlive)
        stopLocked(context)
        val explanation = AppStrings.get(
            context,
            when (failure) {
                OpenCodeFailure.PORT_IN_USE -> R.string.l03_opencode_port_in_use
                OpenCodeFailure.TIMEOUT -> R.string.l03_opencode_timeout
                OpenCodeFailure.EXITED -> R.string.l03_opencode_exited
            },
        )
        val failed = OpenCodeServerState(
            OpenCodeServerStatus.FAILED,
            projectId = projectId,
            message = AppStrings.get(context, R.string.hci_opencode_start_failed) + "\n" + explanation,
            failure = failure,
            detail = tail.takeIf(String::isNotEmpty),
        )
        mutableState.value = failed
        failed
    }

    suspend fun stop(context: Context) = lock.withLock { stopLocked(context) }

    /** Called when the server process may have died behind our back (app resumed, tab reopened). */
    fun checkAlive() {
        val current = mutableState.value
        if (current.status == OpenCodeServerStatus.RUNNING && process?.isAlive != true) {
            mutableState.value = OpenCodeServerState(OpenCodeServerStatus.STOPPED, projectId = current.projectId)
        }
    }

    private fun stopLocked(context: Context) {
        process?.let { running ->
            running.destroy()
            val until = System.currentTimeMillis() + 3_000
            while (running.isAlive && System.currentTimeMillis() < until) Thread.sleep(50)
            if (running.isAlive) running.destroyForcibly()
        }
        process = null
        val previous = mutableState.value
        mutableState.value = OpenCodeServerState(OpenCodeServerStatus.STOPPED, projectId = previous.projectId)
        context.stopService(Intent(context, OpenCodeServerService::class.java))
    }

    internal fun isHealthy(url: String, password: String?): Boolean = runCatching {
        val connection = URL(url.trimEnd('/') + HEALTH_PATH).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 1_500
            connection.readTimeout = 3_000
            if (password != null) connection.setRequestProperty("Authorization", basicAuthHeader(USERNAME, password))
            connection.responseCode in 200..299
        } finally {
            connection.disconnect()
        }
    }.getOrDefault(false)

    fun authenticatedUrl(url: String, username: String, password: String?): String {
        if (password == null) return url
        val token = Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)
        return url.trimEnd('/') + "/?auth_token=" + android.net.Uri.encode(token)
    }

    fun basicAuthHeader(username: String, password: String): String =
        "Basic " + Base64.encodeToString("$username:$password".toByteArray(), Base64.NO_WRAP)

    private fun freeLoopbackPort(): Int =
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun randomPassword(): String {
        val bytes = ByteArray(24).also(SecureRandom()::nextBytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }
}

/** Keeps the app process (and so the OpenCode server) alive while the OpenCode tab is in use. */
class OpenCodeServerService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Thread { kotlinx.coroutines.runBlocking { OpenCodeWebServer.stop(applicationContext) } }.start()
            return START_NOT_STICKY
        }
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                AppStrings.get(this, R.string.hci_opencode_channel),
                NotificationManager.IMPORTANCE_LOW,
            ),
        )
        val open = PendingIntent.getActivity(
            this, 11,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(
            this, 12,
            Intent(this, OpenCodeServerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(AppStrings.get(this, R.string.hci_opencode_running_title))
            .setContentText(AppStrings.get(this, R.string.hci_opencode_running_text))
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, AppStrings.get(this, R.string.hci_opencode_stop), stop)
            .build()
        startForeground(NOTIFICATION_ID, notification)
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "opencode-web"
        private const val NOTIFICATION_ID = 51
        private const val ACTION_STOP = "com.jarves.mh.OPENCODE_STOP"
    }
}
