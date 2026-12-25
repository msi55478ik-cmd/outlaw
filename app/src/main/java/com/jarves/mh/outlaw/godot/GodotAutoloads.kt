package com.jarves.mh.outlaw.godot

import java.io.File
import java.security.MessageDigest

/**
 * Round-5 (critic R4, proven on Godot 4.7.2): a project's autoloads are loaded by Godot itself before the bridge's own
 * code runs (their static initialisers and _init run first), so no check inside the bridge can stop them. Outlaw reads
 * them BEFORE it starts the bridge, plus every script/scene/resource those load (extends, preload, load, class_name
 * globals, ext_resource path=/uid=/instance_placeholder=), each scanned with [GodotScriptRisk].
 * Round 6 (critic R5 MUST 1, each form first proved on the real 4.7.2 binary with a marker script that ran at start):
 * the settings are read the way Godot reads them, section and key joined, so a top-level `autoload/X=` line and an
 * `[autoload/x]` section are autoloads too, in project.godot, override.cfg and feature-tagged keys alike; the theme,
 * custom font, default bus layout, default environment and translations named in the settings are walked like autoloads
 * (Godot loads them at start); uid:// and class_name are resolved through Godot's own caches in .godot as well as the
 * sidecars and sources, and both are walked where they disagree; a class_name declared twice walks both scripts.
 * - Clean: the bridge starts, nothing is asked.
 * - Flagged: the bridge is not started; the card shows every flagged file whole and the person's yes is bound to those
 *   paths and their exact bytes ([Verdict.Flagged.approvalId]); any byte changed is a new card.
 * - Unresolved: something this check cannot follow, so no yes can lift it: an entry or reference outside res://,
 *   res://.godot/, "..", a relative path, a uid it cannot resolve, a binary scene, project.binary (Godot reads it instead
 *   of project.godot), application/config/project_settings_override (a further settings file, possibly in user://),
 *   native libraries listed in .godot/extension_list.cfg, an override.cfg next to the Godot binary, a cache it cannot read.
 * A guard, not a sandbox (see GodotScriptRisk); what contains Godot is the app sandbox around its Linux.
 */
object GodotAutoloads {
    data class Checked(val path: String, val text: String, val sha256: String, val kinds: Set<GodotScriptRisk.Kind>, val hits: List<GodotScriptRisk.Hit>)

    sealed interface Verdict {
        data object Clean : Verdict
        data class Flagged(val files: List<Checked>) : Verdict {
            val approvalId: String = approvalIdOf(files)
            val kinds: Set<GodotScriptRisk.Kind> get() = files.flatMap { it.kinds }.toSortedSet()
        }
        data class Unresolved(val entries: List<String>) : Verdict
    }

    /**
     * R8b (critic R8-final SHOULD 1): what one pre-flight saw of the file system, observation by observation — each
     * file's kind and the SHA-256 of the very bytes it judged, each existence check, the uid / class_name maps it built
     * from the whole tree, the project's real path. The verdict is a function of these alone, so when [changed] reads them
     * all again and finds nothing different, Godot starts from exactly what was checked. The engine asks just before each
     * start and once the bridge is up; anything different and the check runs again from the new bytes.
     */
    class Pin internal constructor() {
        private class Seen(val label: String, val digest: String, val probe: () -> String)
        private val seen = LinkedHashMap<String, Seen>()
        private val torn = LinkedHashSet<String>()

        /** [look] returns (digest, value); the value is used, the digest kept, [look] re-run by [changed]. */
        internal fun <T> observe(key: String, label: String, look: () -> Pair<String, T>): T {
            val (digest, value) = look()
            val old = seen[key]
            if (old == null) seen[key] = Seen(label, digest) { look().first } else if (old.digest != digest) torn += label
            return value
        }

        /** One read of [f]: its kind and bytes, read once, judged and pinned from the same array. */
        internal fun read(f: File, label: String, follow: Boolean = true, max: Long = Long.MAX_VALUE): Snap =
            observe((if (follow) "r:" else "n:") + f.path, label) { snap(f, follow, max).let { it.digest to it } }

        /** Labels (res:// paths, mostly) of what is no longer as the pre-flight saw it; empty = start from checked bytes. */
        fun changed(): List<String> =
            (torn + seen.values.filter { s -> runCatching { s.probe() }.getOrNull() != s.digest }.map { it.label }).distinct()
    }

    class Pinned(val verdict: Verdict, val pin: Pin)

    /**
     * kind: '-' missing (as File.exists, a dangling link too), 'L' a link (when not following), 'O' not a regular file,
     * 'B' larger than asked, 'U' unreadable, 'F' read whole into [bytes].
     */
    internal class Snap(val kind: Char, val bytes: ByteArray?, val size: Long) {
        val exists get() = kind != '-'
        val isFile get() = kind == 'F' || kind == 'B' || kind == 'U'
        val text: String? get() = bytes?.let { String(it, Charsets.UTF_8) }
        val digest: String get() = kind + when (kind) { 'F' -> sha256(bytes!!); 'B' -> size.toString(); else -> "" }
    }

    private fun snap(f: File, follow: Boolean, max: Long): Snap {
        val p = f.toPath()
        if (!java.nio.file.Files.exists(p)) return Snap('-', null, 0)
        if (!follow && java.nio.file.Files.isSymbolicLink(p)) return Snap('L', null, 0)
        if (!java.nio.file.Files.isRegularFile(p)) return Snap('O', null, 0)
        val n = runCatching { java.nio.file.Files.size(p) }.getOrElse { return Snap('U', null, 0) }
        if (n > max) return Snap('B', null, n)
        val b = runCatching { java.nio.file.Files.readAllBytes(p) }.getOrElse { return Snap('U', null, n) }
        return if (b.size.toLong() > max) Snap('B', null, b.size.toLong()) else Snap('F', b, b.size.toLong())
    }

    private fun digestOf(m: Map<String, *>?): String =
        if (m == null) "null" else sha256(m.entries.sortedBy { it.key }.joinToString("\n") { (k, v) ->
            k + "\u0000" + (if (v is Set<*>) v.map { it.toString() }.sorted().joinToString("\u0000") else v.toString())
        }.toByteArray())

    const val WALK_MAX = 4000
    /** R8b: suffix of an Unresolved entry whose bytes kept changing between the check and Godot's start. */
    const val CHANGED_MARK = "(changed while Godot was starting)"
    /** R8b: how the [Pin] names what is not one file (critic R8b NIT 4: words the hint can say as they are). */
    internal const val PIN_ROOT = "the project folder"
    internal const val PIN_UIDS = "the project's uid files"
    internal const val PIN_CLASSES = "the project's class_name scripts"
    /** The override.cfg Godot also reads next to its own binary, as the card names it (its path inside the Linux). */
    const val EXE_OVERRIDE = GodotEngine.GUEST_HOME + "/" + GodotEngine.INSTALL_REL + "/override.cfg"
    private val WALKED = setOf("gd", "tscn", "tres")
    /** Shader text: read and scanned like a script, its references not followed (a shader include runs nothing). */
    private val SHADER_TEXT = setOf("gdshader", "gdshaderinc")
    private val BINARY = setOf("scn", "res", "gdc", "gde", "gdextension", "material", "mesh", "translation", "anim", "theme", "font")
    // R6 (critic R5 MUST 2): the reference patterns, the same strings as the bridge's REF_* constants (parity test).
    internal const val REF_HEAD = "\\bextends\\s+|\\b(?:preload|load|ResourceLoader\\s*\\.\\s*load\\w*|load_threaded_request)\\s*\\(\\s*"
    internal const val REF_LIT = "[rR]?(?:\"{3}[\\s\\S]*?\"{3}|'{3}[\\s\\S]*?'{3}|\"(?:[^\"\\\\\\n]|\\\\[\\s\\S])*\"|'(?:[^'\\\\\\n]|\\\\[\\s\\S])*')"
    internal const val REF_CALL_END = "\\s*[,)]"
    internal const val REF_PRELOAD = "\\bpreload\\s*\\(\\s*(?:([rR]?(?:\"{6}|'{6}|\"\"|''))\\s*\\)|([A-Za-z_]\\w*)\\s*\\)|)"
    internal const val REF_CONST_TAIL = "[ \\t]*(?:[;\\r\\n]|\$)"
    internal const val REF_EMBED = "\\bscript/source\\s*=\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\""
    internal const val REF_TAG = "\\[\\s*(?:ext_resource|gd_scene|gd_resource|node|sub_resource)\\b(?:[^\\[\\]\"]|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\"|\\[(?:[^\\[\\]\"]|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\")*\\])*\\]"
    internal const val REF_EXT_LINE = "(?m)^[ \\t]*\\[ext_resource\\b[^\\n]*"
    internal const val REF_ATTR = "\\b(path|uid|instance_placeholder)\\s*=\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\""
    // R7 (critic R6 MUST 1): what Godot's Variant parser loads or builds while it reads a settings or .import value.
    internal const val REF_VALUE = "\\bResource\\s*\\(\\s*(?:\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\"(?:\\s*,\\s*\"((?:[^\"\\\\]|\\\\[\\s\\S])*)\")?)?|\\b(?:Ext|Sub)Resource\\s*\\(|\\bObject\\s*\\(|(\"script\"\\s*:)\\s*(null\\b)?|\"(?:[^\"\\\\]|\\\\[\\s\\S])*\""
    // R7 (critic R6 MUST 2): each Godot 4.7.2 data importer and the extension it writes under res://.godot/imported/.
    internal const val REF_IMPORTER_OUT = "texture=ctex texture_2d_array=ctexarray texture_3d=ctex3d cubemap_texture=ccube cubemap_array_texture=ccubearray image=image font_data_dynamic=fontdata font_data_bmfont=fontdata font_data_image=fontdata wav=sample oggvorbisstr=oggvorbisstr mp3=mp3str"
    internal val REF_PATTERNS: Map<String, String> = linkedMapOf("REF_HEAD" to REF_HEAD, "REF_LIT" to REF_LIT, "REF_CALL_END" to REF_CALL_END, "REF_PRELOAD" to REF_PRELOAD, "REF_CONST_TAIL" to REF_CONST_TAIL, "REF_EMBED" to REF_EMBED, "REF_TAG" to REF_TAG, "REF_EXT_LINE" to REF_EXT_LINE, "REF_ATTR" to REF_ATTR, "REF_VALUE" to REF_VALUE, "REF_IMPORTER_OUT" to REF_IMPORTER_OUT)
    private val TAG = Regex(REF_TAG)
    private val ATTR = Regex(REF_ATTR)
    private val EXT_LINE = Regex(REF_EXT_LINE)
    private val HEAD = Regex(REF_HEAD)
    private val LIT = Regex(REF_LIT)
    private val CALL_END = Regex(REF_CALL_END)
    private val PRELOAD = Regex(REF_PRELOAD)
    private val CONST_TAIL = Regex(REF_CONST_TAIL)
    private val EMBED = Regex(REF_EMBED)
    private val VALUE = Regex(REF_VALUE)
    private val IDENT = Regex("[A-Za-z_][A-Za-z0-9_]*")
    // R6: anywhere in the code (strings blanked, comments dropped), so `@icon("…") class_name X extends Node` counts too.
    private val CLASS_NAME = Regex("""\bclass_name\s+([A-Za-z_][A-Za-z0-9_]*)""")
    private val SECTION = Regex("""^\[([A-Za-z0-9_./:@-]+)\]$""")
    private val KEYVAL = Regex("""^([A-Za-z0-9_./:@-]+)=(.*)$""")
    /** Only the [input] action names for which Godot itself writes a quoted key. */
    private val INPUT_KEYVAL = Regex("""^"((?:[^"\\]|\\[\s\S])*)"=(.*)$""")
    private val QUOTED = Regex(""""((?:[^"\\]|\\[\s\S])*)"""")
    private val HEADER_UID = Regex("""^\s*\[\s*(?:gd_scene|gd_resource)\b[^\]]*\buid\s*=\s*"(uid://[^"]*)"""")

    fun approvalIdOf(files: List<Checked>): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update("outlaw-autoload\n".toByteArray())
        for (f in files.sortedBy { it.path }) md.update((f.path + "\n" + f.sha256 + "\n").toByteArray())
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Settings Godot loads at start whose value names resources it loads then. Seen loading a script on 4.7.2: theme,
     * custom font, bus layout, environment; a scripted translation .tres was NOT seen running (R7), checked all the same.
     */
    private val START_RES = setOf("gui/theme/custom", "gui/theme/custom_font", "audio/buses/default_bus_layout",
        "rendering/environment/defaults/default_environment", "internationalization/locale/translations")
    private const val OVERRIDE_SETTING = "application/config/project_settings_override"
    /**
     * R7 (critic R6 MUST 2): what each of Godot 4.7.2's data importers writes under res://.godot/imported/, read from
     * a real `--headless --import` (texture -> .ctex, wav -> .sample, oggvorbisstr, mp3 -> .mp3str, font_data_dynamic
     * -> .fontdata…). A remap is plain data only when it sits there AND carries its importer's own extension; any other
     * importer (scene -> .scn, csv_translation, bitmap, texture_atlas -> binary .res) or any other target is walked or,
     * when it cannot be read (binary, outside res://, res://.godot/), cannot be checked.
     */
    private val IMPORTER_OUT: Map<String, String> = REF_IMPORTER_OUT.split(' ').associate { it.substringBefore('=') to it.substringAfter('=') }

    /**
     * <file>.import as Godot reads it: the importer named in [remap], every remap target (path= and path.<feature>=), and
     * what its values make Godot load while it parses them (R7, run on 4.7.2: a Resource("res://x.gd") value inside
     * [remap] ran x.gd's static code when the file was loaded). [refs] covers every section, not only [remap].
     */
    internal data class Import(val importer: String, val targets: List<String>, val refs: ValueRefs)

    /** Null when <file>.import cannot be read; empty targets when it has no remap (importer « keep »/« skip »). */
    internal fun importOf(imp: File): Import? = importOf(snap(imp, follow = true, max = IMPORT_MAX))

    private const val IMPORT_MAX = 1_000_000L

    private fun importOf(imp: Snap): Import? {
        val text = imp.text ?: return null
        val targets = ArrayList<String>()
        val paths = ArrayList<String>()
        val cannot = ArrayList<String>()
        var importer = ""
        for ((key, value) in (checkedSettings(text, importFile = true) ?: return null)) {
            val r = valueRefs(value)
            paths += r.paths
            cannot += r.cannot
            val q = QUOTED.matchEntire(value)?.groupValues?.get(1)?.let { unescape(it) }
            when {
                key == "remap/importer" -> importer = q.orEmpty()
                key == "remap/path" || key.startsWith("remap/path.") -> if (q != null) targets += q else cannot += "$key=$value"
            }
        }
        return Import(importer, targets, ValueRefs(paths, cannot))
    }

    /**
     * R7 (critic R6 MUST 1): what one settings or .import value makes Godot load while it parses it — every
     * Resource("…") path (and the second path Godot also takes) — and what cannot be followed: Resource( without a
     * literal, ExtResource(/SubResource( outside a resource file, an Object(…) whose "script" is not null. Strings are
     * consumed whole, so these words inside a string never count. Godot's own input events carry "script":null.
     */
    internal class ValueRefs(val paths: List<String>, val cannot: List<String>)

    internal fun valueRefs(value: String): ValueRefs {
        val paths = ArrayList<String>()
        val cannot = ArrayList<String>()
        var obj = false
        var scripted = false
        for (m in VALUE.findAll(value)) {
            val s = m.value
            when {
                s.startsWith("Resource") -> {
                    val a = m.groups[1]?.value
                    if (a == null) cannot += "Resource(…)" else {
                        paths += unescape(a)
                        m.groups[2]?.value?.let { paths += unescape(it) }
                    }
                }
                s.startsWith("ExtResource") || s.startsWith("SubResource") -> cannot += s.substringBefore('(') + "(…)"
                s.startsWith("Object") -> obj = true
                m.groups[3] != null -> if (m.groups[4] == null) scripted = true
            }
        }
        if (obj && scripted) cannot += "Object(… \"script\": …)"
        return ValueRefs(paths, cannot)
    }

    /** Back-compat for the R6 tests: the remap targets, empty without .import, null when unreadable. */
    internal fun importRemaps(file: File): List<String>? {
        val imp = File(file.path + ".import")
        return if (!imp.exists()) emptyList() else importOf(imp)?.targets
    }

    /** A remap target that is Godot's own imported data for [importer]: in res://.godot/imported/, its importer's extension. */
    internal fun isImportedData(importer: String, target: String): Boolean {
        val want = IMPORTER_OUT[importer] ?: return false
        if (!target.startsWith("res://.godot/imported/")) return false
        val rest = target.removePrefix("res://.godot/imported/")
        if (rest.isEmpty() || rest.contains('/') || rest.contains('\\') || rest.contains("..") || rest.any { it.code < 0x20 }) return false
        return rest.substringAfterLast('.', "").lowercase() == want
    }

    /** Imported RSRC/RSCC resources are executable containers until their headers and properties have been checked. */
    internal fun safeImportedResource(file: File, importer: String): Boolean = GodotBinaryHeader.safe(file, importer)

    /** R8b: the same check on the bytes the [Pin] holds, so what is judged is exactly what is pinned. */
    private fun safeImported(s: Snap, importer: String): Boolean = s.kind == 'F' && s.bytes != null && GodotBinaryHeader.safe(s.bytes, importer)

    /** Plain source data: loading it runs nothing (fonts, images, gettext, text). */
    private val DATA = setOf("ttf", "otf", "woff", "woff2", "pfb", "pfm", "fnt", "fontdata", "png", "jpg", "jpeg", "webp", "svg", "bmp",
        "tga", "hdr", "exr", "ktx", "ktx2", "dds", "po", "pot", "mo", "csv", "json", "txt", "wav", "ogg", "mp3")

    /**
     * Fail closed on Godot's non-canonical spelling instead of guessing at its character-level key parser. A generated
     * multiline Variant is one value (Godot writes input maps and import metadata this way). Anything else, including
     * a swallowed key, a second value, an open quote, duplicate import path or an import key before [remap], is invalid.
     */
    internal fun checkedSettings(text: String, importFile: Boolean = false): List<Pair<String, String>>? {
        val out = ArrayList<Pair<String, String>>()
        var section = ""
        var hasSection = false
        val paths = HashSet<String>()
        val lines = text.split('\n')
        var i = 0
        while (i < lines.size) {
            val line = lines[i++].removeSuffix("\r")
            val t = line.trim()
            if (t.isEmpty() || t.startsWith(";")) continue
            val sec = SECTION.matchEntire(t)
            if (sec != null && line == t) { section = sec.groupValues[1]; hasSection = true; continue }
            val kv = KEYVAL.matchEntire(line)
            val quoted = if (kv == null && section == "input" && !importFile) INPUT_KEYVAL.matchEntire(line) else null
            if (kv == null && quoted == null || importFile && !hasSection) return null
            val key = if (quoted == null) kv!!.groupValues[1] else {
                val encoded = quoted.groupValues[1]
                val decoded = decodeInputKey(encoded) ?: return null
                if (decoded.none { it.code < 33 || it.code > 126 || it in "=\";[]" }) return null
                if (encoded != decoded.replace("\\", "\\\\").replace("\"", "\\\"")) return null
                decoded
            }
            val full = if (section.isEmpty()) key else "$section/$key"
            if (importFile && section == "remap" && (key == "path" || key.startsWith("path.")) && !paths.add(key)) return null
            var value = (kv ?: quoted!!).groupValues[2]
            if (value.isEmpty()) return null
            var state = variantState(value)
            while (state == 0 && i < lines.size) {
                value += "\n" + lines[i++].removeSuffix("\r")
                state = variantState(value)
            }
            if (state != 1) return null
            out += full to value.trim()
        }
        return out
    }

    private fun decodeInputKey(encoded: String): String? {
        val out = StringBuilder()
        var i = 0
        while (i < encoded.length) {
            if (encoded[i] != '\\') { out.append(encoded[i++]); continue }
            if (i + 1 == encoded.length || encoded[i + 1] != '\\' && encoded[i + 1] != '"') return null
            out.append(encoded[i + 1]); i += 2
        }
        return out.toString().takeIf { it.isNotEmpty() }
    }

    /** -1 invalid, 0 incomplete (only an open string/compound may continue), 1 one complete Variant. */
    private fun variantState(s: String): Int {
        val stack = ArrayList<Char>()
        var quoted = false
        var start = true
        var ended = false
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c == '\\') { if (i + 1 >= s.length) return 0; i += 2; continue }
                if (c == '"') { quoted = false; if (stack.isEmpty()) ended = true }
                i++; continue
            }
            if (ended) {
                if (c == ';') return 1
                if (!c.isWhitespace()) return -1
                i++; continue
            }
            if (c == '"') { quoted = true; start = false; i++; continue }
            // Godot treats ';' as a comment even inside a compound. Editor files do not write such comments;
            // refusing them avoids drifting past a live Resource/path line while a stray quote is ignored by Godot.
            if (c == ';') return if (stack.isEmpty() && !start) 1 else -1
            if (c == '(' || c == '[' || c == '{') {
                stack.add(when (c) { '(' -> ')'; '[' -> ']'; else -> '}' }); start = false; i++; continue
            }
            if (c == ')' || c == ']' || c == '}') {
                if (stack.isEmpty() || stack.removeAt(stack.lastIndex) != c) return -1
                if (stack.isEmpty()) ended = true
                i++; continue
            }
            if (stack.isEmpty() && c.isWhitespace()) {
                if (!start) ended = true
                i++; continue
            }
            if (c.code < 0x20 && c != '\n' && c != '\t') return -1
            start = false
            i++
        }
        return if (quoted || stack.isNotEmpty()) 0 else if (start) -1 else 1
    }

    /** Legacy view for tests and callers that do not make a safety decision. */
    internal fun settings(text: String): List<Pair<String, String>> = checkedSettings(text).orEmpty()

    /** Back-compat view: the autoload settings ([name, value]) of project.godot then override.cfg. */
    fun entries(projectDir: File): List<Pair<String, String>> =
        listOf("project.godot", "override.cfg").map { File(projectDir, it) }.filter { it.isFile }
            .flatMap { settings(it.readText()) }.filter { it.first.substringBefore('.').startsWith("autoload/") }

    /**
     * [exeDir] = the folder of the Godot binary: Godot also reads an override.cfg there (Outlaw never writes one, so one
     * there is a file nobody checked).
     */
    fun preflight(projectDir: File, exeDir: File? = null): Verdict = pinnedPreflight(projectDir, exeDir).verdict

    /** [preflight] plus the [Pin] of everything it read, for the engine to re-read right before and after Godot starts. */
    fun pinnedPreflight(projectDir: File, exeDir: File? = null): Pinned {
        val pin = Pin()
        return Pinned(preflight(projectDir, exeDir, pin), pin)
    }

    private fun preflight(projectDir: File, exeDir: File?, pin: Pin): Verdict {
        val unresolved = ArrayList<String>()
        val roots = ArrayList<String>()
        pin.observe("root", PIN_ROOT) { projectDir.canonicalPath.let { it to it } }
        val uids by lazy { pin.observe("uids", PIN_UIDS) { uidMap(projectDir).let { digestOf(it) to it } } }
        val cache by lazy { pin.observe("uid_cache", "res://.godot/uid_cache.bin") { uidCache(projectDir).let { digestOf(it) to it } } }
        if (pin.read(File(projectDir, "project.binary"), "res://project.binary").exists) unresolved += "res://project.binary"
        // R7 (critic R6 NIT 1): named by where Godot reads it inside Outlaw's Linux, never by its Android-side path.
        if (exeDir != null && pin.read(File(exeDir, "override.cfg"), EXE_OVERRIDE).exists) unresolved += EXE_OVERRIDE
        pin.read(File(projectDir, ".godot/extension_list.cfg"), "res://.godot/extension_list.cfg")
            .takeIf { it.isFile && it.text?.isNotBlank() != false }?.let { unresolved += "res://.godot/extension_list.cfg" }
        for (name in listOf("project.godot", "override.cfg")) {
            val s = pin.read(File(projectDir, name), "res://$name")
            if (!s.isFile) continue
            val safeSettings = checkedSettings(s.text ?: "\u0000")
            if (safeSettings == null) { unresolved += "res://$name (settings syntax)"; continue }
            for ((key, value) in safeSettings) {
                val base = key.substringBefore('.')
                // R7 (critic R6 MUST 1): Godot parses EVERY value with its Variant parser. On 4.7.2 a Resource(…) or an
                // Object(…) with a script in project.godot / override.cfg made Godot refuse the whole file (no loader is
                // registered yet), so nothing ran; checked anyway, as defence in depth against another Godot build.
                val refs = valueRefs(value)
                for (p in refs.paths) resolveAll(p, uids, cache)?.let { roots += it } ?: run { unresolved += "$key=Resource($p)" }
                for (c in refs.cannot) unresolved += "$key=$c"
                when {
                    base.startsWith("autoload/") -> {
                        val q = QUOTED.matchEntire(value)
                        if (q == null) { unresolved += "$key=$value"; continue }
                        val raw = unescape(q.groupValues[1]).removePrefix("*")
                        resolveAll(raw, uids, cache)?.let { roots += it } ?: run { unresolved += "$key=$raw" }
                    }
                    base == OVERRIDE_SETTING -> if (value != "\"\"") unresolved += "$key=$value"
                    base in START_RES -> for (m in QUOTED.findAll(value)) {
                        val raw = unescape(m.groupValues[1])
                        if (raw.isEmpty()) continue
                        // R6 fix round (critic R6 MUST 2): a « data » value too: Godot loads it through its .import remap.
                        resolveAll(raw, uids, cache)?.let { roots += it } ?: run { unresolved += "$key=$raw" }
                    }
                }
            }
        }
        if (roots.isEmpty() && unresolved.isEmpty()) return Verdict.Clean
        val classes by lazy {
            pin.observe("classes", PIN_CLASSES) { classMap(projectDir).let { digestOf(it) to it } }
                .also { if (it == null) unresolved += "res://.godot/global_script_class_cache.cfg" }.orEmpty()
        }
        val flagged = ArrayList<Checked>()
        val seen = HashSet<String>()
        val todo = ArrayDeque(roots)
        while (todo.isNotEmpty()) {
            val cur = todo.removeLast()
            if (!seen.add(cur)) continue
            if (seen.size > WALK_MAX) { unresolved += "more than $WALK_MAX files"; break }
            val file = pin.observe("of:$cur", cur) { fileOf(projectDir, cur).let { (it?.path ?: "-") to it } }
            if (file == null) { unresolved += cur; continue }   // a link, or not a regular file
            val ext = cur.substringAfterLast('.', "").lowercase()
            if (ext == "translation") {
                if (!safeImported(pin.read(file, cur, follow = false, max = GodotBinaryHeader.MAX_BYTES.toLong()), "csv_translation")) unresolved += cur
                continue
            }
            if (ext in BINARY) { unresolved += cur; continue }   // Godot can load it; the check cannot read it
            if (ext !in WALKED && ext !in SHADER_TEXT) {
                // R6/R7 (critic R6 MUST 2, run on 4.7.2: an autoload .png and a custom font .ttf whose .import remaps
                // to a .tres with a script both ran it at start, and so did a remap to res://.godot/imported/x.tres):
                // Godot loads any other file through <file>.import. Each [remap] target must be Godot's own imported
                // data for the importer named there; anything else is walked or cannot be followed. No .import: plain
                // data only (Godot has no loader for anything else), so an unknown extension cannot be checked.
                val imp = pin.read(File(file.path + ".import"), "$cur.import", max = IMPORT_MAX)
                if (!imp.exists) { if (ext !in DATA) unresolved += cur; continue }
                val info = importOf(imp)
                if (info == null) { unresolved += "$cur.import"; continue }
                for (t in info.targets) {
                    if (isImportedData(info.importer, t)) {
                        val kind = t.substringAfterLast('.')
                        if (kind in setOf("fontdata", "sample", "oggvorbisstr", "mp3str", "translation")) {
                            val imported = pin.observe("of:$t", t) { fileOf(projectDir, t).let { (it?.path ?: "-") to it } }
                            val bytes = imported?.let { pin.read(it, t, follow = false, max = GodotBinaryHeader.MAX_BYTES.toLong()) }
                            if (bytes == null || !safeImported(bytes, info.importer)) unresolved += "$cur.import → $t"
                        }
                        continue
                    }
                    val subs = resolveAll(t, uids, cache)
                    if (subs == null) unresolved += "$cur.import → $t" else subs.forEach { todo.addLast(it) }
                }
                for (p in info.refs.paths) {
                    val subs = resolveAll(p, uids, cache)
                    if (subs == null) unresolved += "$cur.import → Resource($p)" else subs.forEach { todo.addLast(it) }
                }
                for (c in info.refs.cannot) unresolved += "$cur.import → $c"
                continue
            }
            val read = pin.read(file, cur, follow = false)
            val bytes = read.bytes
            if (read.kind != 'F' || bytes == null) { unresolved += cur; continue }   // swapped for a link, or unreadable
            val text = String(bytes, Charsets.UTF_8)
            val hits = GodotScriptRisk.hits(text)
            if (hits.isNotEmpty()) flagged += Checked(cur, text, sha256(bytes), hits.map { it.kind }.toSortedSet(), hits)
            if (ext !in WALKED) continue
            for ((raw, soft) in refs(text, ext, classes)) {
                if (raw.isEmpty()) continue
                val subs = resolveAll(raw, uids, cache)
                if (subs == null) { if (!soft) unresolved += raw; continue }
                for (sub in subs) todo.addLast(sub)   // R6 fix round: every reference, data included (its .import is read)
            }
        }
        return when {
            unresolved.isNotEmpty() -> Verdict.Unresolved(unresolved.distinct())
            flagged.isNotEmpty() -> Verdict.Flagged(flagged)
            else -> Verdict.Clean
        }
    }

    /**
     * [raw, soft]: soft = a tag's uid= that may not resolve (its path= stands for it), as in the bridge's _deps_of.
     * Scenes/resources: path=/uid=/instance_placeholder= in every tag (a tag holding an array is read too, and every
     * [ext_resource line on its own), plus the code of every script built into them (script/source, un-escaped).
     * Scripts: [codeRefs]. A reference this check cannot follow comes back as text that is not a res:// path, so it is
     * unresolved (asks, nothing approvable).
     */
    internal fun refs(text: String, ext: String, classes: Map<String, Set<String>>): List<Pair<String, Boolean>> {
        val out = ArrayList<Pair<String, Boolean>>()
        if (ext == "tscn" || ext == "tres") {
            for (tag in TAG.findAll(text) + EXT_LINE.findAll(text)) for (m in ATTR.findAll(tag.value)) out += unescape(m.groupValues[2]) to (m.groupValues[1] == "uid")
            for (m in EMBED.findAll(text)) codeRefs(unescape(m.groupValues[1]), classes, out)
        } else codeRefs(text, classes, out)
        return out
    }

    /**
     * References in GDScript [src]: extends / preload / load / ResourceLoader.load* / load_threaded_request with a literal in
     * any spelling Godot accepts ("…", '…', r"…", R'…', triple quotes), preload(NAME) through a same-file
     * `const NAME = <one literal>`, and every identifier naming a class_name global. A preload whose argument is anything
     * else (an expression, an unknown name, a const built by an expression) is returned as "preload(…)": it cannot be
     * followed, and preload compiles its target as soon as this script loads. A computed load(…) runs only when called
     * and is not followed (the honest limit of a text check; see the bridge header).
     */
    private fun codeRefs(src: String, classes: Map<String, Set<String>>, out: MutableList<Pair<String, Boolean>>) {
        val norm = GodotScriptRisk.normalize(src)
        val t = norm.text
        for (h in HEAD.findAll(t)) {
            val (lit, end) = literalAt(t, h.range.last + 1) ?: continue
            if (!h.value.startsWith("extends") && CALL_END.matchAt(t, end) == null) continue
            out += lit to false
        }
        for (m in PRELOAD.findAll(norm.code)) {
            if (m.groupValues[1].isNotEmpty()) continue
            val name = m.groupValues[2]
            out += ((if (name.isEmpty()) null else constLiteral(t, name)) ?: "preload(${name.ifEmpty { "…" }})") to false
        }
        if (classes.isNotEmpty()) {
            for (w in IDENT.findAll(norm.code).map { it.value }.toSet()) classes[w]?.forEach { out += it to false }
        }
    }

    /** The literal at [i] in GDScript text: its value (escapes applied unless raw) and the index after it; null if none. */
    private fun literalAt(t: String, i: Int): Pair<String, Int>? {
        val m = LIT.matchAt(t, i) ?: return null
        val raw = m.value[0] == 'r' || m.value[0] == 'R'
        val body = if (raw) m.value.substring(1) else m.value
        val q = if (body.startsWith("\"\"\"") || body.startsWith("'''")) 3 else 1
        val inner = body.substring(q, body.length - q)
        return (if (raw) inner else unescape(inner)) to m.range.last + 1
    }

    /** The value of `const NAME = <one literal>` in [t] (any type annotation), or null when it is anything else. */
    private fun constLiteral(t: String, name: String): String? {
        val d = Regex("""\bconst\s+${Regex.escape(name)}\b[^=\n]*=\s*""").find(t) ?: return null
        val (lit, end) = literalAt(t, d.range.last + 1) ?: return null
        return lit.takeIf { CONST_TAIL.matchAt(t, end) != null }
    }

    /** A clean res:// path, or null: outside res://, "..", ".", ":", "\\", res://.godot/, or a uid not naming exactly one file. */
    internal fun resolve(raw: String, uids: Map<String, Set<String>>): String? {
        val p = if (raw.startsWith("uid://")) uids[raw]?.singleOrNull() ?: return null else raw
        if (!p.startsWith("res://")) return null
        val rest = p.removePrefix("res://")
        if ('\\' in rest || ':' in rest || rest.any { it.code < 0x20 || it.code == 0x7f }) return null
        val parts = rest.split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty() || parts.any { it == ".." || it == "." } || parts[0] == ".godot") return null
        return "res://" + parts.joinToString("/")
    }

    /**
     * Every clean res:// path [raw] can name at start, or null when one of them cannot be followed. A uid:// is looked up
     * in the sidecars/headers AND in Godot's .godot/uid_cache.bin (the one a running game uses); where they disagree both
     * files are walked. Null when the cache cannot be read, a sidecar uid names two files, or nothing names the uid.
     */
    internal fun resolveAll(raw: String, uids: Map<String, Set<String>>, cache: Map<String, String>?): List<String>? {
        if (!raw.startsWith("uid://")) return resolve(raw, uids)?.let { listOf(it) }
        if (cache == null) return null
        val side = uids[raw].orEmpty()
        if (side.size > 1) return null
        val all = (side + listOfNotNull(cache[raw])).distinct()
        if (all.isEmpty()) return null
        return all.map { resolve(it, uids) ?: return null }
    }

    /** Godot's text form of a uid (ResourceUID::id_to_text: base 34, a–y then 0–8). */
    internal fun idToText(id: Long): String {
        if (id < 0) return "uid://<invalid>"
        val b = StringBuilder()
        var v = id
        do { val c = (v % 34).toInt(); b.append(if (c < 25) 'a' + c else '0' + (c - 25)); v /= 34 } while (v != 0L)
        return "uid://" + b.reverse()
    }

    /**
     * .godot/uid_cache.bin as Godot 4.7.2 writes it (u32 count, then per entry i64 id, u32 length, UTF-8 path; checked
     * against a cache the real binary wrote): uid -> path. Empty when there is none, null when it cannot be read whole.
     */
    internal fun uidCache(projectDir: File): Map<String, String>? {
        val f = File(projectDir, ".godot/uid_cache.bin")
        if (!f.exists()) return emptyMap()
        if (!f.isFile || java.nio.file.Files.isSymbolicLink(f.toPath()) || f.length() > 16L * 1024 * 1024) return null
        val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (b.remaining() < 4) return null
        val n = b.int
        if (n < 0 || n > 1_000_000) return null
        val out = HashMap<String, String>()
        repeat(n) {
            if (b.remaining() < 12) return null
            val id = b.long
            val len = b.int
            if (len < 0 || len > 4096 || len > b.remaining()) return null
            val p = ByteArray(len).also { b.get(it) }
            out[idToText(id)] = String(p, Charsets.UTF_8)
        }
        return if (b.hasRemaining()) null else out
    }

    /** The project file for a res:// path, or null when it is missing, not a regular file, or reached through a link. */
    private fun fileOf(projectDir: File, path: String): File? {
        var cur = projectDir.canonicalFile
        for (part in path.removePrefix("res://").split('/')) {
            val next = File(cur, part)
            if (java.nio.file.Files.isSymbolicLink(next.toPath())) return null
            cur = next
        }
        return cur.takeIf { it.isFile }
    }

    /** uid:// -> the files that claim it: .uid sidecars, scene/resource headers, .import files. */
    internal fun uidMap(projectDir: File): Map<String, Set<String>> {
        val out = HashMap<String, MutableSet<String>>()
        val root = projectDir.canonicalFile
        root.walkTopDown().onEnter { it == root || !(it.name == ".godot" || java.nio.file.Files.isSymbolicLink(it.toPath())) }
            .filter { it.isFile }.take(WALK_MAX * 4).forEach { f ->
                val rel = "res://" + f.relativeTo(root).invariantSeparatorsPath
                when (f.extension.lowercase()) {
                    "uid" -> f.readText().trim().takeIf { it.startsWith("uid://") }?.let { out.getOrPut(it) { HashSet() } += rel.removeSuffix(".uid") }
                    "tscn", "tres" -> f.useLines { ls -> ls.firstOrNull { it.isNotBlank() } }?.let { h -> HEADER_UID.find(h)?.let { out.getOrPut(it.groupValues[1]) { HashSet() } += rel } }
                    "import" -> Regex("""(?m)^uid\s*=\s*"(uid://[^"]*)"""").find(f.readText())?.let { out.getOrPut(it.groupValues[1]) { HashSet() } += rel.removeSuffix(".import") }
                }
            }
        return out
    }

    /**
     * class_name -> every script Godot may load for it: each project .gd that declares it (both when two do: a backup
     * copy is walked rather than refused) plus Godot's own .godot/global_script_class_cache.cfg (what a running game
     * uses). Null when that cache exists but cannot be read (an entry without class or path).
     */
    internal fun classMap(projectDir: File): Map<String, Set<String>>? {
        val found = HashMap<String, MutableSet<String>>()
        val root = projectDir.canonicalFile
        root.walkTopDown().onEnter { it == root || !(it.name == ".godot" || java.nio.file.Files.isSymbolicLink(it.toPath())) }
            .filter { it.isFile && it.extension == "gd" }.take(WALK_MAX).forEach { f ->
                for (m in CLASS_NAME.findAll(GodotScriptRisk.normalize(f.readText()).code)) {
                    found.getOrPut(m.groupValues[1]) { HashSet() } += "res://" + f.relativeTo(root).invariantSeparatorsPath
                }
            }
        val cache = File(projectDir, ".godot/global_script_class_cache.cfg")
        if (cache.exists()) {
            if (!cache.isFile || java.nio.file.Files.isSymbolicLink(cache.toPath())) return null
            for (d in Regex("""\{[^{}]*\}""").findAll(cache.readText())) {
                val cls = Regex(""""class"\s*:\s*&?"((?:[^"\\]|\\.)*)"""").find(d.value)?.groupValues?.get(1)
                val path = Regex(""""path"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(d.value)?.groupValues?.get(1)
                if (cls == null || path == null) return null
                found.getOrPut(unescape(cls)) { HashSet() } += unescape(path)
            }
        }
        return found
    }

    /** Godot's Unicode string escapes. Unknown/malformed escapes retain their slash so resolve() fails closed. */
    private fun unescape(s: String): String {
        if ('\\' !in s) return s
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] != '\\' || i + 1 >= s.length) { out.append(s[i++]); continue }
            val n = s[i + 1]
            if (n == 'u' || n == 'U') {
                val digits = if (n == 'u') 4 else 6
                val end = i + 2 + digits
                val hex = if (end <= s.length) s.substring(i + 2, end) else ""
                val cp = hex.takeIf { it.length == digits && it.all { ch -> ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F' } }
                    ?.toIntOrNull(16)
                if (cp != null && Character.isValidCodePoint(cp) && cp !in 0xD800..0xDFFF) {
                    out.appendCodePoint(cp); i = end; continue
                }
                out.append('\\'); i++; continue
            }
            when (n) {
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'b' -> out.append('\b')
                'f' -> out.append('\u000c')
                '\\', '"', '\'' -> out.append(n)
                else -> { out.append('\\'); i++; continue }
            }
            i += 2
        }
        return out.toString()
    }

    private fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
}
