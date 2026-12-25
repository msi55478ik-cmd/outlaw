package com.jarves.mh.outlaw.godot

/**
 * The same text scan the bridge runs (outlaw_godot_bridge.gd SCAN_RULES), done in Outlaw BEFORE the call so the approval
 * card can ask first. It reads the code after normalisation (chat-app marks removed, NFKC, line continuations joined,
 * comments dropped), always asks for the APIs that reach processes, the environment, the network, files outside res://,
 * native code and dynamic calls, treats OS as an allowlist, and asks for any non-ASCII identifier.
 * A GUARD, NOT A SANDBOX: a determined script can still hide a call from a text scan (reflection the rules do not know,
 * a resource that carries code). What actually contains Godot is Outlaw's Android app sandbox around its Linux; the
 * bridge never compiles code in its own process before this check (it runs the parse check in a throwaway child).
 */
object GodotScriptRisk {
    enum class Kind { PROCESS, SYSTEM, NETWORK, FILES, NATIVE, DYNAMIC, EDITOR, UNICODE }

    private const val OS_SAFE = "get_name|get_distribution_name|get_version|get_version_alias|get_model_name|get_locale|" +
        "get_locale_language|get_processor_count|get_processor_name|get_static_memory_usage|get_static_memory_peak_usage|" +
        "get_memory_info|get_ticks_msec|get_ticks_usec|delay_msec|delay_usec|has_feature|is_debug_build|is_stdout_verbose|" +
        "get_process_id|get_thread_caller_id|get_main_thread_id|low_processor_usage_mode|low_processor_usage_mode_sleep_usec|" +
        "is_userfs_persistent|get_video_adapter_driver_info|get_keycode_string|find_keycode_from_string|is_keycode_unicode|" +
        "get_connected_midi_inputs|open_midi_inputs|close_midi_inputs|is_sandboxed|get_granted_permissions|set_thread_name|print_error"
    private const val DANGER_NAMES = "execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|" +
        "move_to_trash|get_environment|set_environment|unset_environment|set_restart_on_exit"

    /** OS members other rules already name (PROCESS, or DYNAMIC for call/callv), so one hit is not reported twice. */
    private const val OS_COVERED = "execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|" +
        "kill|move_to_trash|set_restart_on_exit|crash|call|callv|call_deferred"

    private enum class Scope { ALL, CODE }

    /** (kind, pattern, scope) of every rule, lowercase words, for the test that keeps this list equal to the bridge's. */
    internal fun ruleTable(): List<Triple<String, String, String>> =
        rules.map { Triple(it.first.name.lowercase(), it.second.pattern, it.third.name.lowercase()) }

    // Mirrors SCAN_RULES in outlaw_godot_bridge.gd, rule for rule (round-2 steer: the listed APIs always ask; OS is an
    // allowlist; scanned after normalisation). Scoped to dangerous receivers (critic r1 SHOULD-1), so Tween.kill(),
    // get_node("/root/…") and load("res://…") stay automatic.
    private val rules: List<Triple<Kind, Regex, Scope>> = listOf(
        Triple(Kind.PROCESS, Regex("""\bOS\s*\.\s*(execute|execute_with_pipe|create_process|create_instance|shell_open|shell_show_in_file_manager|kill|move_to_trash|set_restart_on_exit|crash)\b|\b(execute_with_pipe|create_process|shell_open|shell_show_in_file_manager|move_to_trash)\b"""), Scope.ALL),
        Triple(Kind.PROCESS, Regex("""&?["']($DANGER_NAMES)["']|\b(call|callv|call_deferred)\s*\(\s*&?["'](kill|crash)["']"""), Scope.ALL),
        Triple(Kind.SYSTEM, Regex("""\bOS\s*\.\s*(?!(?:$OS_SAFE|$OS_COVERED)\b)[A-Za-z_]\w*"""), Scope.ALL),
        Triple(Kind.SYSTEM, Regex("""\bOS\b(?!\s*\.)"""), Scope.CODE),
        Triple(Kind.NETWORK, Regex("""\b(HTTPRequest|HTTPClient|StreamPeerTCP|TCPServer|PacketPeerUDP|UDPServer|WebSocketPeer|WebSocketMultiplayerPeer|ENetConnection|ENetMultiplayerPeer|ENetPacketPeer|WebRTCPeerConnection|WebRTCMultiplayerPeer|WebRTCDataChannel|StreamPeerTLS|DTLSServer|PacketPeerDTLS|JavaScriptBridge|JavaScriptObject|resolve_hostname|resolve_hostname_async|resolve_hostname_addresses|request_permission|request_permissions)\b"""), Scope.ALL),
        Triple(Kind.FILES, Regex("""\b(DirAccess|globalize_path|get_executable_path|get_user_data_dir|get_data_dir|get_system_dir|get_cache_dir|get_config_dir)\b"""), Scope.ALL),
        // R5 (critic R4 MUST 4): a FileAccess call on a plain literal res:// or user:// path without ".." stays automatic
        // (a game reading its own save file); any other first argument asks.
        Triple(Kind.FILES, Regex("""\bFileAccess\s*\.\s*(open\w*|get_file_as_\w+|get_\w*_permissions|set_\w+)\s*\(\s*(?!["'](?:res|user)://(?:[^"'\n.]|\.(?!\.))*["'])"""), Scope.ALL),
        Triple(Kind.FILES, Regex("""\b(load|preload|ResourceLoader\s*\.\s*load\w*|load_threaded_request|ResourceSaver\s*\.\s*save)\s*\(\s*(\w+\s*,\s*)?[rR]?(?>"{3}|'{3}|["'])(?!res://|uid://)|["']file:"""), Scope.ALL),
        // Round-3 S3 (same as the bridge): writes into the project or saved settings, and ".." in a res:// path.
        Triple(Kind.FILES, Regex("""\bResourceSaver\b|\bProjectSettings\s*\.\s*save\w*|\.\s*store_\w+\s*\(|\bFileAccess\s*\.\s*(WRITE|READ_WRITE|WRITE_READ)\b"""), Scope.ALL),
        Triple(Kind.FILES, Regex("""["']res://[^"'\n]*\.\."""), Scope.ALL),
        // R5 (critic R4 MUST 4, Guest wants fewer approvals): ".." asks only inside a file-path call (FileAccess, DirAccess,
        // ResourceLoader, ResourceSaver, load, preload, OS), never in a NodePath, get_node or $"../HUD"; a save asks only
        // through ResourceSaver and the FileAccess write modes above (config.save(SAVE_PATH) and save_game(slot) stay quiet).
        Triple(Kind.FILES, Regex("""\b(load|preload|FileAccess\s*\.\s*\w+|DirAccess\s*\.\s*\w+|ResourceLoader\s*\.\s*\w+|ResourceSaver\s*\.\s*\w+|OS\s*\.\s*\w+)\s*\([^\n]*\.\."""), Scope.ALL),
        // A save straight into the project by literal path (c.save("res://override.cfg"), which Godot reads at start) asks.
        Triple(Kind.FILES, Regex("""\.\s*save\w*\s*\(\s*["']res://"""), Scope.ALL),
        Triple(Kind.NATIVE, Regex("""\b(GDExtension|GDExtensionManager|load_library|ClassDB|load_resource_pack)\b|\.(so|dll|dylib)["']"""), Scope.ALL),
        Triple(Kind.DYNAMIC, Regex("""\b(callv|Expression|str_to_var|str2var|bytes2var|bytes_to_var_with_objects|bytes2var_with_objects|dict_to_inst|dict2inst|get_singleton|source_code|set_script|GDScript|_static_init)\b"""), Scope.ALL),
        // R2 NIT (same as the bridge): variants decoded with objects allowed can carry a script.
        Triple(Kind.DYNAMIC, Regex("""\bbase64_to_variant\b|\bto_native\s*\([^)]*\btrue\b"""), Scope.ALL),
        Triple(Kind.DYNAMIC, Regex("""\b(call|call_deferred|callable_mp|Callable)\s*\(\s*([^"'&)\s]|&?["'][^"']*["']\s*\+)"""), Scope.ALL),
        Triple(Kind.EDITOR, Regex("""@tool\b|\b(EditorInterface|EditorPlugin|EditorScript)\b"""), Scope.ALL),
    )

    /** Chat-app marks a phone keyboard slips into code: zero-width/bidi marks and BOM removed, NBSP → space, curly quotes straight. */
    fun sanitize(code: String): String = code
        .replace(Regex("[\u200B-\u200F\u2060\uFEFF]"), "")
        .replace('\u00A0', ' ')
        .replace('\u201C', '"').replace('\u201D', '"').replace('\u2018', '\'').replace('\u2019', '\'')

    /** The code as the scan reads it. [text]: comments dropped, line continuations joined (strings kept); [code]: also
     *  string contents blanked; [nonAscii]: a character outside ASCII outside strings and comments. Same lexer as the bridge. */
    data class Normalized(val text: String, val code: String, val nonAscii: Boolean)

    fun normalize(source: String): Normalized {
        val s = sanitize(source)
        val n = s.length
        val keep = StringBuilder(n)
        val code = StringBuilder(n)
        var start = 0
        var i = 0
        var quote = 0.toChar()
        var triple = false
        var nonAscii = false
        var strStart = 0
        while (i < n) {
            val c = s[i]
            if (quote != 0.toChar()) {
                if (c == '\\') { i += 2; continue }
                if (c == quote && (!triple || (i + 2 < n && s[i + 1] == quote && s[i + 2] == quote))) {
                    val closeLen = if (triple) 3 else 1
                    code.append(s, start, strStart).append(quote.toString().repeat(2 * closeLen))
                    i += closeLen
                    keep.append(s, start, i)
                    start = i; quote = 0.toChar(); triple = false
                    continue
                }
                i++; continue
            }
            if (c == '"' || c == '\'') {
                triple = i + 2 < n && s[i + 1] == c && s[i + 2] == c
                strStart = i; quote = c
                i += if (triple) 3 else 1
                continue
            }
            if (c == '#') {
                keep.append(s, start, i); code.append(s, start, i)
                val nl = s.indexOf('\n', i)
                i = if (nl < 0) n else nl
                start = i; continue
            }
            if (c == '\\' && i + 1 < n && (s[i + 1] == '\n' || s[i + 1] == '\r')) {
                keep.append(s, start, i); code.append(s, start, i)
                i += 2
                if (i < n && s[i - 1] == '\r' && s[i] == '\n') i++
                start = i; continue
            }
            if (c.code > 127) nonAscii = true
            i++
        }
        keep.append(s, start, n)
        if (quote == 0.toChar()) code.append(s, start, n) else code.append(s, start, strStart)
        return Normalized(keep.toString(), code.toString(), nonAscii)
    }

    /** One hit, as the approval card names it. */
    data class Hit(val kind: Kind, val line: Int, val text: String)

    /** Every rule's first hit in [code] (raw and NFKC-normalised text; the bridge scans the same text again). */
    fun hits(code: String): List<Hit> {
        val norm = normalize(code)
        val nfkc = normalize(java.text.Normalizer.normalize(code, java.text.Normalizer.Form.NFKC))
        val out = ArrayList<Hit>()
        for ((kind, re, where) in rules) {
            val hay = if (where == Scope.CODE) listOf(norm.code, nfkc.code) else listOf(code, norm.text, nfkc.text)
            for (h in hay) {
                val m = re.find(h) ?: continue
                out += Hit(kind, h.substring(0, m.range.first).count { it == '\n' } + 1, m.value.let { v -> if (v.length > 80) v.take(79) + "…" else v })
                break
            }
        }
        if (norm.nonAscii) out += Hit(Kind.UNICODE, 0, "")
        return out
    }

    /** The risky kinds in [code], in a stable order; empty = Auto may run it. A guard, not a sandbox (see the KDoc above). */
    fun scan(code: String): Set<Kind> = hits(code).map { it.kind }.toSortedSet()

    /** Text files the bridge writes; the rest is refused there too. */
    val WRITE_EXT = setOf("gd", "gdshader", "gdshaderinc", "tscn", "tres", "json", "txt", "md", "cfg", "csv")
    private val SCAN_EXT = setOf("gd", "tscn", "tres")
    private val SETTINGS = setOf("res://project.godot", "res://export_presets.cfg", "res://override.cfg")

    /** Where a write lands, as the approval reads it. */
    enum class Where { INSIDE, SETTINGS, OUTSIDE, PROTECTED }

    fun where(path: String): Where {
        if (!path.startsWith("res://")) return Where.OUTSIDE
        val rest = path.removePrefix("res://")
        if (rest.isEmpty() || '\\' in rest || ':' in rest) return Where.OUTSIDE
        val parts = rest.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." || it == "." || it.startsWith(".") }) return Where.OUTSIDE
        val clean = "res://" + parts.joinToString("/")
        if (clean == BRIDGE_DIR || clean.startsWith("$BRIDGE_DIR/")) return Where.PROTECTED
        if (clean in SETTINGS) return Where.SETTINGS
        return Where.INSIDE
    }

    fun scanned(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in SCAN_EXT

    const val BRIDGE_DIR = "res://addons/outlaw_bridge"
}
