package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.ProcessLauncher
import com.jarves.mh.outlaw.tool.ProcessTree
import com.jarves.mh.outlaw.tool.ShellTool
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.Workspace
import com.jarves.mh.outlaw.tool.fs.badArgs
import com.jarves.mh.outlaw.tool.fs.boolProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.outlaw.tool.fs.toolError
import com.jarves.mh.outlaw.tool.mcp.TailInputStream
import com.jarves.mh.tools.ApprovalKind
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** One problem the compiler / language server reported. [line] and [column] are 1-based. */
data class Diagnostic(val path: String, val line: Int, val column: Int, val severity: Severity, val message: String, val source: String) {
    enum class Severity { ERROR, WARNING, INFO, HINT }

    fun render(): String = "$path:$line:$column ${severity.name.lowercase()}: $message" + if (source.isNotBlank()) " [$source]" else ""
}

/**
 * Language Server Protocol over stdio (JSON-RPC 2.0 with `Content-Length` framing). On the phone the server runs in the
 * Linux env through [ProcessLauncher]: PRoot writes its stdout (merged with stderr) to a log file, read back with
 * [TailInputStream]; the reader resyncs on the next `Content-Length:` header, so stderr noise never breaks the stream.
 */
class LspConnection(private val input: InputStream, private val output: OutputStream, private val onClose: () -> Unit = {}) {
    private val nextId = AtomicInteger(1)
    private val pending = ConcurrentHashMap<Int, CompletableDeferred<JSONObject>>()
    @Volatile private var closed = false

    /** Server → client notifications (`textDocument/publishDiagnostics` …). */
    @Volatile var onNotification: (method: String, params: JSONObject) -> Unit = { _, _ -> }

    private val reader = Thread({
        val buffered = input.buffered()
        try {
            while (!closed) {
                val msg = readMessage(buffered) ?: break
                val id = msg.opt("id")
                when {
                    msg.has("method") && id != null -> answerServerRequest(msg)
                    msg.has("method") -> runCatching { onNotification(msg.getString("method"), msg.optJSONObject("params") ?: JSONObject()) }
                    id is Number -> pending.remove(id.toInt())?.complete(msg)
                }
            }
        } catch (_: Exception) {
        } finally {
            pending.values.forEach { it.complete(JSONObject().put("error", JSONObject().put("message", "server closed"))) }
            pending.clear()
        }
    }, "lsp-reader").apply { isDaemon = true; start() }

    /** Requests the server makes of us (workspace/configuration, window/workDoneProgress/create …): answered empty. */
    private fun answerServerRequest(msg: JSONObject) {
        val result: Any = when (msg.optString("method")) {
            "workspace/configuration" -> JSONArray().apply { repeat(msg.optJSONObject("params")?.optJSONArray("items")?.length() ?: 1) { put(JSONObject.NULL) } }
            else -> JSONObject.NULL
        }
        runCatching { write(JSONObject().put("jsonrpc", "2.0").put("id", msg.get("id")).put("result", result)) }
    }

    suspend fun request(method: String, params: Any, timeoutMs: Long): JSONObject? {
        val id = nextId.getAndIncrement()
        val d = CompletableDeferred<JSONObject>()
        pending[id] = d
        withContext(Dispatchers.IO) { write(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params)) }
        return withTimeoutOrNull(timeoutMs) { d.await() }.also { pending.remove(id) }
    }

    suspend fun notify(method: String, params: Any) = withContext(Dispatchers.IO) {
        write(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params))
    }

    private fun write(o: JSONObject) {
        val body = o.toString().toByteArray(Charsets.UTF_8)
        synchronized(output) {
            output.write("Content-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
            output.write(body)
            output.flush()
        }
    }

    val isOpen: Boolean get() = !closed && reader.isAlive

    fun close() {
        if (closed) return
        closed = true
        runCatching { output.close() }
        runCatching { input.close() }
        reader.interrupt()
        onClose()
    }

    companion object {
        private val HEADER = "Content-Length:".toByteArray(Charsets.US_ASCII)

        /** Next framed message; bytes before a `Content-Length:` header are skipped (logs). Null at end of stream. */
        fun readMessage(input: InputStream): JSONObject? {
            while (true) {
                // Find "Content-Length:".
                var matched = 0
                while (matched < HEADER.size) {
                    val b = input.read()
                    if (b < 0) return null
                    matched = if (b.toByte() == HEADER[matched]) matched + 1 else if (b.toByte() == HEADER[0]) 1 else 0
                }
                val line = StringBuilder()
                while (true) {
                    val b = input.read()
                    if (b < 0) return null
                    if (b == '\n'.code) break
                    line.append(b.toChar())
                }
                val length = line.toString().trim().toIntOrNull() ?: continue
                if (length <= 0 || length > MAX_MESSAGE) continue
                // Other headers (Content-Type …) up to the blank line.
                while (true) {
                    val header = StringBuilder()
                    while (true) {
                        val b = input.read()
                        if (b < 0) return null
                        if (b == '\n'.code) break
                        if (b != '\r'.code) header.append(b.toChar())
                    }
                    if (header.isEmpty()) break
                }
                val buf = ByteArray(length)
                var off = 0
                while (off < length) {
                    val n = input.read(buf, off, length - off)
                    if (n < 0) return null
                    off += n
                }
                return runCatching { JSONObject(String(buf, Charsets.UTF_8)) }.getOrNull() ?: continue
            }
        }

        private const val MAX_MESSAGE = 32 * 1024 * 1024
    }
}

/**
 * Diagnostics for the agent (FINAL_SCOPE 29): language servers inside Linux when installed (TypeScript / JavaScript via
 * `typescript-language-server`, Python via `pyright-langserver`), one-shot linters otherwise (`ruff`, the project's own
 * `node_modules/.bin/tsc`), and for Kotlin the compiler's output parsed (kotlin-language-server is too heavy for a
 * 4 GB phone). Servers start per project on demand, live while used, and all stop on [trimMemory] (onTrimMemory).
 */
class LspDiagnostics(
    private val exec: LinuxExec,
    private val launcher: ProcessLauncher?,
    private val logDir: File,
    private val quietMs: Long = 1_200,
    private val maxWaitMs: Long = 15_000,
) {
    /** A language server this class knows how to start. */
    data class Server(val id: String, val command: List<String>, val extensions: Set<String>, val initOptions: JSONObject? = null, val languageId: (String) -> String)

    private class Live(val server: Server, val conn: LspConnection, val root: String, val opened: MutableMap<String, Int>)

    private val live = ConcurrentHashMap<String, Live>()
    private val mutex = Mutex()
    private val kotlinCache = ConcurrentHashMap<String, Pair<Long, List<Diagnostic>>>()

    /** Stops every server (onTrimMemory, run end, Docteur « Libérer »). */
    fun trimMemory() {
        live.values.forEach { it.conn.close() }
        live.clear()
    }

    fun liveServers(): List<String> = live.keys.toList()

    /**
     * Diagnostics for [paths] (project-relative; empty = the files a server or linter covers by default).
     *
     * READ path ([runProjectCode] false): only cached results and checkers installed in the Linux env, found on the
     * system PATH (never the project's) and started so they cannot load project executables — the global
     * typescript-language-server pinned to the global tsserver (no automatic typings install), the global `tsc`, and
     * `ruff`. Anything that would run code the project controls (`./node_modules/.bin/tsc`, Gradle, pyright, which runs
     * the project's Python) answers "needs a run: call diagnostics with compile=true".
     *
     * EXEC path ([runProjectCode] true, the tool asks first with [projectCommands] on the card): runs those commands too.
     * [allowed], when given, is the exact command list the person saw on the card; nothing outside it runs.
     */
    suspend fun diagnose(ctx: ToolContext, paths: List<String>, runProjectCode: Boolean, allowed: List<String>?): Pair<List<Diagnostic>, List<String>> {
        val notes = ArrayList<String>()
        val out = ArrayList<Diagnostic>()
        val w = wants(ctx.hostWorkspace, paths)
        if (!exec.available() && (w.ts || w.py || runProjectCode)) notes += "the Linux environment is not installed: only cached results"
        val cmds = if (runProjectCode && exec.available()) projectCommands(ctx, paths).filter { allowed == null || it.command in allowed } else emptyList()
        if (w.ts) out += tsDiagnostics(ctx, paths.filter { it.substringAfterLast('.').lowercase() in TS_EXT }, cmds.firstOrNull { it.kind == Kind.TS }, notes)
        if (w.py) out += pyDiagnostics(ctx, paths.filter { it.endsWith(".py") }, cmds.firstOrNull { it.kind == Kind.PY }, notes)
        if (w.kotlin) out += kotlinDiagnostics(ctx, paths.filter { it.endsWith(".kt") || it.endsWith(".kts") }, cmds.firstOrNull { it.kind == Kind.KOTLIN }, notes)
        if (!w.ts && !w.py && !w.kotlin) notes += "no diagnostics source for these files (Kotlin, TypeScript/JavaScript and Python are supported)"
        return out.sortedWith(compareBy({ it.severity.ordinal }, { it.path }, { it.line })) to notes
    }

    /** Back-compat entry: [compileKotlin] = the EXEC path. */
    suspend fun diagnose(ctx: ToolContext, paths: List<String>, compileKotlin: Boolean): Pair<List<Diagnostic>, List<String>> = diagnose(ctx, paths, compileKotlin, null)

    private data class Wants(val kotlin: Boolean, val ts: Boolean, val py: Boolean)

    private fun wants(root: File, paths: List<String>): Wants {
        val exts = paths.map { it.substringAfterLast('.', "").lowercase() }.toSet()
        return Wants(
            kotlin = paths.isEmpty() && (File(root, "build.gradle.kts").isFile || File(root, "build.gradle").isFile) || exts.any { it == "kt" || it == "kts" },
            ts = paths.isEmpty() && File(root, "tsconfig.json").isFile || exts.any { it in TS_EXT },
            py = paths.isEmpty() && (File(root, "pyproject.toml").isFile || File(root, "setup.py").isFile) || exts.any { it == "py" },
        )
    }

    enum class Kind { KOTLIN, TS, PY }

    /** One command the EXEC path runs; [command] is exactly what goes to `sh -c` (and on the approval card). */
    data class ProjectCommand(val kind: Kind, val command: String)

    /**
     * The exact commands `diagnostics compile=true` would run for [paths] — shown on the approval card (and the
     * « Toujours » key), then run as shown. Empty when nothing needs project code.
     */
    suspend fun projectCommands(ctx: ToolContext, paths: List<String>): List<ProjectCommand> {
        val root = ctx.hostWorkspace
        val w = wants(root, paths)
        val out = ArrayList<ProjectCommand>()
        if (w.kotlin) {
            val task = if (File(root, "app").isDirectory) ":app:compileDebugKotlin" else "compileKotlin"
            val gradle = if (File(root, "gradlew").isFile) "./gradlew" else "gradle"
            out += ProjectCommand(Kind.KOTLIN, "$gradle $task --console=plain -q")
        }
        if (w.ts && File(root, "node_modules/.bin/tsc").exists()) out += ProjectCommand(Kind.TS, "./node_modules/.bin/tsc --noEmit --pretty false")
        if (w.py && exec.available()) {
            systemBin(ctx, "pyright")?.let { bin ->
                val target = paths.filter { it.endsWith(".py") }.ifEmpty { listOf(".") }.joinToString(" ") { shellQuote(it) }
                out += ProjectCommand(Kind.PY, "${shellQuote(bin)} --outputjson $target")
            }
        }
        return out
    }

    // ---- TypeScript / JavaScript ----

    private suspend fun tsDiagnostics(ctx: ToolContext, paths: List<String>, run: ProjectCommand?, notes: MutableList<String>): List<Diagnostic> {
        if (!exec.available()) return emptyList()
        val dir = ExecDir(ctx.hostWorkspace, ctx.guestWorkspace)
        if (run != null) {
            val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed(run.command)), dir, ShellTool.SCRUB_ENV, timeoutMs = 180_000)
            if (r.timedOut) notes += "tsc timed out"
            return parseTsc(r.output).filter { paths.isEmpty() || it.path in paths }
        }
        if (launcher != null) {
            val server = tsServer(ctx)
            if (server != null) {
                val files = paths.ifEmpty { changedOrSome(ctx.hostWorkspace, TS_EXT) }
                serverDiagnostics(ctx, server, files)?.let { return it }
                notes += "typescript-language-server did not answer; trying the global tsc"
            }
        }
        systemBin(ctx, "tsc")?.let { tsc ->
            val project = if (File(ctx.hostWorkspace, "tsconfig.json").isFile) " -p ." else ""
            val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed("PATH=$SYSTEM_PATH ${shellQuote(tsc)} --noEmit --pretty false --tsBuildInfoFile ${shellQuote(tsBuildInfo(ctx))}$project")), dir, ShellTool.SCRUB_ENV, timeoutMs = 180_000)
            return parseTsc(r.output).filter { paths.isEmpty() || it.path in paths }
        }
        notes += if (File(ctx.hostWorkspace, "node_modules/.bin/tsc").exists()) {
            "TypeScript: needs a run — call diagnostics with compile=true (runs the project's ./node_modules/.bin/tsc, asks first)"
        } else {
            "no TypeScript checker installed (npm i -g typescript typescript-language-server in Linux)"
        }
        return emptyList()
    }

    /**
     * The global typescript-language-server pinned to the global tsserver (initializationOptions.tsserver.path), so the
     * project's own node_modules/typescript is never loaded; automatic typings acquisition (an npm install) is off.
     * Null when either is missing.
     */
    internal suspend fun tsServer(ctx: ToolContext): Server? {
        val bin = systemBin(ctx, "typescript-language-server") ?: return null
        val prefix = bin.substringBeforeLast("/bin/", "")
        val candidates = listOfNotNull(
            prefix.takeIf { it.isNotEmpty() }?.let { "$it/lib/node_modules/typescript/lib/tsserver.js" },
            "/usr/local/lib/node_modules/typescript/lib/tsserver.js",
            "/usr/lib/node_modules/typescript/lib/tsserver.js",
        ).distinct().filter { outsideProject(ctx, it) }
        val script = candidates.joinToString("; ") { "[ -f ${shellQuote(it)} ] && echo ${shellQuote(it)} && exit 0" } + "; exit 1"
        val r = exec.run(listOf("sh", "-c", script), ExecDir(ctx.hostWorkspace, ctx.guestWorkspace), timeoutMs = 8_000)
        val tsserver = r.output.trim().lines().lastOrNull()?.trim()?.takeIf { r.ok && it in candidates } ?: return null
        return tsServerFor(bin, tsserver)
    }

    // ---- Python ----

    private suspend fun pyDiagnostics(ctx: ToolContext, paths: List<String>, run: ProjectCommand?, notes: MutableList<String>): List<Diagnostic> {
        if (!exec.available()) return emptyList()
        val out = ArrayList<Diagnostic>()
        val dir = ExecDir(ctx.hostWorkspace, ctx.guestWorkspace)
        var any = false
        if (run != null) {
            val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed(run.command)), dir, ShellTool.SCRUB_ENV, timeoutMs = 180_000)
            out += parsePyright(r.output, ctx.guestWorkspace, ctx.hostWorkspace.absolutePath)
            any = true
        }
        systemBin(ctx, "ruff")?.let { ruff ->
            val target = if (paths.isEmpty()) "." else paths.joinToString(" ") { shellQuote(it) }
            val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed("${shellQuote(ruff)} check --output-format json --no-cache $target")), dir, ShellTool.SCRUB_ENV, timeoutMs = 60_000)
            out += parseRuff(r.output, ctx.guestWorkspace)
            any = true
        }
        if (run == null && systemBin(ctx, "pyright") != null) notes += "Python types: needs a run — call diagnostics with compile=true (pyright runs the project's Python, asks first)"
        if (!any) notes += "no Python checker installed (pip install ruff, or pyright)"
        return out.distinctBy { Triple(it.path, it.line, it.message) }
    }

    // ---- Kotlin ----

    private suspend fun kotlinDiagnostics(ctx: ToolContext, paths: List<String>, run: ProjectCommand?, notes: MutableList<String>): List<Diagnostic> {
        val key = ctx.projectId
        if (run != null) {
            val root = ctx.hostWorkspace
            val dir = ExecDir(root, ctx.guestWorkspace)
            val r = exec.run(listOf("sh", "-c", ShellTool.scrubbed(run.command)), dir, ShellTool.SCRUB_ENV, timeoutMs = 900_000)
            val parsed = parseKotlinc(r.output, root.absolutePath, ctx.guestWorkspace)
            if (r.timedOut) notes += "the Kotlin compile timed out"
            else if (!r.ok && parsed.none { it.severity == Diagnostic.Severity.ERROR }) notes += "the build failed outside Kotlin sources:\n" + r.output.trim().lines().takeLast(15).joinToString("\n")
            kotlinCache[key] = System.currentTimeMillis() to parsed
        }
        val cached = kotlinCache[key]
        if (cached == null) {
            notes += "Kotlin: no compile result yet; call diagnostics with compile=true (runs Gradle, asks first)"
            return emptyList()
        }
        if (run == null) notes += "Kotlin: result of the compile ${(System.currentTimeMillis() - cached.first) / 1000} s ago"
        return cached.second.filter { paths.isEmpty() || it.path in paths }
    }

    /** Feeds the cache from a compile the agent ran itself through the shell tool (same parser). */
    fun recordKotlinOutput(projectId: String, output: String, hostRoot: String, guestRoot: String) {
        val parsed = parseKotlinc(output, hostRoot, guestRoot)
        if (parsed.isNotEmpty() || "BUILD SUCCESSFUL" in output) kotlinCache[projectId] = System.currentTimeMillis() to parsed
    }

    // ---- language server plumbing ----

    /**
     * Absolute path of [bin] on the Linux env's system PATH only (never the project, never a relative PATH entry);
     * null when missing or when it resolves inside the project.
     */
    internal suspend fun systemBin(ctx: ToolContext, bin: String): String? {
        if (!Regex("[A-Za-z0-9._-]+").matches(bin)) return null
        val r = exec.run(listOf("sh", "-c", "PATH=$SYSTEM_PATH command -v $bin"), ExecDir(ctx.hostWorkspace, ctx.guestWorkspace), timeoutMs = 8_000)
        val path = r.output.trim().lines().lastOrNull()?.trim().orEmpty()
        return path.takeIf { r.ok && it.startsWith("/") && outsideProject(ctx, it) }
    }

    private fun outsideProject(ctx: ToolContext, path: String): Boolean {
        val guest = ctx.guestWorkspace.trimEnd('/')
        val host = ctx.hostWorkspace.absolutePath.trimEnd('/')
        return !(path == guest || path.startsWith("$guest/") || path == host || path.startsWith("$host/"))
    }

    /** Opens (or re-syncs) [files] on the project's server and collects publishDiagnostics until the server goes quiet. */
    internal suspend fun serverDiagnostics(ctx: ToolContext, server: Server, files: List<String>): List<Diagnostic>? = mutex.withLock {
        if (files.isEmpty()) return@withLock emptyList()
        val l = ensure(ctx, server) ?: return@withLock null
        val got = ConcurrentHashMap<String, List<Diagnostic>>()
        val last = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
        l.conn.onNotification = { method, params ->
            if (method == "textDocument/publishDiagnostics") {
                val rel = relFromUri(params.optString("uri"), ctx.guestWorkspace, ctx.hostWorkspace.absolutePath)
                if (rel != null) {
                    got[rel] = parseLspDiagnostics(rel, params.optJSONArray("diagnostics") ?: JSONArray(), server.id)
                    last.set(System.currentTimeMillis())
                }
            }
        }
        val ws = Workspace.of(ctx)
        val wanted = HashSet<String>()
        for (rel in files.take(MAX_FILES)) {
            val f = (ws.resolve(rel) as? Workspace.Resolved.Ok)?.file ?: continue
            val text = withContext(Dispatchers.IO) { runCatching { f.readText() }.getOrNull() } ?: continue
            val uri = guestUri(ctx.guestWorkspace, rel)
            wanted += rel
            val version = (l.opened[rel] ?: 0) + 1
            if (l.opened.containsKey(rel)) {
                l.conn.notify("textDocument/didChange", JSONObject().put("textDocument", JSONObject().put("uri", uri).put("version", version)).put("contentChanges", JSONArray().put(JSONObject().put("text", text))))
            } else {
                l.conn.notify("textDocument/didOpen", JSONObject().put("textDocument", JSONObject().put("uri", uri).put("languageId", server.languageId(rel)).put("version", version).put("text", text)))
            }
            l.opened[rel] = version
        }
        val start = System.currentTimeMillis()
        last.set(start)
        while (System.currentTimeMillis() - start < maxWaitMs) {
            delay(100)
            val quiet = System.currentTimeMillis() - last.get() >= quietMs
            if (quiet && got.keys.containsAll(wanted)) break
            if (quiet && System.currentTimeMillis() - start > maxWaitMs / 2 && got.isNotEmpty()) break
            if (!l.conn.isOpen) { live.remove(liveKey(ctx, server)); return@withLock null }
        }
        got.values.flatten()
    }

    private fun liveKey(ctx: ToolContext, server: Server) = "${ctx.projectId}:${server.id}"

    private suspend fun ensure(ctx: ToolContext, server: Server): Live? {
        val key = liveKey(ctx, server)
        live[key]?.takeIf { it.conn.isOpen }?.let { return it }
        live.remove(key)?.conn?.close()
        val launch = launcher ?: return null
        val log = File(logDir, "lsp-${SemanticIndex.safeName(key)}.log")
        log.delete()
        val dir = ExecDir(ctx.hostWorkspace, ctx.guestWorkspace)
        val process = runCatching { withContext(Dispatchers.IO) { launch.launch(server.command, dir, ShellTool.SCRUB_ENV, log) } }.getOrNull() ?: return null
        val tail = TailInputStream(log) { process.isAlive }
        val conn = LspConnection(tail, process.outputStream, onClose = { tail.stop(); ProcessTree.kill(process, 1_000); log.delete() })
        val init = JSONObject()
            .put("processId", JSONObject.NULL)
            .put("rootUri", guestUri(ctx.guestWorkspace, ""))
            .put("workspaceFolders", JSONArray().put(JSONObject().put("uri", guestUri(ctx.guestWorkspace, "")).put("name", ctx.projectSlug)))
            .put("initializationOptions", server.initOptions ?: JSONObject.NULL)
            .put("capabilities", JSONObject().put("textDocument", JSONObject().put("publishDiagnostics", JSONObject().put("relatedInformation", false))).put("workspace", JSONObject().put("configuration", true)))
        val answer = conn.request("initialize", init, INIT_TIMEOUT_MS)
        if (answer == null || answer.has("error")) { conn.close(); return null }
        conn.notify("initialized", JSONObject())
        return Live(server, conn, ctx.guestWorkspace, ConcurrentHashMap()).also { live[key] = it }
    }

    companion object {
        private const val MAX_FILES = 40
        private const val INIT_TIMEOUT_MS = 30_000L
        val TS_EXT = setOf("ts", "tsx", "js", "jsx", "mjs", "cjs")

        /** The Linux env's system PATH: checkers are looked up here only, never in the project. */
        const val SYSTEM_PATH = "/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

        /** typescript-language-server [bin] pinned to [tsserver] (a global install), typings acquisition off. */
        fun tsServerFor(bin: String, tsserver: String) = Server(
            "typescript",
            listOf("/usr/bin/env", "PATH=$SYSTEM_PATH", bin, "--stdio"),
            TS_EXT,
            JSONObject()
                .put("tsserver", JSONObject().put("path", tsserver).put("logVerbosity", "off"))
                .put("disableAutomaticTypingAcquisition", true)
                .put("plugins", JSONArray()),
        ) { p ->
            when (p.substringAfterLast('.').lowercase()) { "ts" -> "typescript"; "tsx" -> "typescriptreact"; "jsx" -> "javascriptreact"; else -> "javascript" }
        }

        fun guestUri(guestRoot: String, rel: String): String {
            val path = (guestRoot.trimEnd('/') + if (rel.isEmpty()) "" else "/$rel")
            return "file://" + path.split('/').joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
        }

        /** file:///guest/root/src/a.ts → src/a.ts (also accepts host paths); null when outside the project. */
        fun relFromUri(uri: String, guestRoot: String, hostRoot: String): String? {
            val path = java.net.URLDecoder.decode(uri.removePrefix("file://"), "UTF-8")
            for (root in listOf(guestRoot.trimEnd('/'), hostRoot.trimEnd('/'))) {
                if (path.startsWith("$root/")) return path.removePrefix("$root/")
            }
            return null
        }

        fun parseLspDiagnostics(rel: String, arr: JSONArray, source: String): List<Diagnostic> = (0 until arr.length()).mapNotNull { i ->
            val d = arr.optJSONObject(i) ?: return@mapNotNull null
            val start = d.optJSONObject("range")?.optJSONObject("start")
            val sev = when (d.optInt("severity", 1)) { 1 -> Diagnostic.Severity.ERROR; 2 -> Diagnostic.Severity.WARNING; 3 -> Diagnostic.Severity.INFO; else -> Diagnostic.Severity.HINT }
            val code = d.opt("code")?.takeIf { it != JSONObject.NULL }?.toString()
            Diagnostic(rel, (start?.optInt("line") ?: 0) + 1, (start?.optInt("character") ?: 0) + 1, sev, d.optString("message").trim() + (code?.let { " ($it)" } ?: ""), d.optString("source").ifBlank { source })
        }

        /** Kotlin compiler / Gradle lines: `e: file:///abs/path/A.kt:12:5 message`, `w: /abs/A.kt: (12, 5): message` (old style). */
        fun parseKotlinc(output: String, hostRoot: String, guestRoot: String): List<Diagnostic> {
            val out = ArrayList<Diagnostic>()
            val modern = Regex("^([ewi]): (?:file://)?(/[^:]+\\.kts?):(\\d+):(\\d+) (.+)$")
            val old = Regex("^([ewi]): (?:file://)?(/[^:]+\\.kts?): \\((\\d+), (\\d+)\\): (.+)$")
            for (raw in output.lines()) {
                val line = raw.trim()
                val m = modern.find(line) ?: old.find(line) ?: continue
                val (sevChar, abs, l, c, msg) = m.destructured
                val rel = listOf(guestRoot.trimEnd('/'), hostRoot.trimEnd('/')).firstNotNullOfOrNull { r -> abs.takeIf { it.startsWith("$r/") }?.removePrefix("$r/") } ?: abs
                val sev = when (sevChar) { "e" -> Diagnostic.Severity.ERROR; "w" -> Diagnostic.Severity.WARNING; else -> Diagnostic.Severity.INFO }
                out += Diagnostic(rel, l.toInt(), c.toInt(), sev, msg.trim(), "kotlinc")
            }
            return out.distinct()
        }

        /** `src/a.ts(3,7): error TS2322: Type 'string' is not assignable…` */
        fun parseTsc(output: String): List<Diagnostic> = output.lines().mapNotNull { raw ->
            val m = Regex("^(.+?)\\((\\d+),(\\d+)\\): (error|warning) (TS\\d+): (.+)$").find(raw.trim()) ?: return@mapNotNull null
            val (p, l, c, s, code, msg) = m.destructured
            Diagnostic(p.removePrefix("./"), l.toInt(), c.toInt(), if (s == "error") Diagnostic.Severity.ERROR else Diagnostic.Severity.WARNING, "$msg ($code)", "tsc")
        }

        /** `pyright --outputjson`: {generalDiagnostics:[{file, severity, message, rule, range{start{line,character}}}]}. */
        fun parsePyright(output: String, guestRoot: String, hostRoot: String): List<Diagnostic> {
            val start = output.indexOf('{')
            if (start < 0) return emptyList()
            val o = runCatching { JSONObject(output.substring(start, output.lastIndexOf('}') + 1)) }.getOrNull() ?: return emptyList()
            val arr = o.optJSONArray("generalDiagnostics") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val d = arr.optJSONObject(i) ?: return@mapNotNull null
                val file = d.optString("file")
                val rel = listOf(guestRoot.trimEnd('/'), hostRoot.trimEnd('/')).firstNotNullOfOrNull { r -> file.takeIf { it.startsWith("$r/") }?.removePrefix("$r/") } ?: file
                val st = d.optJSONObject("range")?.optJSONObject("start")
                val sev = when (d.optString("severity")) { "error" -> Diagnostic.Severity.ERROR; "warning" -> Diagnostic.Severity.WARNING; else -> Diagnostic.Severity.INFO }
                val rule = d.optString("rule").ifBlank { null }
                Diagnostic(rel, (st?.optInt("line") ?: 0) + 1, (st?.optInt("character") ?: 0) + 1, sev, d.optString("message").trim() + (rule?.let { " ($it)" } ?: ""), "pyright")
            }
        }

        /** `ruff check --output-format json`: an array of {filename, location{row,column}, code, message}. */
        fun parseRuff(output: String, guestRoot: String): List<Diagnostic> {
            val start = output.indexOf('[')
            if (start < 0) return emptyList()
            val arr = runCatching { JSONArray(output.substring(start, output.lastIndexOf(']') + 1)) }.getOrNull() ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val file = o.optString("filename")
                val rel = file.removePrefix(guestRoot.trimEnd('/') + "/").removePrefix("./")
                val loc = o.optJSONObject("location")
                val code = o.optString("code").ifBlank { null }
                val sev = if (code == null || code.startsWith("E9") || code == "F821" || code.startsWith("F63") || code.startsWith("F7")) Diagnostic.Severity.ERROR else Diagnostic.Severity.WARNING
                Diagnostic(rel, loc?.optInt("row") ?: 1, loc?.optInt("column") ?: 1, sev, o.optString("message") + (code?.let { " ($it)" } ?: ""), "ruff")
            }
        }

        internal fun shellQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

        /**
         * Where the global READ `tsc` keeps its .tsbuildinfo when the tsconfig has `incremental` / `composite` (RV-H7b
         * SHOULD 6): Linux's /tmp, never the project (a READ writes nothing there). `--incremental false` is not used
         * because a `composite` project refuses it (TS6379).
         */
        internal fun tsBuildInfo(ctx: ToolContext): String =
            "/tmp/outlaw-tsc/" + ctx.projectSlug.replace(Regex("[^A-Za-z0-9._-]"), "_").ifEmpty { "project" } + ".tsbuildinfo"

        /** Files to open when the agent names none: the most recently modified ones of those kinds (capped). */
        fun changedOrSome(root: File, exts: Set<String>, limit: Int = 20): List<String> {
            val out = ArrayList<File>()
            root.walkTopDown().onEnter { d -> d == root || d.name !in setOf("node_modules", ".git", "build", "dist", "out", ".venv", "venv", "__pycache__", ".outlaw") }
                .filter { it.isFile && it.extension.lowercase() in exts }
                .take(2_000).forEach { out += it }
            return out.sortedByDescending { it.lastModified() }.take(limit).map { it.relativeTo(root).invariantSeparatorsPath }
        }
    }
}

/**
 * diagnostics (READ, or EXEC with compile=true): the compiler / language-server problems of the project or of some
 * files, as `path:line:col severity: message`. Kotlin needs compile=true once (runs Gradle, so it asks in « Demander »).
 */
class DiagnosticsTool(private val lsp: LspDiagnostics) : Tool, CallAccess {
    override val spec = ToolSpec(
        NAME,
        "Compiler / language-server diagnostics (errors, warnings) for the project or the given file. TypeScript, " +
            "JavaScript, Python from the installed language servers or linters; Kotlin from the Gradle compile. " +
            "compile=true runs the project's own checkers (Gradle, ./node_modules/.bin/tsc, pyright) and asks first. " +
            "Call it after edits to see what is broken.",
        objectSchema(
            listOf(
                "path" to stringProp("A project-relative file (default: the whole project)"),
                "compile" to boolProp("Run the project's own checkers now (Gradle compile, the project's tsc, pyright; slow; asks first)"),
            ),
        ),
        ToolAccess.EXEC,
    )

    /**
     * Commands shown on each call's card, recorded at preview; the run never goes beyond them. Same keying as
     * BrowserTool's cleared levels (run + call id + arguments, [CallLedger]); recorded twice, the card and the run get
     * the commands common to both (never more than either card showed).
     */
    private val shown = CallLedger<List<String>>(merge = { old, new -> old.filter { it in new } })

    /** Pure: READ unless compile=true (EXEC). */
    override fun accessFor(call: ToolCall): ToolAccess =
        if (Args.parse(call.argumentsJson)?.bool("compile") == true) ToolAccess.EXEC else ToolAccess.READ

    private fun pathOf(a: Args?): List<String> = listOfNotNull(a?.str("path")?.trim()?.takeIf { it.isNotEmpty() })

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = Args.parse(call.argumentsJson)
        if (a?.bool("compile") != true) {
            return ApprovalPreview(ApprovalKind.COMMAND, "Lire les diagnostics", "diagnostics ${a?.str("path").orEmpty()}".trim(), canAlwaysAllow = true)
        }
        val cmds = lsp.projectCommands(context, pathOf(a)).map { it.command }
        val recorded = shown.record(context, call, cmds)
        return ApprovalPreview(
            kind = ApprovalKind.COMMAND,
            summary = "Lancer les vérificateurs du projet pour lire les erreurs",
            commandOrPath = recorded.joinToString("\n").ifEmpty { "diagnostics compile (aucune commande à lancer)" },
            canAlwaysAllow = true,
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", """{"path": "src/main.ts"}""")
        val path = a.str("path")?.trim()?.takeIf { it.isNotEmpty() }
        if (path != null && Workspace.of(context).resolve(path) is Workspace.Resolved.Refused) return toolError(NAME, "path is outside the project or ignored: $path")
        val compile = a.bool("compile") == true
        val (diags, notes) = lsp.diagnose(context, listOfNotNull(path), compile, if (compile) shown.take(context, call) else null)
        val errors = diags.count { it.severity == Diagnostic.Severity.ERROR }
        val warnings = diags.count { it.severity == Diagnostic.Severity.WARNING }
        val body = if (diags.isEmpty()) "no problems reported" else diags.take(MAX_LINES).joinToString("\n") { it.render() } +
            if (diags.size > MAX_LINES) "\n… ${diags.size - MAX_LINES} more" else ""
        return ToolOutcome(body + if (notes.isNotEmpty()) "\n\n" + notes.joinToString("\n") { "note: $it" } else "", "diagnostics : $errors erreurs, $warnings avertissements")
    }

    companion object {
        const val NAME = "diagnostics"
        private const val MAX_LINES = 120
    }
}
