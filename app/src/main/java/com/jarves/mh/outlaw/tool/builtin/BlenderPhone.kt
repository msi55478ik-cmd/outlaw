package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.CallAccess
import com.jarves.mh.outlaw.tool.ClearedPerCall
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * 2.2 « Blender sur ce téléphone » (Guest 2026-10-26 11:32Z): the real Blender running on the same phone (Blender lite,
 * 5.3 alpha) with our add-on `outlaw_bridge.py`, which listens on 127.0.0.1 only and wants the 6-digit pairing code
 * shown in its N panel « Outlaw ». Outlaw talks to it with one JSON line per request over a plain loopback socket (no
 * HTTP, so Android's cleartext policy does not apply; Outlaw itself sends nothing off the phone). OFF by default.
 *
 * The code is a secret: it lives in the Coffre ([McpSecrets], slot [CODE_SLOT]), never in the settings file, a log, a
 * tool output or a [toString].
 */
object BlenderPhone {
    const val ID = "blender_phone"
    /** S7: the switch id (BuiltinMcpSettings « off » list) for every blender_* tool. */
    const val TOOLS_ID = "blender_tools"
    /** What the approval notification shows of a request at most (ApprovalNotices.DETAIL_CHARS); a Blender script that asks never runs on that yes. */
    const val NOTIFICATION_PREVIEW_CHARS = 600
    const val DEFAULT_PORT = 9876
    const val CODE_SLOT = "blender.phone.code"
    const val PROTOCOL = 1

    /** Loopback only, by address (no DNS, no "localhost" lookup that a hosts file could bend). */
    val LOOPBACK: InetAddress = InetAddress.getByAddress("localhost", byteArrayOf(127, 0, 0, 1))

    fun validPort(port: Int): Boolean = port in 1024..65535

    fun validCode(code: String?): Boolean = code != null && code.length == 6 && code.all { it in '0'..'9' }

    /** What the bridge accepts as a token: the person's 6-digit code, or Outlaw's own random token for its Blender (letters and digits, 6–128). */
    fun validToken(token: String?): Boolean = token != null && token.length in 6..128 && token.all { it in '0'..'9' || it in 'a'..'z' || it in 'A'..'Z' }

    /** What the person typed (« 123 456 », pasted with invisible marks) → the 6 digits, or what there is of them. */
    fun cleanCode(raw: String): String = raw.filter { it in '0'..'9' }.take(6)

    const val SCENE_INFO = "blender_scene_info"
    const val EXEC = "blender_exec"
    const val RENDER = "blender_render_preview"
    const val SAVE = "blender_save"
    const val RESUME = "blender_resume"
    const val EXPORT = "blender_export_gltf"
    val TOOL_NAMES = setOf(SCENE_INFO, EXEC, RENDER, SAVE, RESUME, EXPORT)

    /** Tools whose card says « Fait automatiquement » when Auto ran them without a card. */
    val AUTO_LINE_TOOLS = setOf(EXEC, SAVE, RESUME, EXPORT)

    /** The project folder renders go to (the chat shows them inline; files, memory and connectors see them); the newest [KEEP_RENDERS] are kept. */
    const val RENDER_DIR = "blender/renders"
    const val KEEP_RENDERS = 12

    /** N5: 15 s longer than the add-on's own RENDER_TIMEOUT (180 s), so its « too long » message arrives first. */
    const val RENDER_CLIENT_TIMEOUT_MS = 195_000

    /** A script that needs the person's yes stays under this, so the card shows all of what they approve (M3). */
    const val MAX_APPROVED_CHARS = 12_000

    /** The project folder a glTF export lands in: the shared hand-off to Godot and the 3D view ([com.jarves.mh.outlaw.engine.LocalEngine.HANDOFF_DIR]). */
    const val HANDOFF_DIR = com.jarves.mh.outlaw.engine.LocalEngine.HANDOFF_DIR

    /** The agent tools, when switched on with a code saved. The code is read at each call (a new code applies at once). */
    fun tools(s: BuiltinMcpSettings): List<Tool> = tools(s, null)

    /**
     * The Blender tools for every agent: on the Blender app when the person switched it on with a code (their explicit
     * choice), else on Outlaw's own Blender when Outlaw's Linux is there ([engine]; it says « install me » until installed).
     */
    fun tools(s: BuiltinMcpSettings, engine: BlenderTarget?): List<Tool> = when {
        s.blenderPhoneOn() && validCode(s.blenderPhoneCode()) ->
            tools(PhoneAppTarget { BlenderPhoneClient(s.blenderPhonePort(), { s.blenderPhoneCode() }) })
        engine != null -> tools(engine)
        else -> emptyList()
    }

    /** The six tools on one target: Outlaw's own Blender ([BlenderEngine]) or the Blender app ([PhoneAppTarget]). */
    fun tools(target: BlenderTarget): List<Tool> = listOf(
        BlenderSceneInfoTool(target), BlenderExecTool(target), BlenderRenderTool(target), BlenderSaveTool(target), BlenderResumeTool(target),
        BlenderExportTool(target),
    )
}

/** The words the engine writes for these tools (French defaults; [com.jarves.mh.ui.OutlawEngineWiring] sets [current] per locale). */
data class BlenderTexts(
    val autoDone: String = "Fait automatiquement",
    val notFound: String = "Blender introuvable\u00A0: ouvre Blender et touche Démarrer dans le panneau Outlaw",
    val badCode: String = "Code Blender faux\u00A0: recopie le code du panneau Outlaw dans Réglages",
    val noAnswer: String = "Blender ne répond pas\u00A0: garde-le à l’écran (écran partagé)",
    val dropped: String = "Blender s’est fermé\u00A0: rouvre-le, je reprends",
    val noCode: String = "Blender\u00A0: code à saisir dans Réglages",
    val sceneInfo: String = "Scène Blender · %1${'$'}d objets",
    val script: String = "Script Blender · %1${'$'}s s",
    val scriptFailed: String = "Script Blender\u00A0: %1${'$'}s",
    val needsApproval: String = "Script Blender\u00A0: ton accord est nécessaire",
    val saved: String = "Enregistré\u00A0: %1${'$'}s",
    val resumed: String = "Scène reprise depuis la dernière sauvegarde",
    val noAutosave: String = "Aucune sauvegarde à reprendre",
    val failed: String = "Blender\u00A0: %1${'$'}s",
    val exported: String = "Export glTF\u00A0: %1${'$'}s",
    val notInstalled: String = "Blender n’est pas installé\u00A0: Réglages › Connecteurs › Blender",
    val startFailed: String = "Blender n’a pas pu démarrer",
    val noLinux: String = "Blender a besoin de l’environnement Linux d’Outlaw",
    val restarted: String = "Blender relancé depuis la dernière sauvegarde",
    /** Last line of the approval card: the card holds the whole script (round-1 critic M3). */
    val cardEnd: String = "fin du script · %1${'$'}d lignes · %2${'$'}d caractères",
    /** Card title: the script's length is in the title, so a notification that shows only the start still says it. */
    val cardTitle: String = "Script Blender · %1${'$'}d lignes",
    val tooLong: String = "Script Blender trop long pour être relu\u00A0: découpe-le",
    val seeCard: String = "Script long\u00A0: approuve-le sur la carte dans Outlaw",
) {
    fun fmt(pattern: String, vararg args: Any?): String = runCatching { String.format(java.util.Locale.getDefault(), pattern, *args) }.getOrDefault(pattern)

    companion object {
        @Volatile var current: BlenderTexts = BlenderTexts()
    }
}

/** One answer from the bridge, or why there is none. Never carries the code. */
sealed interface BlenderReply {
    data class Ok(val result: JSONObject) : BlenderReply
    /** The bridge answered `ok: false` (an exception in Blender, an unknown command, a busy bridge…). */
    data class Failed(val error: String, val message: String, val type: String?) : BlenderReply
    /** Wrong pairing code: the bridge refused and closed the connection. */
    data object BadCode : BlenderReply
    /** Nothing listens on the port: Blender is closed (or crashed) or the bridge is stopped. */
    data object NotFound : BlenderReply
    /** Connected, but no answer in time: Android paused Blender in the background, or Blender is busy. */
    data object NoAnswer : BlenderReply
    /** The connection closed mid-request: Blender went away (a crash, the app closed). */
    data object Dropped : BlenderReply
    /** No valid code saved. */
    data object NoCode : BlenderReply
    /** The target could not give a Blender to call (not installed, could not start); its own words. */
    data class NotReady(val content: String, val summary: String) : BlenderReply
}

/** What « Tester » shows. */
sealed interface BlenderPhoneStatus {
    data object NoCode : BlenderPhoneStatus
    data object NotFound : BlenderPhoneStatus
    data object BadCode : BlenderPhoneStatus
    data object Paused : BlenderPhoneStatus
    data class Connected(val blender: String, val addon: String) : BlenderPhoneStatus
    data object OldAddon : BlenderPhoneStatus
    data class Error(val message: String) : BlenderPhoneStatus
}

/**
 * The loopback client: one short connection per request (survives Blender restarts, no stale socket), the code read
 * from [code] at each call. Blocking: call it off the main thread ([callIo]).
 */
class BlenderPhoneClient(
    val port: Int,
    private val code: () -> String?,
    private val connectTimeoutMs: Int = 2_000,
    private val maxReplyBytes: Int = MAX_REPLY_BYTES,
    /** Opaque tag of the Blender instance this client talks to (an engine's own launch); never printed. */
    val instance: Any? = null,
) {
    companion object {
        /** A 1024 px PNG capped at 3 MB by the add-on is ~4 MB in base64. */
        const val MAX_REPLY_BYTES = 6 * 1024 * 1024
    }

    override fun toString(): String = "BlenderPhoneClient(127.0.0.1:$port)"

    fun call(cmd: String, params: JSONObject = JSONObject(), timeoutMs: Int = 30_000): BlenderReply {
        val token = code()?.takeIf(BlenderPhone::validToken) ?: return BlenderReply.NoCode
        if (!BlenderPhone.validPort(port)) return BlenderReply.NotFound
        val socket = Socket()
        try {
            try {
                socket.connect(InetSocketAddress(BlenderPhone.LOOPBACK, port), connectTimeoutMs)
            } catch (e: ConnectException) {
                return BlenderReply.NotFound
            } catch (e: SocketTimeoutException) {
                return BlenderReply.NotFound
            } catch (e: IOException) {
                return BlenderReply.NotFound
            }
            socket.soTimeout = timeoutMs.coerceAtLeast(1_000)
            // S5: one deadline for the whole answer (soTimeout alone is per read: a slow trickle would hold forever)
            val deadline = System.nanoTime() + timeoutMs.coerceAtLeast(1_000) * 1_000_000L
            val line = JSONObject().put("id", 1).put("token", token).put("cmd", cmd).put("params", params).toString() + "\n"
            try {
                socket.getOutputStream().apply { write(line.toByteArray(Charsets.UTF_8)); flush() }
            } catch (e: IOException) {
                return BlenderReply.Dropped
            }
            val raw = try {
                readLine(socket, deadline) ?: return BlenderReply.Dropped
            } catch (e: SocketTimeoutException) {
                return BlenderReply.NoAnswer
            } catch (e: IOException) {
                return BlenderReply.Dropped
            }
            val o = runCatching { JSONObject(raw) }.getOrNull() ?: return BlenderReply.Failed("bad_reply", "unreadable answer", null)
            if (o.optBoolean("ok", false)) return BlenderReply.Ok(o.optJSONObject("result") ?: JSONObject())
            return when (val err = o.optString("error")) {
                "bad_token" -> BlenderReply.BadCode
                "timeout" -> BlenderReply.NoAnswer
                else -> BlenderReply.Failed(err.ifBlank { "error" }, o.optString("message"), o.optString("type").ifBlank { null })
            }
        } finally {
            runCatching { socket.close() }
        }
    }

    suspend fun callIo(cmd: String, params: JSONObject = JSONObject(), timeoutMs: Int = 30_000): BlenderReply =
        withContext(Dispatchers.IO) { call(cmd, params, timeoutMs) }

    /** « Tester »: introuvable / code faux / en pause / connecté · version. */
    fun test(timeoutMs: Int = 5_000): BlenderPhoneStatus = when (val r = call("ping", JSONObject(), timeoutMs)) {
        is BlenderReply.Ok -> {
            val protocol = r.result.optInt("protocol", 0)
            if (protocol < BlenderPhone.PROTOCOL) BlenderPhoneStatus.OldAddon
            else BlenderPhoneStatus.Connected(r.result.optString("blender").ifBlank { "?" }, r.result.optString("addon"))
        }
        BlenderReply.NoCode -> BlenderPhoneStatus.NoCode
        BlenderReply.NotFound -> BlenderPhoneStatus.NotFound
        BlenderReply.BadCode -> BlenderPhoneStatus.BadCode
        BlenderReply.NoAnswer, BlenderReply.Dropped -> BlenderPhoneStatus.Paused
        is BlenderReply.Failed -> if (r.error == "unknown_cmd") BlenderPhoneStatus.OldAddon else BlenderPhoneStatus.Error(r.message.take(200))
        is BlenderReply.NotReady -> BlenderPhoneStatus.Error(r.summary)
    }

    /** One reply line, capped at [maxReplyBytes]; null when the peer closed before the newline. */
    private fun readLine(socket: Socket, deadline: Long): String? {
        val input = socket.getInputStream()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val left = (deadline - System.nanoTime()) / 1_000_000L
            if (left <= 0) throw SocketTimeoutException("no full answer in time")
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val n = input.read(buf)
            if (n < 0) return null
            val nl = (0 until n).firstOrNull { buf[it] == '\n'.code.toByte() }
            if (nl != null) {
                out.write(buf, 0, nl)
                return out.toString(Charsets.UTF_8.name())
            }
            out.write(buf, 0, n)
            if (out.size() > maxReplyBytes) throw IOException("reply over $maxReplyBytes bytes")
        }
    }
}

/**
 * The real gate for `blender_exec` (round-1 critic M1): an ALLOWLIST read of the script before it runs.
 * A script stays EXEC (Auto runs it with a « Fait automatiquement » line) only when it is plain Blender work:
 * - every import is one of [ALLOWED_MODULES] (bpy, bmesh, mathutils, math, random and a few pure helpers);
 * - no `__` anywhere, no non-ASCII character outside strings and comments (Python folds fullwidth letters to ASCII);
 * - none of the [DENIED_WORDS] (os, sys, gc, threads, open/eval/exec/getattr…, a bare `type` (not `obj.type`, not `type=`), deferred code such as bpy.app.timers,
 *   handlers or driver expressions, `.load(` readers, private `._` attributes, and every property named like a place
 *   on disk — the bpy calls that read or write files at C level, which no Python audit hook sees);
 * - `ops` only as `bpy.ops.<category>.<operator>` with the idname on [OPS_VETTED], or `bmesh.ops.<operator>`;
 * - no invisible or bidi mark anywhere (the card shows them as `\u202E` escapes).
 * The scan reads an NFKC-normalised copy cleaned of invisible marks (Python folds the same letters when it reads the
 * code); Blender receives the code exactly as written.
 * Anything else is NETWORK: it asks the person in every mode (ToolGate), with the whole script on the card.
 * The add-on's audit hook is only a guard against accidents (a script can switch it off); this scan plus the card is
 * the gate. Blender runs with Outlaw's own rights inside Outlaw's Linux: it can read what Outlaw can read.
 */
object BlenderScriptRisk {
    enum class Kind { NETWORK, PROCESS, NATIVE, DYNAMIC, IMPORT, OBFUSCATED, DEFERRED, FILE }

    /** Top-level modules a script may import and still run in Auto. Pure computation; no file, process or network access. */
    val ALLOWED_MODULES = setOf("bpy", "bmesh", "mathutils", "math", "random", "colorsys", "itertools")

    private val NETWORK_MODULES = setOf(
        "socket", "ssl", "urllib", "urllib2", "urllib3", "http", "requests", "httpx", "aiohttp", "ftplib", "smtplib", "poplib",
        "imaplib", "telnetlib", "xmlrpc", "websocket", "websockets", "asyncio", "webbrowser", "socketserver", "select", "selectors",
    )
    private val PROCESS_MODULES = setOf("subprocess", "multiprocessing", "pty", "signal", "os", "posix", "_posixsubprocess", "threading", "_thread", "concurrent")
    private val NATIVE_MODULES = setOf("ctypes", "cffi", "_ctypes", "mmap")

    private val DENIED_WORDS: List<Pair<Regex, Kind>> = listOf(
        Regex("""\b(?:os|posix|sys|gc|threading|_thread|atexit|signal|inspect|importlib|builtins)\b""") to Kind.PROCESS,
        Regex("""\b(?:open|eval|exec|compile|execfile|getattr|setattr|delattr|globals|locals|vars|input|breakpoint|memoryview|marshal|pickle)\b""") to Kind.DYNAMIC,
        Regex("""\b(?:timers|handlers|msgbus|driver_namespace|draw_handler_add|as_module|use_module|run_script|register_class|utils|expression|driver_add)\b""") to Kind.DEFERRED,
        // Round-2 M1: a private attribute (`bpy.ops._op_call` names the operator inside a string).
        Regex("""\.\s*_""") to Kind.DYNAMIC,
        // Round-2 M2: `bpy.data.texts/images/fonts/sounds/movieclips.load(<path>)` reads any file by a positional path.
        Regex("""\bload\w*\b""") to Kind.FILE,
        // Round-2 M2: every property NAMED like a place on disk (cache_directory, base_path, file_slots[].path, use_disk_cache…).
        Regex("""\b\w*(?:path|_dir|directory|_file|filename|folder|disk_cache)\b""") to Kind.FILE,
        Regex("""\bbpy\s*\.\s*ops\s*\.\s*(?:wm|script|text|preferences|extensions|file|export\w*|import\w*|image|sound|ed\s*\.\s*undo_history)\b""") to Kind.FILE,
        Regex("""\b(?:filepath\w*|filename|directory|save|save_render|save_as|save_as_mainfile|save_mainfile|write_still|libraries|unpack\w*|pack_all|url_open|reload)\b""") to Kind.FILE,
        Regex("""\b(?:tb_frame|gi_frame|cr_frame|ag_frame|f_back|f_globals|f_locals|f_builtins)\b""") to Kind.DYNAMIC,
        // Round-4 MUST 1: a bare `type` (a call, or the builtin handed on as a value) reaches the operator wrapper's own class,
        // which takes the category and the name as strings. An attribute (`obj.type`) and a keyword (`type='SUN'`) stay plain.
        Regex("""(?<![.\w])type\b(?!\s*=(?!=))""") to Kind.DYNAMIC,
    )

    private val INVISIBLE = Regex("[\u00AD\u200B-\u200F\u202A-\u202E\u2060-\u2064\u2066-\u2069\uFEFF]")

    fun scan(code: String): Set<Kind> {
        val normal = java.text.Normalizer.normalize(code.replace(INVISIBLE, ""), java.text.Normalizer.Form.NFKC)
        val split = split(normal)
        val kinds = LinkedHashSet<Kind>()
        // `__` anywhere (strings included: a dunder name has no business in a modelling script) and non-ASCII code.
        if (normal.contains("__")) kinds += Kind.OBFUSCATED
        if (split.code.any { it.code > 0x7E || (it.code < 0x20 && it != '\n' && it != '\t' && it != '\r' && it != '\u000C') }) kinds += Kind.OBFUSCATED
        // Round-2 S2: an invisible or bidi mark anywhere (strings included) makes the card misleading: it always asks.
        if (INVISIBLE.containsMatchIn(code)) kinds += Kind.OBFUSCATED
        imports(split.code).forEach { kinds += it }
        DENIED_WORDS.forEach { (re, kind) -> if (re.containsMatchIn(split.code)) kinds += kind }
        if (!opsAllowed(split.code)) kinds += Kind.FILE
        return kinds
    }

    /**
     * Round-2 M1: `ops` is plain work only spelled out in full, `bpy.ops.<category>.<operator>`, with the idname on
     * [OPS_VETTED] (idname by idname). An alias (`o = bpy.ops`, `from bpy import ops`, `import bpy.ops as o`), `ops` handed on as a
     * value, or any other category (text, script, wm, file, render, image, export…) asks.
     */
    private fun opsAllowed(code: String): Boolean = Regex("""\bops\b""").findAll(code).all { m ->
        val before = code.substring(0, m.range.first)
        val after = code.substring(m.range.last + 1)
        // bmesh.ops.<op> works on an in-memory BMesh only: any operator, spelled out in full
        if (Regex("""\bbmesh\s*\.\s*$""").containsMatchIn(before)) return@all Regex("""^\s*\.\s*[A-Za-z]\w*""").containsMatchIn(after)
        if (!Regex("""\bbpy\s*\.\s*$""").containsMatchIn(before)) return@all false
        val op = Regex("""^\s*\.\s*([A-Za-z]\w*)\s*\.\s*([A-Za-z]\w*)""").find(after) ?: return@all false
        "${op.groupValues[1]}.${op.groupValues[2]}" in OPS_VETTED
    }

    /**
     * Round-3 MUST 2: the operators a script may call in Auto, one by one: Blender's own C operators that only change the
     * scene in memory (each probed on Blender 5.2.3 LTS: no Python class, so no add-on can register or replace it). The bridge
     * keeps a copy (`_OPS_VETTED`, checked equal by test_outlaw_bridge_guard.py) and checks every operator call of an
     * unapproved script against it at call time.
     *
     * Probe: app/src/test/python/blender_operator_probe.py, run inside Blender (last run: Blender 5.2.3 LTS, 143/143,
     * 2026-10-26). Not yet run on Blender 5.3 alpha (Guest's phone): re-run it on a new Blender before trusting the list.
     */
    val OPS_VETTED: Set<String> = listOf(
        "object" to "select_all select_by_type delete duplicate duplicate_move join parent_set parent_clear origin_set shade_smooth shade_flat modifier_add modifier_apply modifier_remove mode_set editmode_toggle transform_apply location_clear rotation_clear scale_clear convert camera_add light_add empty_add text_add armature_add material_slot_add material_slot_remove constraint_add make_single_user hide_view_set hide_view_clear metaball_add collection_instance_add",
        "mesh" to "primitive_cube_add primitive_uv_sphere_add primitive_ico_sphere_add primitive_cylinder_add primitive_cone_add primitive_plane_add primitive_circle_add primitive_grid_add primitive_monkey_add select_all select_mode select_random select_more select_less extrude_region_move extrude_region_shrink_fatten extrude_context_move inset bevel subdivide delete dissolve_verts dissolve_edges dissolve_faces merge remove_doubles normals_make_consistent flip_normals fill fill_grid bridge_edge_loops separate spin screw duplicate duplicate_move mark_seam mark_sharp faces_shade_smooth faces_shade_flat poke quads_convert_to_tris tris_convert_to_quads edge_face_add symmetrize decimate unsubdivide vertices_smooth beautify_fill wireframe offset_edge_loops",
        "transform" to "translate rotate resize mirror shear transform edge_slide vert_slide tosphere push_pull shrink_fatten",
        "material" to "new",
        "curve" to "primitive_bezier_curve_add primitive_bezier_circle_add primitive_nurbs_path_add primitive_nurbs_curve_add primitive_nurbs_circle_add extrude subdivide select_all handle_type_set spline_type_set cyclic_toggle vertex_add",
        "uv" to "smart_project unwrap cube_project cylinder_project sphere_project reset select_all seams_from_islands pack_islands average_islands_scale",
        "anim" to "keyframe_insert keyframe_delete keyframe_insert_by_name change_frame",
        "armature" to "bone_primitive_add extrude extrude_move select_all subdivide",
        "pose" to "select_all transforms_clear rot_clear loc_clear scale_clear",
        "scene" to "new",
        "world" to "new",
        "collection" to "create",
        "surface" to "primitive_nurbs_surface_sphere_add primitive_nurbs_surface_cylinder_add primitive_nurbs_surface_torus_add primitive_nurbs_surface_surface_add",
        "view3d" to "snap_cursor_to_center snap_cursor_to_selected snap_selected_to_cursor",
    ).flatMap { (cat, names) -> names.split(' ').map { "$cat.$it" } }.toSet()

    /** Round-2 S2: the card shows invisible and bidi marks as escapes (`\u202E`), never as what they would do to the text. */
    fun visible(code: String): String = code.replace(INVISIBLE) { m -> "\\u%04X".format(m.value[0].code) }

    /** One kind per import that is not allowed: NETWORK / PROCESS / NATIVE for known modules, IMPORT for anything else. */
    private fun imports(code: String): Set<Kind> {
        val out = LinkedHashSet<Kind>()
        fun judge(module: String) {
            val top = module.trim().substringBefore('.')
            if (module.trim().startsWith(".") || top.isEmpty()) { out += Kind.IMPORT; return }
            if (top in ALLOWED_MODULES) return
            out += when (top) {
                in NETWORK_MODULES -> Kind.NETWORK
                in PROCESS_MODULES -> Kind.PROCESS
                in NATIVE_MODULES -> Kind.NATIVE
                else -> Kind.IMPORT
            }
        }
        // Logical lines: a backslash continuation and a newline inside brackets do not end a statement.
        val statements = logicalStatements(code)
        for (st in statements) {
            val s = st.trim()
            val from = Regex("""^from\s+(\S+)\s+import\b""").find(s)
            if (from != null) { judge(from.groupValues[1]); continue }
            if (Regex("""^from\b""").containsMatchIn(s)) { out += Kind.IMPORT; continue }
            val imp = Regex("""^import\b(.*)$""", RegexOption.DOT_MATCHES_ALL).find(s)
            if (imp != null) {
                val names = imp.groupValues[1].split(',').map { it.trim().replace(Regex("""\s+as\s+\w+$"""), "").trim() }
                if (names.isEmpty() || names.any { it.isEmpty() }) out += Kind.IMPORT
                names.filter { it.isNotEmpty() }.forEach { judge(it) }
                continue
            }
            // `import` anywhere else (after a colon on one line, inside an expression…): never Auto.
            if (Regex("""\bimport\b""").containsMatchIn(s)) out += Kind.IMPORT
        }
        return out
    }

    /** Splits [code] (strings already blanked) into statements at newlines outside brackets and at `;`. */
    private fun logicalStatements(code: String): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        var depth = 0
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            when {
                ch == '\\' && i + 1 < code.length && code[i + 1] == '\n' -> { cur.append(' '); i++ }
                ch == '(' || ch == '[' || ch == '{' -> { depth++; cur.append(ch) }
                ch == ')' || ch == ']' || ch == '}' -> { depth = (depth - 1).coerceAtLeast(0); cur.append(ch) }
                (ch == '\n' && depth == 0) || ch == ';' -> { out += cur.toString(); cur.clear() }
                ch == ':' && depth == 0 -> { cur.append(ch); out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
            i++
        }
        out += cur.toString()
        return out
    }

    /** The code with every string literal's content blanked to spaces and every comment removed (line structure kept). */
    class Split(val code: String)

    fun split(src: String): Split {
        val sb = StringBuilder(src.length)
        var i = 0
        while (i < src.length) {
            val ch = src[i]
            if (ch == '#') {
                while (i < src.length && src[i] != '\n') i++
                continue
            }
            if (ch == '"' || ch == '\'') {
                // f-strings run code inside their braces: that part is kept as code, only the literal text is blanked.
                var p = sb.length
                while (p > 0 && sb[p - 1].isLetter() && sb.length - p < 3) p--
                val prefix = sb.substring(p).lowercase()
                val isPrefix = prefix.all { it in "rbfu" } && (p == 0 || !(sb[p - 1].isLetterOrDigit() || sb[p - 1] == '_'))
                val fString = isPrefix && 'f' in prefix
                val raw = isPrefix && 'r' in prefix
                val triple = i + 2 < src.length && src[i + 1] == ch && src[i + 2] == ch
                val q = if (triple) "$ch$ch$ch" else "$ch"
                sb.append(q)
                i += q.length
                var depth = 0
                while (i < src.length) {
                    val c = src[i]
                    if (depth == 0) {
                        if (c == '\\' && i + 1 < src.length && !raw) { sb.append(if (src[i + 1] == '\n') "\n" else "  "); i += 2; continue }
                        if (src.startsWith(q, i)) break
                        if (!triple && c == '\n') break
                        if (fString && c == '{') {
                            if (i + 1 < src.length && src[i + 1] == '{') { sb.append("  "); i += 2; continue }
                            depth = 1; sb.append(' '); i++; continue
                        }
                        sb.append(if (c == '\n') '\n' else ' ')
                    } else {
                        if (c == '{') depth++
                        if (c == '}') depth--
                        sb.append(if (depth == 0) ' ' else c)
                    }
                    i++
                }
                if (i < src.length && src.startsWith(q, i)) { sb.append(q); i += q.length }
                continue
            }
            sb.append(ch)
            i++
        }
        return Split(sb.toString())
    }
}

/** The common part of the five tools: arguments, the reply → outcome mapping, the honest Android states. */
abstract class BlenderPhoneTool(
    protected val target: BlenderTarget,
    name: String,
    description: String,
    schema: String,
    access: ToolAccess,
) : Tool {
    final override val spec = ToolSpec(name, description, schema, access)

    protected fun args(call: ToolCall): JSONObject? = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()

    protected fun bad(problem: String): ToolOutcome = ToolOutcome("error: $problem", BlenderTexts.current.fmt(BlenderTexts.current.failed, problem), isError = true)

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.OTHER, spec.name, call.argumentsJson.take(400))

    /** A reply that is not [BlenderReply.Ok]: what the model reads and the one line the chat shows. */
    protected fun unavailable(r: BlenderReply, port: Int): ToolOutcome {
        val t = BlenderTexts.current
        if (target.engine) when (r) {
            BlenderReply.NotFound, BlenderReply.Dropped -> return ToolOutcome(
                "error: Outlaw's Blender stopped during this call (it most likely crashed: too heavy for the phone, or Android " +
                    "stopped it). Outlaw relaunches it on the next call and reopens the copy saved after the last successful " +
                    "script. Call blender_scene_info to see what is there, then redo the last step lighter (fewer objects, " +
                    "smaller render).",
                t.dropped, isError = true,
            )
            BlenderReply.NoAnswer -> return ToolOutcome(
                "error: Outlaw's Blender did not answer in time: the operation is too long for this phone. Outlaw restarts it " +
                    "on the next call (it reopens the last autosave). Split the work into smaller scripts, lower the render size.",
                t.noAnswer, isError = true,
            )
            else -> Unit
        }
        return when (r) {
            is BlenderReply.NotReady -> ToolOutcome(r.content, r.summary, isError = true)
            BlenderReply.NotFound -> ToolOutcome(
                "error: nothing answers on 127.0.0.1:$port — Blender is closed (or crashed) or the Outlaw Bridge is stopped. " +
                    "Ask the person to open Blender and press « Démarrer » in the N panel « Outlaw ». If Blender was working a moment ago, " +
                    "it probably crashed: once it answers again call $RESUME_HINT to reload the autosave and carry on.",
                t.notFound, isError = true,
            )
            BlenderReply.BadCode -> ToolOutcome(
                "error: Blender refused the pairing code. The person must copy the 6-digit code from Blender's « Outlaw » panel into " +
                    "Réglages › Connecteurs › Blender › « Blender sur ce téléphone ». You may call this tool again once they have.",
                t.badCode, isError = true,
            )
            BlenderReply.NoAnswer -> ToolOutcome(
                "error: Blender accepted the connection but did not answer in time. On Android this usually means Blender is in the " +
                    "background and paused: ask the person to keep Blender on screen (split screen with Outlaw). It can also be a long " +
                    "operation still running inside Blender; call blender_scene_info before retrying a script (it may have run).",
                t.noAnswer, isError = true,
            )
            BlenderReply.Dropped -> ToolOutcome(
                "error: Blender closed the connection in the middle of the request — it most likely crashed or was closed. Tell the " +
                    "person « Blender s’est fermé — rouvre-le, je reprends ». When Blender answers again, call $RESUME_HINT: it reloads " +
                    "the copy saved after the last successful script, then continue from there.",
                t.dropped, isError = true,
            )
            BlenderReply.NoCode -> ToolOutcome("error: no pairing code saved for Blender", t.noCode, isError = true)
            is BlenderReply.Failed -> ToolOutcome(
                "error: Blender answered ${r.error}" + (r.type?.let { " ($it)" } ?: "") + ": " + r.message.take(2_000),
                t.fmt(t.failed, (r.type ?: r.error) + (if (r.message.isNotBlank()) " · " + r.message.take(80) else "")), isError = true,
            )
            is BlenderReply.Ok -> ToolOutcome("ok", spec.name)
        }
    }

    /** Connects through [target] (an engine starts or restarts Blender here), calls, and reports a broken call back to it. */
    protected suspend fun send(context: ToolContext, cmd: String, params: JSONObject, timeoutMs: Int): Pair<Int, BlenderReply> {
        var c = when (val ready = target.connect(context)) {
            is BlenderConnect.Unavailable -> return 0 to BlenderReply.NotReady(ready.content, ready.summary)
            is BlenderConnect.Ready -> ready
        }
        var r = c.client.callIo(cmd, params, timeoutMs)
        // S4: Outlaw's Blender stopped on its idle limit (exit 0) just as this call came in. The bridge only exits with
        // an empty queue, so the request never ran: relaunch quietly and send it once more instead of reporting a crash.
        if ((r == BlenderReply.NotFound || r == BlenderReply.Dropped) && target.engine && target.endedQuietly(c.client)) {
            c = when (val again = target.connect(context)) {
                is BlenderConnect.Unavailable -> return 0 to BlenderReply.NotReady(again.content, again.summary)
                is BlenderConnect.Ready -> again
            }
            r = c.client.callIo(cmd, params, timeoutMs)
        }
        if (r == BlenderReply.Dropped || r == BlenderReply.NotFound || r == BlenderReply.NoAnswer) target.broken(r, c.client)
        val note = c.restored
        return c.client.port to if (note != null && r is BlenderReply.Ok) BlenderReply.Ok(r.result.put("outlaw_note", note)) else r
    }

    private companion object {
        const val RESUME_HINT = BlenderPhone.RESUME
    }
}

class BlenderSceneInfoTool(target: BlenderTarget) : BlenderPhoneTool(
    target, BlenderPhone.SCENE_INFO,
    "Read the Blender scene (objects with type, location, rotation, scale, dimensions, " +
        "materials, vertex/face counts; camera, engine, resolution, file, last autosave). Call it first, and after any error.",
    """{"type":"object","properties":{"limit":{"type":"integer","description":"max objects listed, 1–500, default 100"}},"additionalProperties":false}""",
    ToolAccess.READ,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val limit = a.optInt("limit", 100).coerceIn(1, 500)
        val (c, r) = send(context, "scene_info", JSONObject().put("limit", limit), 20_000)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        val n = r.result.optInt("object_count", 0)
        return ToolOutcome(r.result.toString(), BlenderTexts.current.fmt(BlenderTexts.current.sceneInfo, n))
    }
}

/**
 * `blender_exec`: runs bpy code on Blender's main thread (stdout, stderr, traceback back; time limit; an undo step and an
 * autosave after each success). Access per call ([accessFor]): EXEC for Blender's own work (Auto runs it, « Demander »
 * asks, Plan refuses); NETWORK when the script reaches the network, starts a process, loads native code or builds code
 * at run time; DESTRUCTIVE when the agent says it needs the person's approval (`needs_approval`). Reaching [run] with an
 * access other than EXEC means the person said yes on the card, so the bridge is told `approved`.
 */
class BlenderExecTool(target: BlenderTarget) : BlenderPhoneTool(
    target, BlenderPhone.EXEC,
    "Run Python (bpy) inside Blender, on Blender's main thread (no Blender UI: headless). Print what you need; set a variable " +
        "named `result` to return a JSON value. Variables persist between calls (fresh: true starts clean). Default time " +
        "limit 30 s (max 120). Each success adds an undo step and saves a crash copy. Keep scripts short and incremental: " +
        "the phone's Blender can crash under heavy work. Plain bpy / bmesh / mathutils / math / random work runs without " +
        "asking, with only common core operators (primitives, transforms, select, modifier_add, shade, UV unwrap, keyframes…) " +
        "written in full (bpy.ops.mesh.…, bpy.ops.object.…), never through an alias; any other operator asks. For the rest, " +
        "use the data API: bmesh.ops.create_* / bmesh.ops.*, obj.modifiers.new(…), bpy.data.*.new(…). Do not use type(). " +
        "A script the person approved runs once: its variables do not carry over. Anything else (other imports, os, sys, threads, open(), timers or handlers, file paths, network, " +
        "subprocesses) is shown to the person in full and runs only after their yes; such a script must stay under " +
        "12000 characters. If Blender answers NeedsApproval, call again with needs_approval explaining why in one " +
        "sentence. Blender has the same rights as Outlaw inside its Linux: never read or send keys, logins or files " +
        "outside the project.",
    """{"type":"object","properties":{"code":{"type":"string"},"timeout":{"type":"integer","description":"seconds, 1–120"},"fresh":{"type":"boolean"},"needs_approval":{"type":"string","description":"why this script must reach the network or change files outside Blender (the person is asked)"}},"required":["code"],"additionalProperties":false}""",
    ToolAccess.EXEC,
), CallAccess {
    override fun accessFor(call: ToolCall): ToolAccess {
        // Round-2 N2: arguments that do not parse ask (run() refuses them anyway).
        val a = args(call) ?: return ToolAccess.NETWORK
        if (a.optString("needs_approval").isNotBlank()) return ToolAccess.DESTRUCTIVE
        return if (BlenderScriptRisk.scan(a.optString("code")).isNotEmpty()) ToolAccess.NETWORK else ToolAccess.EXEC
    }

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val a = args(call)
        val code = a?.optString("code").orEmpty()
        val why = a?.optString("needs_approval").orEmpty().trim()
        val kinds = BlenderScriptRisk.scan(code)
        val access = accessFor(call)
        val t = BlenderTexts.current
        val lines = code.lines().size
        val summary = buildString {
            append(t.fmt(t.cardTitle, lines))
            if (why.isNotEmpty()) append(" — ").append(why.take(160))
            if (kinds.isNotEmpty()) append(" (").append(kinds.joinToString(", ") { it.name.lowercase() }).append(")")
        }
        // The WHOLE script (M3): the card's code block scrolls with the chat; the last line states the length so the
        // person knows they reached the end. COMMAND renders it as code; a script that asks never offers « Toujours ».
        val body = BlenderScriptRisk.visible(code) + "\n# — " + t.fmt(t.cardEnd, lines, code.length)
        return ApprovalPreview(ApprovalKind.COMMAND, summary, body, canAlwaysAllow = access == ToolAccess.EXEC)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object with code")
        val code = a.optString("code")
        if (code.isBlank()) return bad("code is missing")
        val timeout = a.optInt("timeout", 30).coerceIn(1, 120)
        val access = accessFor(call)
        // M3: what the person approves must be what they could read on the card.
        if (access != ToolAccess.EXEC && code.length > BlenderPhone.MAX_APPROVED_CHARS) {
            return ToolOutcome(
                "error: this script is ${code.length} characters; a script that needs the person's approval must stay under " +
                    "${BlenderPhone.MAX_APPROVED_CHARS} so they can read all of it. Split it: do the plain Blender work in " +
                    "separate calls and keep only the part that needs approval in this one.",
                BlenderTexts.current.tooLong, isError = true,
            )
        }
        // S1: `approved` (the bridge switches its guard off for this script) only when the gate really asked THIS call
        // and the person's own tap said yes. Auto, a list rule or a Libre level never send it.
        val cleared = currentCoroutineContext()[ClearedPerCall]
        // Round-4 MUST 2: a script that asked never runs on a notification yes, whatever its length. The shade shows
        // visible(code) (each invisible mark grows to a 6-character escape) and only a few lines of it, so it cannot stand
        // for the script. Only the card in Outlaw, which shows all of it, carries the yes (not even guarded: the guard does
        // not cover reads).
        if (access != ToolAccess.EXEC && cleared?.viaNotification == true) {
            return ToolOutcome(
                "error: not run. The person said yes from the notification, which cannot show the whole script. Ask them to " +
                    "approve it on the card in Outlaw (the card shows all of it), then call again.",
                BlenderTexts.current.seeCard, isError = true,
            )
        }
        val approved = access != ToolAccess.EXEC && cleared != null && cleared.covers(call) && cleared.personSaidYes
        val params = JSONObject().put("code", code).put("timeout", timeout).put("fresh", a.optBoolean("fresh", false)).put("approved", approved)
        val (c, r) = send(context, "exec", params, (timeout + 20) * 1_000)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        val res = r.result
        val t = BlenderTexts.current
        val err = res.optJSONObject("error")
        val content = res.toString()
        return when {
            err == null -> ToolOutcome(content, t.fmt(t.script, String.format(java.util.Locale.getDefault(), "%.1f", res.optDouble("seconds", 0.0))))
            err.optString("type") == "NeedsApproval" -> ToolOutcome(
                "$content\nBlender blocked part of this script (${err.optString("kind")}). If it is really needed, call blender_exec " +
                    "again with needs_approval explaining why in one sentence; the person will be asked. Otherwise do it inside Blender's folders.",
                t.needsApproval, isError = true,
            )
            else -> ToolOutcome(content, t.fmt(t.scriptFailed, err.optString("type").ifBlank { "Error" }), isError = true)
        }
    }
}

/** `blender_render_preview`: a small still (viewport by default) saved under the project's [BlenderPhone.RENDER_DIR], shown inline in the chat and attached for the model. */
class BlenderRenderTool(target: BlenderTarget, private val clock: () -> Long = System::currentTimeMillis) : BlenderPhoneTool(
    target, BlenderPhone.RENDER,
    "Render a small still of the Blender scene and show it to the person in the chat (you see it too). " +
        "mode viewport (what the 3D view shows; only the Blender app on screen has one) or render (the scene camera, or an " +
        "automatic framing camera when there is none). Outlaw's own Blender has no GPU: it always renders with Cycles CPU at " +
        "8 samples — keep size small (default 480). engine workbench (default) or scene. " +
        "size: longest side in px, 64–1024, default 480.",
    """{"type":"object","properties":{"size":{"type":"integer"},"mode":{"type":"string","enum":["viewport","render"]},"engine":{"type":"string","enum":["workbench","scene"]}},"additionalProperties":false}""",
    ToolAccess.READ,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val size = a.optInt("size", 480).coerceIn(64, 1024)
        val mode = a.optString("mode", "viewport").takeIf { it == "viewport" || it == "render" } ?: "viewport"
        val engine = a.optString("engine", "workbench").takeIf { it == "workbench" || it == "scene" } ?: "workbench"
        val (c, r) = send(context, "render_preview", JSONObject().put("size", size).put("mode", mode).put("engine", engine), BlenderPhone.RENDER_CLIENT_TIMEOUT_MS)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        val res = r.result
        val png = runCatching { java.util.Base64.getDecoder().decode(res.optString("png_base64")) }.getOrNull()
        if (png == null || png.size < 8 || png[0] != 0x89.toByte() || png[1] != 'P'.code.toByte()) return bad("the render is not a PNG")
        val file = withContext(Dispatchers.IO) { save(context, png) } ?: return bad("could not save the render in the project")
        val rel = "${BlenderPhone.RENDER_DIR}/${file.name}"
        return ToolOutcome(
            "render ${res.optInt("width")}×${res.optInt("height")} (${res.optString("engine")}, ${res.optDouble("seconds")} s) attached and shown to the person: $rel",
            rel,
            imagePaths = listOf(file.absolutePath),
        )
    }

    private fun save(context: ToolContext, png: ByteArray): File? = runCatching {
        val root = context.hostWorkspace.canonicalFile
        val dir = File(root, BlenderPhone.RENDER_DIR).apply { mkdirs() }.canonicalFile
        require(dir.toPath().startsWith(root.toPath()))
        val f = File(dir, "render-${clock()}.png")
        val tmp = File(dir, ".${f.name}.tmp")
        tmp.writeBytes(png)
        if (!tmp.renameTo(f)) { tmp.delete(); error("rename failed") }
        dir.listFiles { x -> x.isFile && x.name.startsWith("render-") && x.name.endsWith(".png") }
            ?.sortedByDescending { it.name.removePrefix("render-").removeSuffix(".png").toLongOrNull() ?: 0L }
            ?.drop(BlenderPhone.KEEP_RENDERS)?.forEach { it.delete() }
        f
    }.getOrNull()
}

/** `blender_save`: saves the .blend in Blender's own storage (a plain name only; never a path). */
class BlenderSaveTool(target: BlenderTarget) : BlenderPhoneTool(
    target, BlenderPhone.SAVE,
    "Save the Blender file: in place, or as `filename` (a plain name ending in .blend, saved next to the current file; " +
        "with Outlaw's own Blender the project's blender/scene.blend). copy: true saves a copy and keeps working on the current file.",
    """{"type":"object","properties":{"filename":{"type":"string"},"copy":{"type":"boolean"}},"additionalProperties":false}""",
    ToolAccess.WRITE,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val name = a.optString("filename").trim()
        val params = JSONObject().put("copy", a.optBoolean("copy", false))
        if (name.isNotEmpty()) {
            if (name.contains('/') || name.contains('\\') || name.startsWith(".") || !name.endsWith(".blend") || name.length > 120) {
                return bad("filename must be a plain name ending in .blend (no folder)")
            }
            params.put("filename", name)
        }
        val (c, r) = send(context, "save_blend", params, 60_000)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        val saved = r.result.optString("saved")
        return ToolOutcome("saved: $saved", BlenderTexts.current.fmt(BlenderTexts.current.saved, saved.substringAfterLast('/')))
    }
}

/** `blender_resume`: after a crash, reopens the copy the add-on saved after the last successful script. */
class BlenderResumeTool(target: BlenderTarget) : BlenderPhoneTool(
    target, BlenderPhone.RESUME,
    "After Blender crashed or was closed and is back: reopen the crash copy saved after the last successful " +
        "blender_exec, then continue. Replaces the scene currently open in Blender.",
    """{"type":"object","properties":{},"additionalProperties":false}""",
    ToolAccess.WRITE,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val (c, r) = send(context, "load_autosave", JSONObject(), 60_000)
        val t = BlenderTexts.current
        if (r is BlenderReply.Failed && r.message.startsWith("no_autosave")) return ToolOutcome("error: no autosave yet: rebuild the scene with blender_exec", t.noAutosave, isError = true)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        return ToolOutcome("reopened ${r.result.optString("opened")} (saved at ${r.result.optLong("saved_at")})", t.resumed)
    }
}


/** Where the Blender tools reach Blender: Outlaw's own headless Blender ([BlenderEngine]) or the Blender app on this phone ([PhoneAppTarget]). */
interface BlenderTarget {
    /** True for Outlaw's own Blender (it restarts by itself; no N panel, no pairing code). */
    val engine: Boolean

    /** A client ready to call, or why there is none (not installed, could not start); an engine starts Blender here. */
    suspend fun connect(context: ToolContext): BlenderConnect

    /**
     * A call broke ([BlenderReply.Dropped], [BlenderReply.NotFound], [BlenderReply.NoAnswer]) on [client]'s instance: an
     * engine restarts THAT instance on the next connect. A late report about an instance already replaced is ignored (S4).
     */
    fun broken(reply: BlenderReply, client: BlenderPhoneClient? = null) {}

    /** True when [client]'s Blender ended by itself on its idle limit (exit 0), not by a crash. */
    suspend fun endedQuietly(client: BlenderPhoneClient): Boolean = false
}

sealed interface BlenderConnect {
    /** [restored]: a sentence for the model when Blender was just relaunched from its autosave (null otherwise). */
    data class Ready(val client: BlenderPhoneClient, val restored: String? = null) : BlenderConnect
    data class Unavailable(val content: String, val summary: String) : BlenderConnect
}

/** The Blender app on this phone (« Blender lite »): the person starts the add-on; Outlaw only connects. */
class PhoneAppTarget(private val client: () -> BlenderPhoneClient) : BlenderTarget {
    override val engine: Boolean = false
    override suspend fun connect(context: ToolContext): BlenderConnect = BlenderConnect.Ready(client())
}

/**
 * `blender_export_gltf`: the scene (or the selection) as glTF 2.0 binary into the project's [BlenderPhone.HANDOFF_DIR]
 * (Outlaw's own Blender) — the hand-off to Godot and to the 3D view. A plain file name only.
 */
class BlenderExportTool(target: BlenderTarget) : BlenderPhoneTool(
    target, BlenderPhone.EXPORT,
    "Export the Blender scene as glTF 2.0 (.glb by default) into the project's asset_handoff/ folder, where Godot and " +
        "Outlaw's 3D view pick it up. filename: a plain name ending in .glb or .gltf (default scene.glb); selected_only: " +
        "only the selected objects.",
    """{"type":"object","properties":{"filename":{"type":"string"},"selected_only":{"type":"boolean"}},"additionalProperties":false}""",
    ToolAccess.WRITE,
) {
    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return bad("arguments must be a JSON object")
        val name = a.optString("filename").trim().ifEmpty { "scene.glb" }
        if (name.contains('/') || name.contains('\\') || name.startsWith(".") || !(name.endsWith(".glb") || name.endsWith(".gltf")) || name.length > 120) {
            return bad("filename must be a plain name ending in .glb or .gltf (no folder)")
        }
        val (c, r) = send(context, "export_gltf", JSONObject().put("filename", name).put("selected_only", a.optBoolean("selected_only", false)), 120_000)
        if (r !is BlenderReply.Ok) return unavailable(r, c)
        val rel = if (target.engine) "${BlenderPhone.HANDOFF_DIR}/$name" else r.result.optString("exported").substringAfterLast('/')
        return ToolOutcome(
            "exported ${r.result.optLong("bytes")} bytes: $rel",
            BlenderTexts.current.fmt(BlenderTexts.current.exported, name),
            changedPaths = if (target.engine) listOf(rel) else emptyList(),
        )
    }
}
