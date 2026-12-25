package com.jarves.mh.atelier

import android.content.Context
import com.jarves.mh.atelier.rrsi.RrsiHistory
import com.jarves.mh.mcp.McpConfig
import com.jarves.mh.outlaw.core.LoopLimits
import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.tools.McpScope
import com.jarves.mh.tools.McpServer
import com.jarves.mh.tools.McpTransport
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The app's one Atelier (level 1): the versioned store in app-private storage, the `outlaw_config` operations, RRSI's
 * evaluator, and what a native run reads at start. Built on first use; [peek] for composables that only show it.
 */
class Atelier private constructor(
    context: Context,
    /** The theme readability check (ui.theme.AtelierThemeApply.readabilityProblems), handed in by the UI layer (ARCH-H). */
    readability: (DesignTokens) -> List<String>,
) {
    private val app = context.applicationContext
    val promptIds: List<String> = runCatching { app.assets.list("outlaw/prompts")?.filter { it.endsWith(".md") }?.map { it.removeSuffix(".md") } }
        .getOrNull().orEmpty().sorted()
    val store = AtelierStore(AtelierStore.dir(app.filesDir), AtelierSchema(promptIds.toSet(), readability))
    val evaluator = AtelierEvaluator(RrsiHistory(File(store.root, "rrsi-history.jsonl")))
    val ops = AtelierOps(store, ::defaultText, promptIds, evaluator)

    fun defaultText(path: String): String? = when {
        path == AtelierInvariants.THEME -> DesignTokensSchema.toJson(DesignTokens.DEFAULT)
        path == AtelierInvariants.LOOP -> LoopConfigSchema.defaultsJson(LoopLimits())
        AtelierInvariants.PROMPT.matches(path) -> runCatching {
            app.assets.open("outlaw/$path").use { OutlawProfiles.cleanPrompt(it.readBytes().decodeToString()) + "\n" }
        }.getOrNull()
        else -> null
    }

    /** What the native engine reads at each run start. */
    val runConfig: AtelierRunConfig = object : AtelierRunConfig {
        override fun loop(): LoopConfig = store.state.value.loop
        override fun prompt(promptFile: String): String? = store.read("prompts/$promptFile.md")
        override fun tools(): List<Tool> = listOf(OutlawConfigTool(ops))
    }

    private val _liveLogs = kotlinx.coroutines.flow.MutableStateFlow<List<StudioLogs.LiveLog>>(emptyList())

    /** Part 3.3: long-task logs (`outlaw-run`) to stream into the chat, once the guest is attached. */
    val liveLogs: kotlinx.coroutines.flow.StateFlow<List<StudioLogs.LiveLog>> = _liveLogs

    @Volatile private var attached = false
    @Volatile var workspace: StudioWorkspace? = null
        private set

    /** Every Atelier file as Outlaw uses it now: the shipped text, overridden by the store's live files. */
    fun effective(): Map<String, String> {
        val out = sortedMapOf<String, String>()
        (listOf(AtelierInvariants.THEME, AtelierInvariants.LOOP) + promptIds.map { "prompts/$it.md" }).forEach { p -> defaultText(p)?.let { out[p] = it } }
        out.putAll(store.files())
        return out
    }

    /**
     * Connects Outlaw Studio to the workspaces ([workspaces] = host `files/workspaces`): keeps `outlaw-harness/` and the
     * running project's `.outlaw-harness/` in step with the stores (hot: after every change), reads the agent's edits
     * there while a run is active ([StudioWorkspace.scan]) and streams their `logs/`. [runningProject] = the id of the
     * project whose run is active, or null. Once per process.
     */
    fun attachWorkspace(
        workspaces: File,
        scope: kotlinx.coroutines.CoroutineScope,
        runningProject: kotlinx.coroutines.flow.StateFlow<String?>,
        bridge: AtelierBridge,
        harness: StudioHarness?,
    ) {
        synchronized(this) { if (attached) return; attached = true }
        val dedicated = File(workspaces, StudioWorkspace.DEDICATED)
        fun dirs(): List<Pair<File, String>> {
            val out = arrayListOf(dedicated to StudioWorkspace.DEDICATED)
            workspaces.listFiles { f -> f.isDirectory && f.name != StudioWorkspace.DEDICATED }.orEmpty().forEach { p ->
                val d = File(p, StudioWorkspace.IN_PROJECT)
                if (p.name == runningProject.value || d.isDirectory) out += d to p.name
            }
            return out
        }
        val ws = StudioWorkspace(::effective, { store.history() }, { store.state.value.current }, harness, applyAtelier = { slug, path, content, summary ->
            val body = org.json.JSONObject().put("op", if (content == null) "delete" else "set").put("path", path).put("summary", summary)
            if (content != null) body.put("content", content)
            bridge.handle("${slug}__cstudio${System.nanoTime() % 1_000_000_000}", body.toString())
        })
        workspace = ws
        bridge.studio = object : AtelierBridge.Studio {
            override suspend fun scan(slug: String): String {
                val d = dirs().firstOrNull { it.second == slug }?.first ?: dedicated
                return ws.scan(d, slug).joinToString("\n").ifEmpty { "aucune modification à appliquer dans live/ ni harness/" }
            }
            override suspend fun test(): String = harness?.test()?.also { ws.remember(listOf("test : $it")) } ?: "harnais indisponible"
            override suspend fun harnessUndo(): String = harness?.undoLast()?.also { ws.remember(listOf("undo harness : $it")) } ?: "harnais indisponible"
            override suspend fun status(): String = harness?.status() ?: "harnais indisponible"
        }
        val logs = StudioLogs({ dirs().map { File(it.first, "logs") } })
        logs.start(scope)
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { logs.logs.collect { _liveLogs.value = it } }
        scope.launch { runningProject.collect { logs.setActive(it != null) } }
        // Hot: every store change (and every new running project) rewrites the folders.
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            kotlinx.coroutines.flow.combine(store.state, runningProject) { a, b -> a.revision to b }.collect { (_, project) ->
                project?.let { StudioWorkspace.excludeFromGit(File(workspaces, it)) }
                dirs().forEach { (d, _) -> runCatching { ws.render(d) } }
            }
        }
        // The agent's edits, read every 2 s while a run is active (the harness changes on its own too: re-render then).
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            var harnessSeen: Map<String, String>? = null
            while (true) {
                runningProject.first { it != null }
                val h = runCatching { harness?.files() }.getOrNull()
                if (h != null && h != harnessSeen) { harnessSeen = h; dirs().forEach { (d, _) -> runCatching { ws.render(d) } } }
                dirs().forEach { (d, slug) -> runCatching { ws.scan(d, slug) } }
                kotlinx.coroutines.delay(2_000)
            }
        }
    }

    companion object {
        @Volatile private var instance: Atelier? = null

        fun get(context: Context, readability: (DesignTokens) -> List<String>): Atelier =
            instance ?: synchronized(this) { instance ?: Atelier(context, readability).also { instance = it } }

        /** The Atelier if the app already built it (composables that only display it; tests leave it null). */
        fun peek(): Atelier? = instance
    }
}

/**
 * Installs the guest half of `outlaw_config`: the MCP server script ([SCRIPT_ASSET] → [SCRIPT_GUEST]) and its entry in
 * agy's MCP config ([SERVER_NAME]), so Antigravity sees the tool. Idempotent; called before each agy launch.
 */
object AtelierGuest {
    const val SCRIPT_ASSET = "outlaw/atelier/outlaw-config.mjs"
    const val SCRIPT_GUEST = "/usr/local/lib/outlaw/outlaw-config.mjs"
    const val NODE_GUEST = "/usr/local/lib/nodejs/current/bin/node"
    const val SERVER_NAME = "outlaw-atelier"

    fun server(): McpServer = McpServer(SERVER_NAME, SERVER_NAME, McpTransport.STDIO, command = NODE_GUEST, args = listOf(SCRIPT_GUEST, "--mcp"), scope = McpScope.USER)

    /** [rootfs] = the guest `/` on the host, [guestHome] = the guest `/root`. False on any I/O error. */
    fun ensure(rootfs: File, guestHome: File, script: String): Boolean = runCatching {
        val target = File(rootfs, SCRIPT_GUEST.removePrefix("/"))
        if (!(target.isFile && target.readText() == script)) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".outlaw-config.tmp")
            tmp.writeText(script)
            if (!tmp.renameTo(target)) { target.writeText(script); tmp.delete() }
        }
        target.setReadable(true, true)
        val cfg = File(guestHome, McpConfig.HOME_PATH)
        val root = McpConfig.read(cfg.takeIf { it.isFile }?.readText())
        val existing = McpConfig.servers(root).firstOrNull { it.name == SERVER_NAME }
        val want = server()
        // The person may switch it off in Réglages › MCP: an existing entry keeps its on/off state.
        if (existing == null || existing.command != want.command || existing.args != want.args) {
            McpConfig.put(root, want.copy(enabled = existing?.enabled ?: true))
            cfg.parentFile?.mkdirs()
            val tmp = File(cfg.parentFile, ".mcp_config.json.atelier.tmp")
            tmp.writeText(McpConfig.write(root))
            if (!tmp.renameTo(cfg)) { cfg.writeText(tmp.readText()); tmp.delete() }
        }
        File(guestHome, AtelierBridge.GUEST_DIR).mkdirs()
        true
    }.getOrDefault(false)
}
