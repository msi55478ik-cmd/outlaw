package com.jarves.mh.mcp

import com.jarves.mh.tools.McpListState
import com.jarves.mh.tools.McpRepository
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpStatus
import com.jarves.mh.tools.McpTestResult
import com.jarves.mh.tools.McpTransport
import com.jarves.mh.tools.McpValidation
import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import com.jarves.mh.tools.ToolResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * [McpRepository] over agy's MCP config. Changes go through `agy mcp add/remove/enable/disable`
 * when agy is installed (agy validates and writes its own file), else straight into
 * `~/.gemini/config/mcp_config.json` (same schema, unknown keys kept). The list is always read back
 * from that file. agy has only a global scope, so every server is [com.jarves.mh.tools.McpScope.USER].
 * Status comes from the last "Tester" (the real MCP handshake, [McpProbe]).
 */
class AgyMcpRepository(
    private val exec: LinuxExec,
    /** Guest path of agy, or null when agy is not installed (file edits only). */
    private val agyPath: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
    /**
     * v22-mcp: « Tester » for an entry carrying a Coffre handle (Connecteurs › MCP, Composio) goes through the app's own
     * client, which resolves the handle at the transport edge; the raw probe would send `vault:…` and always get a 401.
     */
    private val vaultProbe: (suspend (McpServer) -> McpTestResult)? = null,
) : McpRepository {
    private val mutex = Mutex()
    // 0.2.4 backlog 3: « loading » until the first read is done — an EMPTY first state showed the empty-state button,
    // which the skeleton then replaced mid-tap once a slow IO hop started the read (S3SheetsFlowTest's real cause).
    private val _state = MutableStateFlow(McpListState(loading = true))
    override val state: StateFlow<McpListState> = _state.asStateFlow()
    // NET11-h (RV-NET11 SHOULD-2): written after an IO hop and read from IO and Main, so a concurrent map.
    private val lastTests = java.util.concurrent.ConcurrentHashMap<String, McpTestResult>()

    private fun configFile(): File? = exec.guestHome()?.let { File(it, McpConfig.HOME_PATH) }

    private fun decorate(s: McpServer): McpServer = when (val t = lastTests[s.name]) {
        is McpTestResult.Ok -> s.copy(status = McpStatus.CONNECTED, toolCount = t.toolNames.size, lastError = null)
        is McpTestResult.Failed -> s.copy(status = McpStatus.ERROR, lastError = t.error.message.ifBlank { t.error.kind.name })
        // v22-mcp: no « Tester » yet, but an engine could not start it: « Erreur » on the row, the reason on its page.
        null -> McpStartFailures.reason(s.name)?.takeIf { s.enabled }?.let { s.copy(status = McpStatus.ERROR, lastError = it) } ?: s
    }

    private fun readServers(): List<McpServer> {
        val f = configFile() ?: return emptyList()
        return McpConfig.servers(McpConfig.read(f.takeIf { it.isFile }?.readText())).map(::decorate)
    }

    override suspend fun list(): ToolResult<List<McpServer>> = withContext(Dispatchers.IO) {
        if (!exec.available()) return@withContext err(ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE))
        _state.update { it.copy(loading = true) }
        runCatching { readServers() }.fold(
            onSuccess = { list -> _state.update { it.copy(loading = false, servers = list, error = null) }; ToolResult.Ok(list) },
            onFailure = { e -> err(ToolError(ToolErrorKind.OTHER, e.message.orEmpty())) },
        )
    }

    private fun <T> err(e: ToolError): ToolResult<T> {
        _state.update { it.copy(loading = false, error = e) }
        return ToolResult.Err(e)
    }

    /** Runs one `agy mcp …`; null when agy is missing (caller edits the file instead). */
    private suspend fun agy(args: List<String>): ToolResult<Unit>? {
        val agy = agyPath() ?: return null
        val r = exec.run(listOf(agy) + args, exec.toolsDir(), mapOf("NO_COLOR" to "1"), timeoutMs = 60_000)
        if (r.exitCode == 127 && r.output.contains("not found")) return null
        return if (r.ok) ToolResult.Ok(Unit) else ToolResult.Err(
            ToolError(if (r.timedOut) ToolErrorKind.TIMEOUT else ToolErrorKind.OTHER, r.output.lines().lastOrNull { it.isNotBlank() }.orEmpty(), r.output.takeLast(600)),
        )
    }

    private fun editFile(block: (org.json.JSONObject) -> Unit) {
        val f = configFile() ?: error("no Linux home")
        val root = McpConfig.read(f.takeIf { it.isFile }?.readText())
        block(root)
        // v22-mcp R2: the file can carry the bridge's agy-session token: owner-only from the first byte.
        OwnerOnlyFiles.write(f.parentFile!!, f.name, McpConfig.write(root))
    }

    private suspend fun mutate(
        cli: List<String>?,
        file: (org.json.JSONObject) -> Unit,
    ): ToolResult<Unit> = withContext(Dispatchers.IO) {
        if (!exec.available()) return@withContext err(ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE))
        mutex.withLock {
            // A CLI refusal under PRoot falls back to the file (the form already validated the draft).
            val viaCli = cli?.let { agy(it) }?.takeIf { it is ToolResult.Ok }
            val result = viaCli ?: runCatching { editFile(file); ToolResult.Ok(Unit) }
                .getOrElse { ToolResult.Err(ToolError(ToolErrorKind.OTHER, it.message.orEmpty())) }
            val list = runCatching { readServers() }.getOrDefault(_state.value.servers)
            _state.update { it.copy(loading = false, servers = list, error = (result as? ToolResult.Err)?.error) }
            result
        }
    }

    private fun validate(server: McpServer, takenBy: String?): ToolError? {
        val taken = _state.value.servers.map { it.name }.filter { it != takenBy }.toSet()
        val problems = McpValidation.validate(server, taken)
        return if (problems.isEmpty()) null else ToolError(ToolErrorKind.INVALID_INPUT, problems.entries.joinToString { "${it.key}:${it.value}" })
    }

    override suspend fun add(server: McpServer): ToolResult<McpServer> {
        val s = server.copy(name = server.name.trim(), id = server.name.trim())
        validate(s, null)?.let { return err(it) }
        val agy = agyPath()
        // v22-mcp: agy's CLI would write a Coffre handle into an ENABLED entry (then send that literal value over
        // the network). For those entries only write the file with disabled=true; the app's bridge resolves the handle.
        val r = mutate(if (AgentToolSet.carriesHandle(s)) null else agy?.let { McpConfig.addArgs(it, s).drop(1) }) { McpConfig.put(it, s) }
        if (r is ToolResult.Err) return r
        if (!s.enabled) setEnabled(s.name, false)
        return found(s.name)
    }

    override suspend fun update(server: McpServer): ToolResult<McpServer> {
        val oldName = server.id.ifBlank { server.name }
        val s = server.copy(name = server.name.trim(), id = server.name.trim())
        validate(s, oldName)?.let { return err(it) }
        if (oldName != s.name) {
            val removed = remove(oldName)
            if (removed is ToolResult.Err) return removed
            lastTests.remove(oldName)
        }
        lastTests.remove(s.name)
        return add(s)
    }

    override suspend fun remove(id: String): ToolResult<Unit> {
        lastTests.remove(id)
        return mutate(listOf("mcp", "remove", id)) { McpConfig.remove(it, id) }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean): ToolResult<Unit> {
        val handle = runCatching { configFile()?.takeIf { it.isFile }?.let { McpConfig.keepsSwitchInMark(McpConfig.read(it.readText()), id) } == true }
            .getOrDefault(false)
        return mutate(if (handle) null else listOf("mcp", if (enabled) "enable" else "disable", id)) { McpConfig.setEnabled(it, id, enabled) }
    }

    private fun found(name: String): ToolResult<McpServer> =
        _state.value.servers.firstOrNull { it.name == name }?.let { ToolResult.Ok(it) }
            ?: err(ToolError(ToolErrorKind.OTHER, "agy did not save \"$name\""))

    override suspend fun test(id: String): McpTestResult {
        val server = _state.value.servers.firstOrNull { it.id == id } ?: run { list(); _state.value.servers.firstOrNull { it.id == id } }
            ?: return McpTestResult.Failed(ToolError(ToolErrorKind.INVALID_INPUT, id))
        // NET11-i (RV-NET11 SHOULD-3 / RV-FINALC SHOULD-2): one test per server at a time. A second « Tester » while the
        // first runs starts no second probe; the first test owns `testing` and clears it (NET11-f), its result wins.
        var already = false
        _state.update { st -> already = id in st.testing; if (already) st else st.copy(testing = st.testing + id) }
        if (already) return McpTestResult.Failed(ToolError(ToolErrorKind.OTHER, McpTestResult.ALREADY_RUNNING, detail = McpTestResult.ALREADY_RUNNING))
        // NET11-f (RV-FINALC MUST-1): a cancelled test (screen left mid-test) still drops the id from `testing`.
        var cleared = false
        try {
            val start = clock()
            val result = withContext(Dispatchers.IO) {
                when (server.transport) {
                    McpTransport.HTTP -> vaultProbe?.takeIf { AgentToolSet.carriesHandle(server) }?.invoke(server)
                        ?: McpProbe.probeHttp(server.url, server.headers)
                    McpTransport.STDIO -> {
                        if (!exec.available()) McpTestResult.Failed(ToolError(ToolErrorKind.RUNTIME_UNAVAILABLE))
                        else {
                            val argv = listOf("sh", "-c", McpProbe.STDIO_SCRIPT, "sh", server.command) + server.args
                            val r = exec.run(argv, exec.toolsDir(), server.env + McpProbe.stdioEnv(), timeoutMs = 150_000)
                            if (r.timedOut) McpTestResult.Failed(ToolError(ToolErrorKind.TIMEOUT))
                            else McpProbe.parseStdio(r.output, clock() - start)
                        }
                    }
                }
            }
            lastTests[server.name] = result
            _state.update { st -> st.copy(testing = st.testing - id, servers = st.servers.map { if (it.id == id) decorate(it) else it }) }
            cleared = true
            return result
        } finally {
            if (!cleared) _state.update { st -> st.copy(testing = st.testing - id) }
        }
    }
}
