package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.AutoLine
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/**
 * 2.2 « Godot dans Outlaw »: the godot_* tools, offered to every agent (main chat and personal agents: they all get
 * BuiltinMcp's tools). Each call goes to the project's headless Godot through [GodotTarget] (it starts Godot when
 * needed). Inside res:// the work is Auto (« Fait automatiquement »); scripts that reach processes/network/native code,
 * files outside the project and project.godot ask the person first. The bridge's guard is lifted only by the person's
 * yes on the card that showed the flagged code: `approved` for the full-script card of godot_write_script, the card's
 * `approved_id` (bound to the flagged files' bytes) for run, screenshot, export and edits.
 */
object GodotTools {
    const val PROJECT_INFO = "godot_project_info"
    const val SCENE_TREE = "godot_scene_tree"
    const val EDIT = "godot_edit"
    const val WRITE_SCRIPT = "godot_write_script"
    const val RUN = "godot_run"
    const val SCREENSHOT = "godot_screenshot"
    const val EXPORT = "godot_export"
    val NAMES = setOf(PROJECT_INFO, SCENE_TREE, EDIT, WRITE_SCRIPT, RUN, SCREENSHOT, EXPORT)

    /** Where previews go in the Outlaw project (the chat shows them inline); the newest [KEEP_SHOTS] are kept. */
    const val SHOT_DIR = ".outlaw/godot"
    const val KEEP_SHOTS = 12
    /**
     * r3 MUST 3: the approval id each flagged-code card showed, by exact call (id + arguments). The bridge gave it with the
     * files the card showed whole (approval_preview); the yes sends it back and the bridge approves only if those files
     * still match byte for byte. Per call, never per project (no shared cache of flagged lines); bounded; spent by the run.
     */
    private val shownApprovals = java.util.concurrent.ConcurrentHashMap<String, String>()
    private const val SHOWN_MAX = 64
    private fun cardKey(call: ToolCall) = call.id + "\u0000" + call.argumentsJson

    internal fun rememberShown(call: ToolCall, id: String) {
        while (shownApprovals.size >= SHOWN_MAX) shownApprovals.keys.firstOrNull()?.let { shownApprovals.remove(it) } ?: break
        shownApprovals[cardKey(call)] = id
    }

    /** The id THIS call's card showed, removed (a yes is spent once; a refused call does not leave it behind). */
    internal fun takeShown(call: ToolCall): String? = shownApprovals.remove(cardKey(call))

    // R4 (critic R3 NIT 1): also line/paragraph separators, a lone carriage return, the Mongolian vowel separator,
    // variation selectors and tag characters (U+E0000–E007F, a surrogate pair in a Kotlin string).
    private val INVISIBLE = Regex("[\u00AD\u180E\u200B-\u200F\u2028-\u202E\u2060-\u2069\uFE00-\uFE0F\uFEFF]|\r(?!\n)|[\\x{E0000}-\\x{E007F}]")

    /** Invisible and bidi marks as \uXXXX (\uXXXXX above U+FFFF) on the card: the person reads what Godot will read. */
    fun visible(text: String): String = INVISIBLE.replace(text) { m -> "\\u" + "%04X".format(m.value.codePointAt(0)) }

    /**
     * The flagged-code card for [request] (approval_preview: {scope: project} or {paths, nodes}): every file the bridge
     * flags NOW, whole, then an end line. Returns the body and the approval id; a null id means the card refuses (the
     * files cannot be shown whole, or the bridge could not be asked) and nothing can be approved from it.
     */
    internal suspend fun flaggedCard(target: GodotTarget, context: ToolContext, request: JSONObject): Pair<String, String?> {
        val t = GodotTexts.current
        val conn = target.connect(context)
        if (conn is GodotConnect.AutoloadsNeedApproval) return autoloadCard(conn.verdict)
        val c = (conn as? GodotConnect.Ready)?.client ?: return t.flaggedNoPreview to null
        val res = (c.callIo("approval_preview", request, 30_000) as? GodotReply.Ok)?.result ?: return t.flaggedNoPreview to null
        val files = res.optJSONArray("files") ?: org.json.JSONArray()
        if (files.length() == 0) return "" to null
        val id = res.optString("approval_id")
        var chars = 0
        for (i in 0 until files.length()) chars += files.optJSONObject(i)?.optString("text").orEmpty().length
        val body = StringBuilder()
        if (!res.optBoolean("showable", false) || id.length != 64 || chars > MAX_APPROVED_CHARS) {
            body.append(t.flaggedUnshowable)
            for (i in 0 until files.length()) files.optJSONObject(i)?.let { body.append("\n• ").append(visible(it.optString("path"))) }
            return body.toString() to null
        }
        for (i in 0 until files.length()) {
            val f = files.optJSONObject(i) ?: continue
            val path = f.optString("path")
            body.append("── ").append(visible(path)).append(" ──\n")
            body.append(if (path.startsWith("node:")) path.removePrefix("node:") else visible(f.optString("text"))).append("\n\n")
        }
        body.append("# — ").append(t.fmt(t.flaggedEnd, files.length().toString(), chars.toString()))
        return body.toString() to id
    }

    /** Prefix of a card id that approves the project's autoloads (engine side), not a bridge approval id. */
    const val AUTOLOAD_ID = "autoload:"

    /**
     * R5: the autoload card. Godot runs autoloads before the bridge, so the engine checks them first; when one is flagged
     * the card shows every flagged file whole and the yes is bound to their paths and bytes. Nothing to approve when the
     * check could not follow an entry, or the files do not fit on the card whole.
     */
    internal fun autoloadCard(v: GodotAutoloads.Verdict): Pair<String, String?> {
        val t = GodotTexts.current
        return when (v) {
            is GodotAutoloads.Verdict.Clean -> "" to null
            is GodotAutoloads.Verdict.Unresolved ->
                (t.autoloadCantCheck + v.entries.take(12).joinToString("") { "\n• " + cardEntry(it, t) }) to null
            is GodotAutoloads.Verdict.Flagged -> {
                val chars = v.files.sumOf { it.text.length }
                if (chars > MAX_APPROVED_CHARS) {
                    (t.flaggedUnshowable + v.files.joinToString("") { "\n• " + visible(it.path) }) to null
                } else {
                    val body = StringBuilder()
                    for (f in v.files) body.append("── ").append(visible(f.path)).append(" ──\n").append(visible(f.text)).append("\n\n")
                    body.append("# — ").append(t.fmt(t.flaggedEnd, v.files.size.toString(), chars.toString()))
                    body.toString() to AUTOLOAD_ID + v.approvalId
                }
            }
        }
    }

    /**
     * beta-4 F1 (critic R8B SHOULD 2): one Unresolved entry as the person reads it on the card — the pin labels, the
     * « changed while Godot was starting » mark, « (settings syntax) » and « more than N files » in the phone's language
     * ([GodotTexts]); a path or setting stays as written, made [visible]. The model keeps the English entry ([cantCheckFix]).
     */
    internal fun cardEntry(entry: String, t: GodotTexts = GodotTexts.current, locale: java.util.Locale = java.util.Locale.getDefault()): String {
        val changed = entry.endsWith(GodotAutoloads.CHANGED_MARK)
        val e = if (changed) entry.removeSuffix(GodotAutoloads.CHANGED_MARK).trimEnd() else entry
        val more = MORE_FILES.matchEntire(e)
        val said = when {
            e == GodotAutoloads.PIN_ROOT -> t.pinRoot
            e == GodotAutoloads.PIN_UIDS -> t.pinUids
            e == GodotAutoloads.PIN_CLASSES -> t.pinClasses
            e.endsWith(SETTINGS_SYNTAX) -> t.fmt(t.settingsSyntax, "\u2068" + visible(e.removeSuffix(SETTINGS_SYNTAX)) + "\u2069")
            // Critic F1 S3: the count in the phone's digits (ar: « ٤٠٠٠ »), like every other number on screen.
            more != null -> t.fmt(t.moreFiles, more.groupValues[1].toLongOrNull()?.let { String.format(locale, "%d", it) } ?: more.groupValues[1])
            // Critic F1 S4b: a bare path is an isolate (FSI…PDI), so a Latin path keeps its own order and an Arabic card
            // line stays right to left with its bullet on the right.
            else -> "\u2068" + visible(e) + "\u2069"
        }
        return if (changed) t.fmt(t.changedMark, said) else said
    }

    private const val SETTINGS_SYNTAX = " (settings syntax)"
    private val MORE_FILES = Regex("more than (\\d+) files")

    /** What the model reads when the autoloads hold Godot back (the person reads the needs-approval line). */
    internal fun autoloadOutcome(v: GodotAutoloads.Verdict): ToolOutcome {
        val t = GodotTexts.current
        return when (v) {
            is GodotAutoloads.Verdict.Flagged -> ToolOutcome(
                "error: needs_approval (${v.kinds.joinToString { it.name.lowercase() }}): Godot was not started. The project's autoloads " +
                    "(${v.files.joinToString { it.path }}) run before anything else and use APIs that need the person's OK. If they " +
                    "are really needed, call godot_edit, godot_run_scene, godot_screenshot or godot_export again with needs_approval saying why in one " +
                    "sentence: the card shows them whole; otherwise remove them from project.godot [autoload].",
                t.fmt(t.needsApproval, v.kinds.joinToString(", ") { t.kindName(it.name.lowercase()) }), isError = true,
            )
            else -> {
                val entries = (v as? GodotAutoloads.Verdict.Unresolved)?.entries.orEmpty()
                ToolOutcome(
                    "error: Godot was not started. Something Godot loads at start cannot be checked: " +
                        entries.take(8).joinToString() + ". To fix: " +
                        entries.map { cantCheckFix(it) }.distinct().take(6).joinToString("; ") + ". Then retry.",
                    t.autoloadCantCheck, isError = true,
                )
            }
        }
    }

    /**
     * R7 (critic R6 SHOULD 1): what the model is told to fix for each entry the pre-flight could not check — the real
     * source (project.binary, a native library, an .import file, a setting, Godot's cache…), not always [autoload].
     */
    internal fun cantCheckFix(entry: String): String = when {
        entry.endsWith(GodotAutoloads.CHANGED_MARK) ->
            "${entry.removeSuffix(GodotAutoloads.CHANGED_MARK).trimEnd()} kept changing between the check and Godot's start " +
                "(something is still writing it): let that finish, then retry"
        entry == "res://project.binary" -> "delete res://project.binary (Godot reads it instead of project.godot)"
        entry.endsWith("(settings syntax)") ->
            "open and save ${entry.substringBefore(" (settings syntax)")} in Godot: the file has a hand-edited " +
                "line or a spelling the check cannot safely read; preserve the project's input actions"
        entry == "res://.godot/extension_list.cfg" ->
            "remove the native library (GDExtension) listed in res://.godot/extension_list.cfg: the check cannot read native code"
        entry == GodotAutoloads.EXE_OVERRIDE -> "delete the override.cfg next to the Godot binary (Outlaw never writes one)"
        entry == "res://.godot/global_script_class_cache.cfg" ->
            "Godot's class cache cannot be read: delete res://.godot/global_script_class_cache.cfg and let Godot rebuild it"
        entry.startsWith("more than ") -> "load fewer files at start (autoloads and start settings): too many to check"
        ".import" in entry ->
            "an .import file (${entry.substringBefore(".import")}.import) points Godot at something that is not its own " +
                "imported data, or names a Resource it cannot check: delete that .import so Godot imports the file again, or remove the reference"
        entry.startsWith("autoload/") ->
            "fix project.godot [autoload] (and override.cfg): an autoload must be a res:// text file (.gd, .tscn, .tres) " +
                "inside the project, not user://, absolute, relative, res://.godot/ or binary, with a uid naming exactly one file"
        !entry.startsWith("res://") && !entry.startsWith("uid://") && entry.contains('=') ->
            "change the setting ${entry.substringBefore('=')} in project.godot (or override.cfg): its value makes Godot load " +
                "something the check cannot follow (outside the project, binary, or an Object with a script)"
        entry.startsWith("preload(") -> "write the preload(…) path as a literal string (or a const holding one literal)"
        else -> "$entry is loaded at start but cannot be checked (binary, an unknown file type, a link, outside the project " +
            "or in res://.godot/): use res:// text files (.gd, .tscn, .tres) inside the project, or stop loading it at start"
    }

    /** A file that needs the person's yes must fit on the card whole (steer 2); same bound as the Blender bridge. */
    const val MAX_APPROVED_CHARS = 12_000

    /**
     * How long godot_write_script waits for write_file (round-3 S5): the bridge may run its parse check twice (raw,
     * then with chat-app marks removed), each killed at PARSE_TIMEOUT_MS (20 s) in outlaw_godot_bridge.gd, plus the
     * write itself. GodotShouldR3Test reads PARSE_TIMEOUT_MS from the asset so the two cannot drift apart.
     */
    const val WRITE_TIMEOUT_MS = 55_000

    /** [content] as a new-file unified diff: the approval card's before/after then shows every line. */
    fun newFileDiff(path: String, content: String): String {
        val lines = content.split('\n')
        return buildString {
            append("--- /dev/null\n+++ b/").append(path.removePrefix("res://")).append("\n@@ -0,0 +1,").append(lines.size).append(" @@\n")
            lines.forEach { append('+').append(it).append('\n') }
        }
    }
    /** Between a card's words and the project-relative file it produced (screenshot, export). */
    const val PATH_SEP = " · "

    private val OUTPUT = Regex("""^(\.outlaw/godot/godot-\d{1,19}\.png|godot/\.outlaw/export/web/index\.html|godot/\.outlaw/export/android/[a-z0-9-]{1,40}\.apk)$""")

    /** The project-relative file a godot_screenshot / godot_export card names at its end, or null. Fixed folders only. */
    fun outputPath(tool: String?, summary: String?): String? {
        val name = tool?.trim()?.lowercase()
        if (name != SCREENSHOT && name != EXPORT) return null
        val last = summary?.trim()?.substringAfterLast(PATH_SEP, "").orEmpty()
        return last.takeIf { OUTPUT.matches(it) }
    }

    fun tools(target: GodotTarget, exporters: Map<String, GodotExporter>): List<Tool> = listOf(
        GodotProjectInfoTool(target), GodotSceneTreeTool(target), GodotEditTool(target), GodotWriteScriptTool(target),
        GodotRunTool(target), GodotScreenshotTool(target), GodotExportTool(exporters),
    )

    /** The app's tools: on Outlaw's own Godot when Outlaw's Linux exists (until installed they say « installe-moi »). */
    fun forApp(context: android.content.Context, exec: com.jarves.mh.tools.impl.LinuxExec?, cloud: GodotCloud? = null): List<Tool> {
        if (exec == null || !exec.available()) return emptyList()
        val engine = GodotEngine.forApp(context, exec)
        val signer = ApksigGameSigner { AndroidKeystoreGameKey.get() }
        // cloud: v22-ag's shared Cloud target behind [GodotCloud] (adapter at that merge); null until then.
        // F2 (audit C #27): no adapter = no « cloud » target at all, so the agent is never offered an export that cannot work.
        val exporters = buildMap<String, GodotExporter> {
            put("local", LocalGodotExporter(engine, signer))
            if (cloud != null) put("cloud", CloudGodotExporter(cloud, signer))
        }
        return tools(engine, exporters)
    }
}

/**
 * True only when a person said yes to THIS very call through the gate (card tap or unlocked notification): the loop
 * runs the call inside ClearedPerCall(personSaidYes = true). The bridge's `approved` / `approved_id` comes from here and nowhere else —
 * not from the access class, not from Auto, not from a « Toujours » rule, never from the model's arguments.
 */
internal suspend fun personSaidYes(call: ToolCall): Boolean =
    kotlinx.coroutines.currentCoroutineContext()[com.jarves.mh.outlaw.tool.ClearedPerCall]?.let { it.personSaidYes && it.covers(call) } == true

/** The reason the agent gave with needs_approval: non-empty only on a retry the bridge asked for (r3 MUST 1). */
internal fun askedWhy(call: ToolCall): String =
    runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }).optString("needs_approval") }.getOrDefault("").trim()

/**
 * r3 MUST 1: the bridge's guard is lifted only on a retry that carries needs_approval — the card then showed what the
 * scan flagged — and only by the person's own yes for THIS call. A yes on a plain card (a run, a screenshot, an
 * open_scene: nothing flagged was shown) is a yes to that action, scanned by the bridge as usual.
 */
internal suspend fun yesOnFlaggedCard(call: ToolCall): Boolean = askedWhy(call).isNotEmpty() && personSaidYes(call)

/** The person's yes for THIS call came from the notification (it shows only the start of the request). */
internal suspend fun yesFromNotification(call: ToolCall): Boolean =
    kotlinx.coroutines.currentCoroutineContext()[com.jarves.mh.outlaw.tool.ClearedPerCall]
        ?.let { it.personSaidYes && it.viaNotification && it.covers(call) } == true

/**
 * r3 MUST 2 (same rule as v22-bl's Blender bridge): a call that needed the person's approval never lifts the guard on a
 * notification yes — the shade shows a few lines, not the flagged code. Nothing is sent; only the card in Outlaw, which
 * shows all of it, carries that yes.
 */
/** r3 MUST 3: a yes on a card that could not show the flagged files whole (or no such card) approves nothing. */
internal fun noCardOutcome(): ToolOutcome = ToolOutcome(
    "error: not run. The approval card could not show every flagged file whole (binary, too long, or Godot could not be " +
        "asked), so the person's yes approves nothing. Keep the flagged code in small text scripts, then call again with " +
        "needs_approval.",
    GodotTexts.current.flaggedUnshowable, isError = true,
)

internal fun seeCardOutcome(): ToolOutcome = ToolOutcome(
    "error: not run. The person said yes from the notification, which cannot show the flagged code. Ask them to approve " +
        "it on the card in Outlaw (the card shows all of it), then call again.",
    GodotTexts.current.seeCard, isError = true,
)

/** Shared plumbing: arguments, connecting, turning a bridge reply into what the model and the card read. */
abstract class GodotTool(
    protected val target: GodotTarget,
    name: String,
    description: String,
    schema: String,
    access: ToolAccess,
) : Tool {
    override val spec = ToolSpec(name, description, schema, access)

    protected fun args(call: ToolCall): JSONObject? = try {
        if (call.argumentsJson.isBlank()) JSONObject() else JSONObject(call.argumentsJson)
    } catch (_: JSONException) {
        null
    }

    protected fun bad(msg: String) = ToolOutcome("error: $msg", GodotTexts.current.fmt(GodotTexts.current.failed, msg), isError = true)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.OTHER, "Godot · " + spec.name.removePrefix("godot_"), call.argumentsJson.take(600))

    /** Calls the bridge; a broken connection is reported to the engine (it restarts Godot next time). */
    protected suspend fun send(context: ToolContext, cmd: String, params: JSONObject, timeoutMs: Int = 30_000): Pair<GodotReply, ToolOutcome?> {
        val c = when (val ready = target.connect(context)) {
            is GodotConnect.Unavailable -> return GodotReply.NotFound to ToolOutcome(ready.content, ready.summary, isError = true)
            is GodotConnect.AutoloadsNeedApproval -> return GodotReply.NotFound to GodotTools.autoloadOutcome(ready.verdict)
            is GodotConnect.Ready -> ready.client
        }
        val r = c.callIo(cmd, params, timeoutMs)
        if (r == GodotReply.Dropped || r == GodotReply.NotFound || r == GodotReply.BadToken) target.broken(r, c)
        return r to (if (r is GodotReply.Ok) null else outcomeOf(r))
    }

    protected fun outcomeOf(r: GodotReply): ToolOutcome {
        val t = GodotTexts.current
        return when (r) {
            is GodotReply.Ok -> ToolOutcome(r.result.toString(), spec.name)
            is GodotReply.NeedsApproval -> ToolOutcome(
                "error: needs_approval (${r.kinds.joinToString()}): ${r.message}. ${r.matches.take(600)}\nIf this is really needed, call " +
                    "${spec.name} again with needs_approval explaining why in one sentence: Outlaw asks the person, then it runs.",
                t.fmt(t.needsApproval, r.kinds.joinToString(", ") { t.kindName(it) }), isError = true,
            )
            is GodotReply.Failed -> ToolOutcome(
                "error: ${r.error}: ${r.message.take(1_000)}" + (r.raw.optJSONArray("errors")?.let { "\n" + it.toString().take(2_000) } ?: ""),
                t.fmt(t.failed, r.error), isError = true,
            )
            GodotReply.NoAnswer -> ToolOutcome(
                "error: Godot accepted the request but did not answer in time (Android may have paused Outlaw's Linux, or a long " +
                    "task is still running). Call godot_scene_tree before retrying.",
                t.noAnswer, isError = true,
            )
            GodotReply.Dropped, GodotReply.NotFound, GodotReply.BadToken, GodotReply.NoToken -> ToolOutcome(
                "error: Godot stopped (idle stop or crash; on an idle stop the open scene was saved first). It starts again on " +
                    "the next call: reopen the scene with godot_edit open_scene, then go on.",
                t.dropped, isError = true,
            )
            GodotReply.Busy -> ToolOutcome("error: Godot is busy with other requests; retry in a moment.", t.noAnswer, isError = true)
        }
    }

    protected fun shotDir(context: ToolContext) = File(context.hostWorkspace, GodotTools.SHOT_DIR)

    /** A call carrying needs_approval asks the person in every mode (DESTRUCTIVE); otherwise the tool's own access. */
    protected fun askedAccess(call: ToolCall): ToolAccess =
        if (args(call)?.optString("needs_approval").orEmpty().isNotBlank()) ToolAccess.DESTRUCTIVE else spec.access

    protected suspend fun askedPreview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val why = askedWhy(call)
        val path = args(call)?.optString("path").orEmpty()
        // r3 MUST 3: the card shows every file the bridge flags now, whole, and remembers the id the yes must send back.
        val flagged = if (why.isNotEmpty()) cardFor(call, context, JSONObject().put("scope", "project")) else ""
        return ApprovalPreview(
            ApprovalKind.COMMAND,
            "Godot · " + spec.name.removePrefix("godot_") + (if (why.isNotEmpty()) " — " + why.take(160) else ""),
            listOf(path, flagged).filter { it.isNotEmpty() }.joinToString("\n\n"),
            canAlwaysAllow = why.isEmpty(),
        )
    }

    /** The flagged-code card's body for THIS call; its approval id is kept for this call only. */
    protected suspend fun cardFor(call: ToolCall, context: ToolContext, request: JSONObject): String {
        GodotTools.takeShown(call)
        val (body, id) = GodotTools.flaggedCard(target, context, request)
        if (id != null) GodotTools.rememberShown(call, id)
        return body
    }

    /**
     * Puts the card's approval id in [params] when the person said yes to THIS call on the flagged-code card (MUST 1/3);
     * the refusal to return otherwise (a notification yes, MUST 2; a card that could not show the files, MUST 3).
     */
    protected suspend fun liftGuard(call: ToolCall, params: JSONObject): ToolOutcome? {
        val shown = GodotTools.takeShown(call)
        if (askedWhy(call).isEmpty()) return null
        if (yesFromNotification(call)) return seeCardOutcome()
        if (!yesOnFlaggedCard(call)) return null
        val id = shown ?: return noCardOutcome()
        // R5: a yes on the autoload card lets the engine start Godot with those exact autoload bytes; the bridge's own
        // guards still check what the command itself loads.
        if (id.startsWith(GodotTools.AUTOLOAD_ID)) target.approveAutoloads(id.removePrefix(GodotTools.AUTOLOAD_ID))
        else params.put("approved_id", id)
        return null
    }
}

class GodotProjectInfoTool(target: GodotTarget) : GodotTool(
    target, GodotTools.PROJECT_INFO,
    "Godot 4 project of this Outlaw project (folder godot/): name, main scene, open scene, renderer, files. Call it first. " +
        "Godot runs headless inside Outlaw (no editor UI): you build games through these godot_* tools.",
    """{"type":"object","properties":{"limit":{"type":"integer","description":"max files listed, default 300"}},"additionalProperties":false}""",
    ToolAccess.READ,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val (r, err) = send(context, "project_info", JSONObject().put("limit", a.optInt("limit", 300).coerceIn(1, 2_000)))
        if (err != null) return err
        val res = (r as GodotReply.Ok).result
        val n = res.optJSONArray("files")?.length() ?: 0
        return ToolOutcome(res.toString(), GodotTexts.current.fmt(GodotTexts.current.projectInfo, n.toString()))
    }
}

class GodotSceneTreeTool(target: GodotTarget) : GodotTool(
    target, GodotTools.SCENE_TREE,
    "The open Godot scene as a node list (path, type, depth, script, position). Node paths are relative to the root (\".\").",
    """{"type":"object","properties":{"limit":{"type":"integer"}},"additionalProperties":false}""",
    ToolAccess.READ,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val (r, err) = send(context, "scene_tree", JSONObject().put("limit", a.optInt("limit", 200).coerceIn(1, 1_000)))
        if (err != null) return err
        val res = (r as GodotReply.Ok).result
        val n = res.optJSONArray("nodes")?.length() ?: 0
        return ToolOutcome(res.toString(), GodotTexts.current.fmt(GodotTexts.current.sceneTree, n.toString()))
    }
}

/**
 * `godot_edit`: scene and node operations, all undoable (op undo/redo). Inside the project = WRITE (Auto runs it with
 * « Fait automatiquement »). A resource or scene the bridge flags, or the agent's own needs_approval, asks first.
 */
class GodotEditTool(target: GodotTarget) : GodotTool(
    target, GodotTools.EDIT,
    "Edit the Godot project. op: create_scene {path: res://x.tscn, root_type: Node2D|Node3D|Control…}, open_scene {path}, " +
        "save_scene {path?}, add_node {parent: \".\", type, name, properties} or {scene: res://enemy.tscn}, remove_node {node}, " +
        "set_property {node, property, value}, rename_node {node, name}, move_node {node, parent}, attach_script {node, path}, " +
        "import_gltf {from_handoff: model.glb} (a model Outlaw's Blender left in asset_handoff/) or {path}, set_main_scene {path}, " +
        "undo, redo. Values: numbers, strings, [x, y(, z)] for vectors, \"#rrggbb\" colours, \"Vector3(1, 2, 3)\", " +
        "{\"new\": \"BoxMesh\", \"properties\": {…}} to create a resource, \"res://…\" to load one. Save before godot_run/export.",
    """{"type":"object","properties":{"op":{"type":"string","enum":["create_scene","open_scene","save_scene","add_node","remove_node","set_property","rename_node","move_node","attach_script","import_gltf","set_main_scene","undo","redo"]},"path":{"type":"string"},"root_type":{"type":"string"},"root_name":{"type":"string"},"parent":{"type":"string"},"type":{"type":"string"},"name":{"type":"string"},"scene":{"type":"string"},"node":{"type":"string"},"property":{"type":"string"},"value":{},"properties":{"type":"object"},"from_handoff":{"type":"string"},"overwrite":{"type":"boolean"},"needs_approval":{"type":"string","description":"why this must go ahead although Godot asked for the person's OK"}},"required":["op"],"additionalProperties":false}""",
    ToolAccess.WRITE,
), CallAccess, AutoLine {
    override fun accessFor(call: ToolCall): ToolAccess {
        val a = args(call) ?: return ToolAccess.WRITE
        return if (a.optString("needs_approval").isNotBlank()) ToolAccess.DESTRUCTIVE else ToolAccess.WRITE
    }

    /** What an edit could need the person's OK for: its scene/resource paths and a network node type (r3 MUST 3). */
    private fun editRequest(a: JSONObject?): JSONObject {
        val paths = org.json.JSONArray()
        fun addRes(v: Any?) { if (v is String && v.startsWith("res://")) paths.put(v) }
        addRes(a?.optString("path")); addRes(a?.optString("scene")); addRes(a?.opt("value"))
        a?.optJSONObject("properties")?.let { o -> for (k in o.keys()) addRes(o.opt(k)) }
        val nodes = org.json.JSONArray()
        if (a?.optString("op") == "add_node" && a.optString("type").isNotEmpty()) nodes.put(a.optString("type"))
        return JSONObject().put("paths", paths).put("nodes", nodes)
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = args(call)
        val why = a?.optString("needs_approval").orEmpty().trim()
        return ApprovalPreview(
            ApprovalKind.FILE_EDIT,
            "Godot · " + a?.optString("op").orEmpty() + (if (why.isNotEmpty()) " — " + why.take(160) else ""),
            listOf(
                (a?.optString("path")?.takeIf { it.isNotEmpty() } ?: a?.optString("scene")?.takeIf { it.isNotEmpty() } ?: a?.optString("node")).orEmpty(),
                if (why.isNotEmpty()) cardFor(call, context, editRequest(a)) else "",
            ).filter { it.isNotEmpty() }.joinToString("\n\n"),
            canAlwaysAllow = why.isEmpty(),
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object with op")
        val op = a.optString("op")
        if (op !in OPS) return bad("unknown op $op")
        // Only the documented keys reach Godot: `approved` is never taken from the model, Outlaw adds it after the person's
        // yes (critic r1 MUST-2).
        val params = JSONObject()
        for (k in a.keys()) if (k in PARAM_KEYS) params.put(k, a.get(k))
        liftGuard(call, params)?.let { return it }
        if (op == "import_gltf" && a.optString("from_handoff").isNotEmpty()) {
            val name = File(a.optString("from_handoff")).name
            if (!(name.endsWith(".glb", true) || name.endsWith(".gltf", true))) return bad("from_handoff must be a .glb or .gltf file name")
            val src = File(File(context.hostWorkspace, com.jarves.mh.outlaw.engine.LocalEngine.HANDOFF_DIR), name)
            if (!src.isFile) return bad("no $name in ${com.jarves.mh.outlaw.engine.LocalEngine.HANDOFF_DIR}/")
            // Steer 5: a link there could point at the app's own files; the app copies only plain files, into plain folders.
            if (!GodotSafePaths.regularFileInside(context.hostWorkspace, src)) return bad("$name is a link, not a file: refused")
            val project = target.projectDir(context)
            val inDir = File(project, HANDOFF_IN_GODOT)
            val dst = File(inDir, name)
            if (!GodotSafePaths.ensureDir(project, inDir) || java.nio.file.Files.isSymbolicLink(dst.toPath())) return bad("godot/$HANDOFF_IN_GODOT is a link, not a folder: refused")
            src.copyTo(dst, overwrite = true)
            params.put("path", "res://$HANDOFF_IN_GODOT/$name")
        }
        val (r, err) = send(context, op, params)
        if (err != null) return err
        val res = (r as GodotReply.Ok).result
        val changed = when (op) {
            "create_scene", "save_scene", "set_main_scene", "import_gltf" -> listOfNotNull(
                res.optString("path").takeIf { it.isNotEmpty() } ?: res.optString("scene").takeIf { it.isNotEmpty() },
            ).map { GodotEngine.PROJECT_DIR + "/" + it.removePrefix("res://") }
            else -> emptyList()
        }
        return ToolOutcome(res.toString(), GodotTexts.current.fmt(GodotTexts.current.edited, op.replace('_', ' ')), changedPaths = changed)
    }

    companion object {
        val PARAM_KEYS = setOf("path", "root_type", "root_name", "parent", "type", "name", "scene", "node", "property", "value", "properties", "overwrite")
        val OPS = setOf("create_scene", "open_scene", "save_scene", "add_node", "remove_node", "set_property", "rename_node", "move_node", "attach_script", "import_gltf", "set_main_scene", "undo", "redo")
        /** Inside the Godot project: a res:// copy of what Blender handed over (excluded from exports). */
        const val HANDOFF_IN_GODOT = "asset_handoff"
    }
}

/**
 * `godot_write_script`: writes a text file of the Godot project (GDScript, shader, scene text…) and can attach it.
 * Access per call: WRITE inside res:// for a script the scan finds clean (Auto, « Fait automatiquement »); NETWORK when
 * the script uses processes/network/native/dynamic/editor APIs (asks; « Toujours » hidden); DESTRUCTIVE outside the
 * project or for project.godot (asks in every mode). The bridge's own folder is refused.
 */
class GodotWriteScriptTool(target: GodotTarget) : GodotTool(
    target, GodotTools.WRITE_SCRIPT,
    "Write a file of the Godot project: GDScript (.gd, Godot 4 syntax, tabs), .gdshader, .tscn/.tres text, .json, .cfg… " +
        "path is res://… inside the project. attach_to: a node path to attach the script to the open scene's node. " +
        "Returns parse: ok/error with the errors. Scripts using OS.execute, network classes, files outside the project, " +
        "native code, dynamic calls or @tool ask the person first: give needs_approval with the reason.",
    """{"type":"object","properties":{"path":{"type":"string"},"content":{"type":"string"},"attach_to":{"type":"string"},"needs_approval":{"type":"string"}},"required":["path","content"],"additionalProperties":false}""",
    ToolAccess.WRITE,
), CallAccess, AutoLine {
    override fun accessFor(call: ToolCall): ToolAccess {
        val a = args(call) ?: return ToolAccess.WRITE
        val path = a.optString("path")
        return when (GodotScriptRisk.where(path)) {
            GodotScriptRisk.Where.OUTSIDE, GodotScriptRisk.Where.SETTINGS -> ToolAccess.DESTRUCTIVE
            GodotScriptRisk.Where.PROTECTED -> ToolAccess.WRITE // refused in run()
            GodotScriptRisk.Where.INSIDE -> when {
                a.optString("needs_approval").isNotBlank() -> ToolAccess.DESTRUCTIVE
                GodotScriptRisk.scanned(path) && GodotScriptRisk.scan(a.optString("content")).isNotEmpty() -> ToolAccess.NETWORK
                else -> ToolAccess.WRITE
            }
        }
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = args(call)
        val path = a?.optString("path").orEmpty()
        val content = a?.optString("content").orEmpty()
        val kinds = GodotScriptRisk.scan(content)
        val access = accessFor(call)
        val why = a?.optString("needs_approval").orEmpty().trim()
        val t = GodotTexts.current
        val summary = buildString {
            append("Godot · ").append(path.removePrefix("res://"))
            if (why.isNotEmpty()) append(" — ").append(why.take(160))
            if (kinds.isNotEmpty()) append(" (").append(kinds.joinToString(", ") { t.kindName(it.name.lowercase()) }).append(")")
        }
        if (access == ToolAccess.WRITE) {
            // A plain write (Demander mode): the whole file as a new-file diff, so the card's before/after shows all of it.
            return ApprovalPreview(ApprovalKind.FILE_EDIT, summary, path, diffPreview = GodotTools.newFileDiff(path, GodotTools.visible(content)), canAlwaysAllow = true)
        }
        // Steer 2: what the person approves is what they can read — the WHOLE script on the card, or no card at all.
        val body = if (content.length > GodotTools.MAX_APPROVED_CHARS) t.tooLong
        // R4 (critic R3 SHOULD 1): invisible and bidi marks as \uXXXX, so the card reads as Godot will read the file.
        else path + "\n\n" + GodotTools.visible(content) + "\n# — " + t.fmt(t.cardEnd, (content.count { it == '\n' } + 1).toString(), content.length.toString())
        return ApprovalPreview(ApprovalKind.COMMAND, summary, body, canAlwaysAllow = false)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object with path and content")
        val path = a.optString("path")
        if (!a.has("content")) return bad("content is missing")
        if (GodotScriptRisk.where(path) == GodotScriptRisk.Where.PROTECTED) return bad("the bridge's own folder is off limits")
        if (accessFor(call) != ToolAccess.WRITE && a.optString("content").length > GodotTools.MAX_APPROVED_CHARS) {
            return ToolOutcome(
                "error: this file is ${a.optString("content").length} characters; a file that needs the person's approval must stay " +
                    "under ${GodotTools.MAX_APPROVED_CHARS} so they can read all of it on the card. Split it: keep only the part that " +
                    "needs approval in its own small script.",
                GodotTexts.current.tooLong, isError = true,
            )
        }
        if (accessFor(call) != ToolAccess.WRITE && yesFromNotification(call)) return seeCardOutcome()
        val params = JSONObject().put("path", path).put("content", a.optString("content"))
        if (a.optString("attach_to").isNotEmpty()) params.put("attach_to", a.optString("attach_to"))
        // r3 MUST 1: only the full-script card (any access but a plain WRITE) carries a yes for this exact content; a plain
        // write's card is a diff of a script the scan found clean, so the bridge scans it again itself.
        if (accessFor(call) != ToolAccess.WRITE && personSaidYes(call)) params.put("approved", true)
        val (r, err) = send(context, "write_file", params, GodotTools.WRITE_TIMEOUT_MS)
        if (err != null) return err
        val res = (r as GodotReply.Ok).result
        val t = GodotTexts.current
        val file = path.substringAfterLast('/')
        val changed = if (path.startsWith("res://")) listOf(GodotEngine.PROJECT_DIR + "/" + path.removePrefix("res://")) else emptyList()
        return if (res.optString("parse") == "error") ToolOutcome(
            res.toString() + "\nThe file was written but does not parse: fix it and write it again.",
            t.fmt(t.scriptError, file), isError = true, changedPaths = changed,
        ) else ToolOutcome(res.toString(), t.fmt(t.scriptWritten, file), changedPaths = changed)
    }
}

/** `godot_run`: a headless test run of a scene (real scripts and physics, fixed 60 fps) — prints and errors come back. */
class GodotRunTool(target: GodotTarget) : GodotTool(
    target, GodotTools.RUN,
    "Run a scene headless for a few seconds (default the open scene, else the main scene) and get its prints and errors. " +
        "Use it after each change: fix every error before exporting. No picture: use godot_screenshot for that. " +
        "If Godot answers needs_approval (the project holds code using processes/network/files…), call again with " +
        "needs_approval saying why in one sentence: Outlaw asks the person.",
    """{"type":"object","properties":{"path":{"type":"string"},"seconds":{"type":"number","description":"0.1–60, default 3"},"needs_approval":{"type":"string"}},"additionalProperties":false}""",
    ToolAccess.EXEC,
), CallAccess, AutoLine {
    override fun accessFor(call: ToolCall): ToolAccess = askedAccess(call)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = askedPreview(call, context)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val secs = a.optDouble("seconds", 3.0).let { if (it.isNaN()) 3.0 else it }.coerceIn(0.1, 60.0)
        val p = JSONObject().put("seconds", secs)
        if (a.optString("path").isNotEmpty()) p.put("path", a.optString("path"))
        liftGuard(call, p)?.let { return it }
        val (r, err) = send(context, "run_scene", p, ((secs + 70) * 1_000).toInt())
        if (err != null) return err
        val res = (r as GodotReply.Ok).result
        val n = res.optJSONArray("errors")?.length() ?: 0
        val t = GodotTexts.current
        return ToolOutcome(res.toString(), t.fmt(t.ran, String.format(java.util.Locale.ROOT, "%.0f", secs), n.toString()), isError = false)
    }
}

/** `godot_screenshot`: a small PNG of a scene, shown inline in the chat. Needs a display in Outlaw's Linux (Xvfb). */
class GodotScreenshotTool(target: GodotTarget) : GodotTool(
    target, GodotTools.SCREENSHOT,
    "A small picture of a scene after N frames (default the open scene; it is saved first). Shown to the person in the " +
        "chat. 3D scenes without a camera get one framing everything. If Godot answers no_renderer, tell the person to " +
        "use « Jouer » (godot_export web) instead.",
    """{"type":"object","properties":{"path":{"type":"string"},"size":{"type":"integer","description":"64–1024, default 480"},"frames":{"type":"integer"},"aspect":{"type":"string","enum":["16:9","9:16","1:1"]},"needs_approval":{"type":"string"}},"additionalProperties":false}""",
    ToolAccess.EXEC,
), CallAccess {
    override fun accessFor(call: ToolCall): ToolAccess = askedAccess(call)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview = askedPreview(call, context)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val p = JSONObject().put("size", a.optInt("size", 480).coerceIn(64, 1_024)).put("frames", a.optInt("frames", 6).coerceIn(1, 600))
            .put("aspect", a.optString("aspect", "16:9"))
        if (a.optString("path").isNotEmpty()) p.put("path", a.optString("path"))
        liftGuard(call, p)?.let { return it }
        val (r, err) = send(context, "screenshot", p, 100_000)
        val t = GodotTexts.current
        if (err != null) {
            if (r is GodotReply.Failed && r.error == "no_renderer") return ToolOutcome(err.content, t.noRenderer, isError = true)
            return err
        }
        val res = (r as GodotReply.Ok).result
        val bytes = try { Base64.getDecoder().decode(res.optString("png_base64")) } catch (_: IllegalArgumentException) { return bad("bad image") }
        if (bytes.size < 8 || bytes[1] != 'P'.code.toByte()) return bad("bad image")
        val dir = shotDir(context)
        if (!GodotSafePaths.ensureDir(context.hostWorkspace, dir)) return bad("${GodotTools.SHOT_DIR} is a link, not a folder: refused")
        val f = File(dir, "godot-" + System.currentTimeMillis() + ".png")
        f.writeBytes(bytes)
        dir.listFiles { x -> x.name.startsWith("godot-") && x.name.endsWith(".png") }?.sortedByDescending { it.name }
            ?.drop(GodotTools.KEEP_SHOTS)?.forEach { it.delete() }
        res.remove("png_base64")
        val w = res.optInt("width"); val h = res.optInt("height")
        val rel = GodotTools.SHOT_DIR + "/" + f.name
        // The summary ends with the project-relative PNG: the chat shows it inline under the answer (ChatMediaB2).
        return ToolOutcome(res.put("image", rel).toString(), t.fmt(t.shot, w.toString(), h.toString()) + GodotTools.PATH_SEP + rel, imagePaths = listOf(f.absolutePath))
    }
}

/**
 * `godot_export`: « web » = the in-app « Jouer » preview (single-threaded build, runs in Outlaw's WebView); « android » =
 * an installable APK signed by Outlaw. target « local » (on the phone) or « cloud » (a cloud workspace: offered only
 * when one is connected, F2).
 */
class GodotExportTool(private val exporters: Map<String, GodotExporter>) : Tool, CallAccess {
    /** F2 (audit C #27): « cloud » is offered to the agent only when a cloud workspace is really connected. */
    private val cloudOffered = (exporters["cloud"] as? CloudGodotExporter)?.connected == true

    override val spec = ToolSpec(
        GodotTools.EXPORT,
        "Export the Godot project. platform web: a playable preview the person opens with « Jouer » in the chat " +
            "(first time downloads a 10 MB template). platform android: an installable APK, signed by Outlaw (first time " +
            "downloads a 105 MB template; needs ~800 MB free RAM for ~15 s). " +
            (if (cloudOffered) "target local (default) or cloud. " else "It runs on the phone. ") +
            "Run godot_run first and fix errors; a main scene must be set.",
        if (cloudOffered) {
            """{"type":"object","properties":{"platform":{"type":"string","enum":["web","android"]},"target":{"type":"string","enum":["local","cloud"]},"debug":{"type":"boolean"},"needs_approval":{"type":"string"}},"required":["platform"],"additionalProperties":false}"""
        } else {
            """{"type":"object","properties":{"platform":{"type":"string","enum":["web","android"]},"debug":{"type":"boolean"},"needs_approval":{"type":"string"}},"required":["platform"],"additionalProperties":false}"""
        },
        ToolAccess.EXEC,
    )

    private fun why(call: ToolCall): String =
        runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }).optString("needs_approval") }.getOrDefault("").trim()

    /** The connected cloud exporter when this call asks for target cloud, else null. */
    private fun cloudFor(call: ToolCall): CloudGodotExporter? {
        val target = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }).optString("target") }.getOrDefault("")
        return (exporters["cloud"] as? CloudGodotExporter)?.takeIf { target == "cloud" && it.connected }
    }

    /** Steer 7: the plan each cloud card showed, by exact call (id + arguments): the run sends that plan, nothing else. */
    private val shownPlans = java.util.concurrent.ConcurrentHashMap<String, GodotCloud.Plan>()
    private fun key(call: ToolCall) = call.id + "\u0000" + call.argumentsJson

    override fun accessFor(call: ToolCall): ToolAccess = when {
        cloudFor(call) != null -> ToolAccess.NETWORK   // the project leaves the phone: always the person's yes, never Auto
        why(call).isNotEmpty() -> ToolAccess.DESTRUCTIVE
        else -> ToolAccess.EXEC
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val w = why(call)
        val t = GodotTexts.current
        cloudFor(call)?.let { cloud ->
            val plan = withContext(Dispatchers.IO) { cloud.plan(context) }
                ?: return ApprovalPreview(ApprovalKind.NETWORK, t.cloudNotConnected, "cloud", canAlwaysAllow = false)
            // Bounded: a card the person refused never reaches run(), so its plan would otherwise stay (R2 NIT).
            while (shownPlans.size >= 32) shownPlans.keys.firstOrNull()?.let { shownPlans.remove(it) } ?: break
            shownPlans[key(call)] = plan
            val mb = String.format(java.util.Locale.ROOT, "%.1f", plan.bytes / 1_000_000.0)
            val body = "godot/ → cloud\n" + (if (plan.excluded.isNotEmpty()) "− " + plan.excluded.take(20).joinToString(", ") else "")
            return ApprovalPreview(
                ApprovalKind.NETWORK,
                t.fmt(t.cloudCard, plan.files.toString(), mb) + (if (w.isNotEmpty()) " — " + w.take(160) else ""),
                body, canAlwaysAllow = false,
            )
        }
        val local = exporters["local"] as? LocalGodotExporter
        GodotTools.takeShown(call)
        val flagged = if (w.isEmpty() || local == null) "" else {
            // r3 MUST 3: every file the bridge flags now, whole; the yes sends back that card's id.
            val (body, id) = GodotTools.flaggedCard(local.target, context, JSONObject().put("scope", "project"))
            if (id != null) GodotTools.rememberShown(call, id)
            body
        }
        return ApprovalPreview(
            ApprovalKind.COMMAND, "Godot · export" + (if (w.isNotEmpty()) " — " + w.take(160) else ""),
            listOf(call.argumentsJson.take(300), flagged).filter { it.isNotEmpty() }.joinToString("\n\n"), canAlwaysAllow = w.isEmpty(),
        )
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = try { JSONObject(call.argumentsJson.ifBlank { "{}" }) } catch (_: JSONException) {
            return ToolOutcome("error: arguments must be a JSON object", GodotTexts.current.exportFailed, isError = true)
        }
        val platform = GodotPlatform.entries.firstOrNull { it.wire == a.optString("platform") }
            ?: return ToolOutcome("error: platform must be web or android", GodotTexts.current.exportFailed, isError = true)
        val ex = exporters[a.optString("target", "local")] ?: exporters.getValue("local")
        val t = GodotTexts.current
        val cloud = cloudFor(call)
        var approvedId: String? = null
        if (cloud == null) {
            val shown = GodotTools.takeShown(call)
            if (why(call).isNotEmpty() && yesFromNotification(call)) return seeCardOutcome()
            if (yesOnFlaggedCard(call)) approvedId = shown ?: return noCardOutcome()
            // R6 (critic R5 SHOULD): the export card showed the autoload card (Godot not started yet); its yes lets the
            // engine start with those exact autoload bytes, as on the run/edit cards. It is not a bridge approval id.
            if (approvedId != null && approvedId.startsWith(GodotTools.AUTOLOAD_ID)) {
                (exporters["local"] as? LocalGodotExporter)?.target?.approveAutoloads(approvedId.removePrefix(GodotTools.AUTOLOAD_ID))
                approvedId = null
            }
        }
        val result = if (cloud != null) {
            // Only after the person's own yes on a card that showed the plan for THIS call; the plan sent is that one.
            val shown = shownPlans.remove(key(call))
            if (!personSaidYes(call) || shown == null) return ToolOutcome(
                "error: sending the project to the cloud needs the person's yes on the card that shows what leaves the phone; nothing was sent.",
                t.exportFailed, isError = true,
            )
            cloud.export(platform, context, a.optBoolean("debug", false), shown)
        } else ex.export(platform, context, a.optBoolean("debug", false), approvedId = approvedId)
        return when (val r = result) {
            is GodotExportResult.Unavailable -> ToolOutcome(r.content, r.summary, isError = true)
            is GodotExportResult.Failed -> ToolOutcome(r.content, r.summary, isError = true)
            is GodotExportResult.NeedsApproval -> ToolOutcome(
                "error: needs_approval (${r.kinds.joinToString()}): ${r.message}\nIf the export is really wanted, call godot_export " +
                    "again with needs_approval saying why in one sentence: Outlaw asks the person.",
                t.fmt(t.needsApproval, r.kinds.joinToString(", ") { t.kindName(it) }), isError = true,
            )
            is GodotExportResult.Done -> {
                val mb = String.format(java.util.Locale.ROOT, "%.1f", r.bytes / 1_000_000.0)
                val rel = r.file.relativeToOrNull(context.hostWorkspace)?.path ?: r.file.name
                val o = JSONObject().put("platform", platform.wire).put("file", rel).put("bytes", r.bytes).put("seconds", r.seconds)
                    .put("signed_by_sha256", r.signedBy).put("warnings", org.json.JSONArray(r.warnings.take(10)))
                val note = if (platform == GodotPlatform.WEB) "\nThe person can now tap « Jouer » on this card to play it in Outlaw."
                else "\nThe person can install it from Fichiers (Android asks once to allow installs from Outlaw)."
                // The summary ends with the file: the chat shows it as a card (« Jouer » for the web build, open = install for the APK).
                ToolOutcome(o.toString() + note, t.fmt(if (platform == GodotPlatform.WEB) t.exportedWeb else t.exportedApk, mb) + GodotTools.PATH_SEP + rel, changedPaths = listOf(rel))
            }
        }
    }
}
