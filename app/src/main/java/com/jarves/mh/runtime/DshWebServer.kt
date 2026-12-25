package com.jarves.mh.runtime

import android.content.Context
import android.util.Log
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import java.io.File
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

enum class DshWebStatus { STOPPED, STARTING, RUNNING, FAILED }

/** Why the DeepSeek Harness interface did not open (typed; the UI words it). */
enum class DshWebFailure { NOT_INSTALLED, NO_PROJECT, NOT_AUTO, PORT_IN_USE, TIMEOUT, EXITED }

data class DshWebState(
    val status: DshWebStatus = DshWebStatus.STOPPED,
    /**
     * The startup URL dsh printed (`http://127.0.0.1:<port>/?token=…`): the WebView exchanges the one-time token for
     * dsh's signed session cookie. Held in memory only, never logged.
     */
    val url: String? = null,
    val projectId: String? = null,
    val failure: DshWebFailure? = null,
    /** dsh's last log lines behind « Détails », with the token masked. */
    val detail: String? = null,
)

/**
 * UXV1 (D-UXV1-2): DeepSeek Harness's REAL interface — its own web app (`dsh web`, shipped in the same pinned
 * @deepseek-ai/dsh 0.1.2-rc.1 bundle as `@deepseek-ai/dsh-web-app` + its built frontend) — run inside the Ubuntu PRoot
 * on 127.0.0.1 and shown in a WebView, the way [OpenCodeWebServer] shows OpenCode's.
 *
 * Safety: dsh's own web server binds loopback only (all-interfaces is refused by dsh itself), authenticates every API
 * call and WebSocket with the token-for-cookie exchange, and the app opens it only for a project whose level is
 * « Libre » (F5: the old « Auto » of the HF126 SEC-DSH rule, renamed by the approvals rework): Prudent and Auto never open it. Unlike the SDK bridge it is
 * started WITHOUT `DSH_PERMISSION_MODE=danger-full-access`, so dsh keeps its own permission defaults in its UI.
 */
object DshWebServer {
    private const val START_TIMEOUT_MS = 120_000L
    private val mutableState = MutableStateFlow(DshWebState())
    val state: StateFlow<DshWebState> = mutableState.asStateFlow()
    private val lock = Mutex()
    @Volatile private var process: Process? = null

    /** The `dsh web:` startup line's URL when it is a loopback http URL on [port], else null. */
    internal fun parseUrlLine(line: String, port: Int): String? {
        val at = line.indexOf("dsh web:")
        if (at < 0) return null
        val url = line.substring(at + "dsh web:".length).trim().substringBefore(' ')
        val ok = url.startsWith("http://127.0.0.1:$port/") || url.startsWith("http://localhost:$port/")
        return url.takeIf { ok }
    }

    /** The log tail for « Détails », with any token value masked. */
    internal fun masked(tail: String): String = tail.replace(Regex("token=[^&\\s]+"), "token=…")

    /**
     * Pure gate (unit-tested): what stops the interface from opening, or null.
     * F5 (F1 critic, beta 4): it was gated on the old engine « Auto » mode, which no screen saves any more, so it could never
     * open. dsh's web UI acts without asking Outlaw — the old Auto's meaning, which the approvals rework moved to Libre
     * (Guest 2026-10-26: old Auto → Libre) — so it opens in a project whose level is [ApprovalLevel.LIBRE], and only there
     * (Prudent, the new Auto, Plan and a free chat, capped at Auto, never open it). [NOT_AUTO] keeps its name: it means
     * « not the level that runs without asking ».
     */
    internal fun refusal(installed: Boolean, projectId: String?, level: com.jarves.mh.hooks.ApprovalLevel?): DshWebFailure? = when {
        !installed -> DshWebFailure.NOT_INSTALLED
        projectId == null -> DshWebFailure.NO_PROJECT
        level != com.jarves.mh.hooks.ApprovalLevel.LIBRE -> DshWebFailure.NOT_AUTO
        else -> null
    }

    suspend fun start(
        context: Context,
        installer: RuntimeInstaller,
        workspace: File?,
        guestWorkspacePath: String?,
        projectId: String?,
        level: com.jarves.mh.hooks.ApprovalLevel?,
        provider: ProviderProfile?,
        secret: String?,
    ): DshWebState = lock.withLock {
        val current = mutableState.value
        if (current.status == DshWebStatus.RUNNING && current.projectId == projectId && process?.isAlive == true) return current
        stopLocked()
        val installed = runCatching { installer.isAgentInstalled(com.jarves.mh.model.AgentKind.DEEPSEEK_HARNESS) }.getOrDefault(false)
        refusal(installed, projectId, level)?.let { why ->
            return DshWebState(DshWebStatus.FAILED, projectId = projectId, failure = why).also { mutableState.value = it }
        }
        checkNotNull(workspace); checkNotNull(guestWorkspacePath)
        mutableState.value = DshWebState(DshWebStatus.STARTING, projectId = projectId)
        installer.ensureDshAndroidCompatibility()
        val runtime = installer.installedRuntime()
        val environment = linkedMapOf("DSH_HOME" to DshRuntimeBridge.DSH_HOME_GUEST_PATH, "BROWSER" to "true", "NO_COLOR" to "1")
        // The model the person set for DeepSeek in Outlaw, when there is one; else dsh's own settings page sets it.
        if (provider != null && provider.kind != ProviderKind.CLAUDE && !secret.isNullOrBlank()) {
            runCatching {
                val route = DshRouteMapper.forProfile(provider)
                DshSettingsFile.write(runtime.rootfs, route, provider)
                environment[route.keyEnv] = secret
            }
        }
        val port = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        val log = File(context.cacheDir, "dsh-web.log").apply { delete() }
        val started = installer.process(
            proot = runtime.proot,
            rootfs = runtime.rootfs,
            workspace = workspace,
            environment = environment,
            guestCommand = listOf("/usr/local/bin/dsh", "web", "--no-open", "--host", "127.0.0.1", "--port", port.toString()),
            guestWorkspacePath = guestWorkspacePath,
            // Same reason as the SDK bridge: dsh saves through atomic renames that PRoot's hard-link emulation breaks.
            emulateHardLinks = false,
            outputFile = log,
        )
        process = started
        val deadline = System.currentTimeMillis() + START_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && started.isAlive) {
            val url = runCatching { log.readLines() }.getOrDefault(emptyList()).firstNotNullOfOrNull { parseUrlLine(it, port) }
            if (url != null && answers(port)) {
                return DshWebState(DshWebStatus.RUNNING, url = url, projectId = projectId).also { mutableState.value = it }
            }
            delay(700)
        }
        val tail = masked(runCatching { log.readText().takeLast(800) }.getOrDefault("").trim())
        val failure = when {
            tail.contains("EADDRINUSE", ignoreCase = true) -> DshWebFailure.PORT_IN_USE
            started.isAlive -> DshWebFailure.TIMEOUT
            else -> DshWebFailure.EXITED
        }
        // Class and code only (SEC-P5e): never the log text.
        Log.w("DshWeb", "start failed: $failure")
        stopLocked()
        DshWebState(DshWebStatus.FAILED, projectId = projectId, failure = failure, detail = tail.ifBlank { null }).also { mutableState.value = it }
    }

    suspend fun stop() = lock.withLock { stopLocked() }

    /** The process may have died behind our back (app resumed, sheet reopened). */
    fun checkAlive() {
        val s = mutableState.value
        if (s.status == DshWebStatus.RUNNING && process?.isAlive != true) mutableState.value = DshWebState(DshWebStatus.STOPPED, projectId = s.projectId)
    }

    private fun stopLocked() {
        process?.let { p ->
            p.destroy()
            val until = System.currentTimeMillis() + 3_000
            while (p.isAlive && System.currentTimeMillis() < until) Thread.sleep(50)
            if (p.isAlive) p.destroyForcibly()
        }
        process = null
        mutableState.value = DshWebState(DshWebStatus.STOPPED, projectId = mutableState.value.projectId)
    }

    /** Any HTTP answer from the root (dsh redirects or asks for the token) means the server is up. */
    private fun answers(port: Int): Boolean = runCatching {
        val c = URL("http://127.0.0.1:$port/").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 1_500; c.readTimeout = 3_000; c.instanceFollowRedirects = false
            c.responseCode in 200..499
        } finally { c.disconnect() }
    }.getOrDefault(false)
}
