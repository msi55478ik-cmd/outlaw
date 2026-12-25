package com.jarves.mh.outlaw.tool.mcp

import com.jarves.mh.mcp.McpConfig
import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.OutputClip
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.impl.ExecDir
import java.io.File
import org.json.JSONObject

/**
 * One MCP server tool as a native [Tool], named `mcp__<server>__<tool>`. Its access is never READ, whatever the
 * server's readOnlyHint says (a server's annotations are untrusted): a stdio server inside PRoot = EXEC (asks in
 * Demander, refused in Plan), a streamable-HTTP server = NETWORK (asks in every mode, « Règle de deux »).
 */
class McpTool(
    private val client: McpClient,
    private val info: McpClient.ToolInfo,
    private val remote: Boolean,
    private val callTimeoutMs: Long = 120_000,
    private val imageDir: File? = null,
) : Tool {
    override val spec = ToolSpec(
        name = wireName(client.serverName, info.name),
        description = "[MCP ${client.serverName}] " + info.description.take(400),
        parametersSchema = info.inputSchema,
        access = if (remote) ToolAccess.NETWORK else ToolAccess.EXEC,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = ApprovalPreview(
        kind = if (remote) ApprovalKind.NETWORK else ApprovalKind.OTHER,
        summary = "Outil MCP ${client.serverName} › ${info.name}" + if (info.destructiveHint) " (peut supprimer)" else "",
        commandOrPath = "${client.serverName} › ${info.name} ${OutputClip.oneLine(call.argumentsJson, 400)}",
        canAlwaysAllow = !remote && !info.destructiveHint,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = runCatching { if (call.argumentsJson.isBlank()) JSONObject() else JSONObject(call.argumentsJson) }.getOrElse {
            return ToolOutcome("error: arguments must be a JSON object matching the tool's input schema", "${spec.name}: invalid arguments", isError = true)
        }
        val result = try {
            client.callTool(info.name, args, callTimeoutMs)
        } catch (e: McpException) {
            return ToolOutcome("error: ${e.message}", "MCP ${client.serverName}: ${e.message}".take(160), isError = true)
        }
        val saved = imageDir?.let { dir -> saveImages(dir, call.id, result.images) }
        val images = saved?.send.orEmpty()
        val base = result.text.ifBlank { if (images.isNotEmpty()) "(${images.size} image(s))" else "(empty result)" }
        val text = base + (saved?.note().orEmpty())
        return ToolOutcome(
            content = OutputClip.clip(text),
            summary = "MCP ${client.serverName} › ${info.name}${if (result.isError) " (erreur)" else ""}",
            isError = result.isError,
            imagePaths = images,
        )
    }

    companion object {
        /** ARCH-H (RV-126 #4): images a call returned, split by what happens to each; none is dropped without a word. */
        internal data class SavedImages(val send: List<String>, val tooBig: List<String>, val notShown: Int) {
            /** HF126 LT-3 + ARCH-H: the note appended to the tool result ("" when every image is shown). */
            fun note(): String = buildString {
                if (tooBig.isNotEmpty()) append("\n(" + tooBig.size + " image(s) too large to show the model; saved: " + tooBig.joinToString(", ") + ")")
                if (notShown > 0) append("\n(" + notShown + " image(s) not shown: over the " + MAX_IMAGES + "-image limit, unreadable or of an unsupported type)")
            }
        }

        /** At most this many images of one call are shown to the model. */
        const val MAX_IMAGES = 4

        /** Saves the images of one call under [dir]; the 5th and later, bad base64, write failures and unknown types are counted. */
        internal fun saveImages(dir: File, callId: String, images: List<Pair<String, String>>): SavedImages {
            val send = mutableListOf<String>()
            val tooBig = mutableListOf<String>()
            var notShown = maxOf(0, images.size - MAX_IMAGES)
            images.take(MAX_IMAGES).forEachIndexed { i, (_, b64) ->
                val ok = runCatching {
                    val bytes = java.util.Base64.getDecoder().decode(b64)
                    // RV-126 #5: the bytes decide; an unknown type (HEIC, AVIF, SVG…) is named, not saved as .png.
                    val sniffed = com.jarves.mh.outlaw.provider.codec.sniffImageMime(bytes) ?: return@runCatching false
                    dir.mkdirs()
                    val stem = "mcp-${callId.filter { it.isLetterOrDigit() }.take(40)}-$i"
                    val f = File(dir, "$stem.${imageExtension(sniffed, bytes)}")
                    f.writeBytes(bytes)
                    if (f.length() <= MAX_SEND_BYTES) {
                        send += f.absolutePath
                    } else {
                        val small = File(dir, "$stem-small.jpg")
                        val shrunk = try { com.jarves.mh.outlaw.devtools.ImageBudget.shrinkFile(f, small, 1_000_000) && small.isFile } catch (e: Throwable) { false }
                        if (shrunk) send += small.absolutePath else tooBig += f.absolutePath
                    }
                    true
                }.getOrDefault(false)
                if (!ok) notShown++
            }
            return SavedImages(send, tooBig, notShown)
        }

        /** The codec's per-image cap (ImageSource.files): larger images are downscaled or named, never silently dropped. */
        const val MAX_SEND_BYTES = 1_500_000L

        /** File extension from the image's magic bytes, then its declared MIME type ("webp", "gif", "jpg", "png"). */
        fun imageExtension(mime: String, bytes: ByteArray): String = when (com.jarves.mh.outlaw.provider.codec.sniffImageMime(bytes) ?: mime.lowercase()) {
            "image/webp" -> "webp"
            "image/gif" -> "gif"
            "image/jpeg", "image/jpg" -> "jpg"
            else -> "png"
        }

        /** `mcp__<server>__<tool>`, characters providers accept ([a-zA-Z0-9_-]), at most 64. */
        fun wireName(server: String, tool: String): String {
            fun clean(s: String) = s.replace(Regex("[^A-Za-z0-9_-]"), "_")
            return "mcp__${clean(server)}__${clean(tool)}".take(64)
        }
    }
}

/**
 * The person's MCP servers for the native engine — the SAME list agy uses (`~/.gemini/config/mcp_config.json`, so it is
 * configured once, HARNESS_ALL 68) plus the project's `.outlaw/mcp.json` (same shape). Enabled servers are started on
 * demand; a server that fails to start is reported, never retried in a loop. The person's keys reach a server only
 * through the env/headers they typed for that server.
 *
 * RV-H3 MUST 3: a project file comes with the repo (a clone can carry one), so a project-declared server is tagged
 * [McpScope.PROJECT], may never take a global server's name, and is launched only after [projectConsent] says yes
 * ([ProjectMcpConsent]: the person's explicit card, never in Plan). The default refuses every project server.
 */
class McpServers(
    private val launcher: ProcessLauncher,
    private val workDir: File,
    private val connectTimeoutMs: Long = 30_000,
    private val projectConsent: suspend (McpServer) -> Boolean = { false },
) {
    /** MCPX-A7: the vault behind `vault:` header handles; the McpServer keeps the handle, the value exists only per request. */
    @Volatile var headerVault: () -> com.jarves.mh.outlaw.vault.SecretVault? = { null }

    data class Connected(val server: McpServer, val client: McpClient, val tools: List<McpTool>)
    data class Failed(val server: McpServer, val reason: String)

    private val live = LinkedHashMap<String, Connected>()

    /** Project entries dropped by the last [declared] call because they reused a global server's name. */
    var shadowed: List<McpServer> = emptyList()
        private set

    /**
     * Servers declared in [guestHome] (agy config) and [projectRoot] (`.outlaw/mcp.json`). Global entries win: a project
     * entry with a global name is dropped (listed in [shadowed]); kept project entries carry [McpScope.PROJECT].
     */
    fun declared(guestHome: File?, projectRoot: File?): List<McpServer> {
        val global = guestHome?.let { File(it, McpConfig.HOME_PATH) }?.takeIf { it.isFile }?.let { McpConfig.servers(McpConfig.read(it.readText())) }.orEmpty()
            .map { it.copy(scope = McpScope.USER) }
        val project = projectRoot?.let { File(it, PROJECT_FILE) }?.takeIf { it.isFile }?.let { McpConfig.servers(McpConfig.read(it.readText())) }.orEmpty()
            .map { it.copy(scope = McpScope.PROJECT) }
        val byName = LinkedHashMap<String, McpServer>()
        global.filter { it.name != com.jarves.mh.mcp.AgentToolSet.BRIDGE }.forEach { byName[it.name] = it }
        val dropped = ArrayList<McpServer>()
        project.forEach { if (it.name == com.jarves.mh.mcp.AgentToolSet.BRIDGE || byName.containsKey(it.name)) dropped += it else byName[it.name] = it }
        shadowed = dropped
        return byName.values.filter { it.enabled }
    }

    /** Connects every server not connected yet; returns what is live and what failed (a refused project server included). */
    suspend fun connectAll(servers: List<McpServer>, cwd: ExecDir): Pair<List<Connected>, List<Failed>> {
        val failed = ArrayList<Failed>()
        for (s in servers) {
            if (live.containsKey(s.name)) continue
            try {
                live[s.name] = connect(s, cwd)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                failed += Failed(s, McpErrors.detail(e))
            }
        }
        return live.values.toList() to failed
    }

    suspend fun connect(server: McpServer, cwd: ExecDir): Connected {
        if (server.scope == McpScope.PROJECT && !projectConsent(server)) {
            throw McpException("${server.name} comes from the project's $PROJECT_FILE and was not approved; it was not started")
        }
        val remote = server.transport == McpTransport.HTTP
        val channel: McpChannel = if (remote) {
            if (!server.url.startsWith("https://") && !server.url.startsWith("http://")) throw McpException("invalid URL for ${server.name}")
            // MCPX-A4-a/b: keys only to the person's own server they were issued for; destination checked and pinned once.
            val unbound = VaultBinding.refused(server)
            if (unbound.isNotEmpty()) throw VaultBinding.Refused(server, unbound)
            val pin = McpDestination.pin(server.url, allowPrivate = server.scope == McpScope.USER)
            // A5 (2.1): a server with a Coffre key over plain http:// on the internet is refused before connecting.
            if (VaultBinding.handlesIn(server).isNotEmpty()) McpDestination.requireTlsForSecrets(server.url, pin)
            // MCPX-A6-b: the 401 answer is a handle too, so it goes through the same binding; [owner] lets the OAuth layer
            // answer only the person's own preset server.
            HttpChannel(server.url, server.headers, headerResolver = VaultBinding.resolver(server) { headerVault() }, pin = pin, owner = server)
        } else {
            if (server.command.isBlank()) throw McpException("${server.name} has no command")
            val log = File(workDir, "mcp-${server.name.filter { it.isLetterOrDigit() }}.log")
            StdioChannel.launch(launcher, listOf(server.command) + server.args, cwd, server.env, log)
        }
        val client = McpClient(server.name, channel)
        try {
            client.connect(connectTimeoutMs)
            val tools = client.tools().map { McpTool(client, it, remote, imageDir = File(workDir, "mcp-images")) }
            return Connected(server, client, tools)
        } catch (e: Exception) {
            client.close()
            // NET11-g (RV-NET11 SHOULD-1): a cancelled run is not a failed server; the cancellation goes on as it was.
            if (e is kotlinx.coroutines.CancellationException) throw e
            val log = (channel as? StdioChannel)?.log?.takeLast(5)?.joinToString(" | ").orEmpty()
            throw McpException(McpErrors.detail(e) + if (log.isNotEmpty()) " — $log" else "")
        }
    }

    /**
     * v22-mcp R3 (critic R2 S-4): live servers whose connection ended since they started (a stdio server that exited) are
     * closed and forgotten, and returned as failed, so the caller decides when to launch them again (no relaunch here).
     */
    fun dropDead(): List<Failed> {
        val dead = live.values.filter { it.client.closed }
        dead.forEach { runCatching { it.client.close() }; live.remove(it.server.name) }
        return dead.map { Failed(it.server, "the MCP server ${it.server.name} stopped after it started") }
    }

    /**
     * v22-mcp R4 (critic R3 S-2): the one dead-server pass, shared by the bridge (BridgedServers) and the native engine
     * (NativeMcpPool). A server that died since the last pass is dropped and counts as a failure; a server still waiting
     * after a failure is not tried (no 30 s connect on every call); every failure [parked] goes on [backoff] (5 s doubling to
     * 5 min); a server live again keeps its count until it has stayed up a minute. Returns what is live and what failed
     * now or is still waiting. Keys are [launchKey]: an edited server is a new key, tried at once.
     */
    suspend fun connectWithBackoff(
        servers: List<McpServer>,
        cwd: ExecDir,
        backoff: ReconnectBackoff,
        parked: (Failed) -> Boolean = { true },
    ): Pair<List<Connected>, List<Failed>> {
        backoff.retain(servers.map(::launchKey).toSet())
        dropDead().forEach { backoff.failed(launchKey(it.server), it.reason) }
        val due = servers.filter { backoff.due(launchKey(it)) }
        val (live, failedNow) = connectAll(due, cwd)
        failedNow.filter(parked).forEach { backoff.failed(launchKey(it.server), it.reason) }
        live.forEach { backoff.connected(launchKey(it.server)) }
        val waiting = backoff.waiting()
        val failed = failedNow + servers.filter { s -> failedNow.none { it.server.name == s.name } && live.none { it.server.name == s.name } }
            .mapNotNull { s -> waiting[launchKey(s)]?.let { Failed(s, it) } }
        return live to failed
    }

    /** Every live MCP tool (re-listed for servers that sent list_changed). */
    suspend fun tools(): List<McpTool> = live.values.toList().flatMap { c ->
        if (c.client.listChanged) {
            val fresh = runCatching { c.client.tools() }.getOrNull()
            if (fresh != null) {
                val remote = c.server.transport == McpTransport.HTTP
                val updated = c.copy(tools = fresh.map { McpTool(c.client, it, remote, imageDir = File(workDir, "mcp-images")) })
                live[c.server.name] = updated
                return@flatMap updated.tools
            }
        }
        c.tools
    }

    fun closeAll() {
        live.values.forEach { runCatching { it.client.close() } }
        live.clear()
    }

    companion object {
        const val PROJECT_FILE = ".outlaw/mcp.json"

        /** Everything that launches [s]: a change to any of it is a different server (its wait starts over). */
        fun launchKey(s: McpServer): String = "${s.name}\u0000${s.url}\u0000${s.command}\u0000${s.args}\u0000${s.headers}\u0000${s.env}"
    }
}
