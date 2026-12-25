/*
 * Portions adapted from OpenAI Codex (https://github.com/openai/codex, codex-rs/skills/src/parser.rs and the
 * `agents/openai.yaml` policy read by codex-rs/skills, main of 2026-10-31), Copyright 2025 OpenAI, licensed under the
 * Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0). Ported to Kotlin and changed for Outlaw:
 * a hand-written reader of the small YAML subset SKILL.md front matter uses (no YAML library), and a skill with no
 * description keeps Outlaw's older fallback (the first line of its body) instead of being refused. See THIRD_PARTY_NOTICES.
 */
package com.jarves.mh.outlaw.ux

import java.io.File

/**
 * The front matter of a `SKILL.md` (Agent Skills / Codex format): `name`, `description` and `metadata.short-description`,
 * with Codex's rules — values folded to one line, a name of at most [MAX_NAME_LEN] characters, quoted strings, block
 * scalars (`|`, `>`), and prose such as `description: Build for AWS: ECS` read as one value (Codex's colon repair).
 */
object SkillFrontMatter {
    const val MAX_NAME_LEN = 64

    data class Parsed(val name: String, val description: String, val shortDescription: String?, val body: String)

    /** Null when the name is too long (Codex refuses that skill); [defaultName] is the folder's name. */
    fun parse(contents: String, defaultName: String): Parsed? {
        val text = contents.removePrefix("\uFEFF").replace("\r\n", "\n")
        val (front, body) = split(text)
        val map = if (front == null) emptyMap() else read(front)
        val name = map["name"]?.let(::oneLine)?.takeIf { it.isNotEmpty() } ?: defaultName
        if (name.isEmpty() || name.codePointCount(0, name.length) > MAX_NAME_LEN) return null
        val description = map["description"]?.let(::oneLine).orEmpty()
            .ifEmpty { body.lineSequence().map { it.trim().trimStart('#').trim() }.firstOrNull { it.isNotEmpty() }?.take(120).orEmpty() }
        val short = map["metadata.short-description"]?.let(::oneLine)?.takeIf { it.isNotEmpty() }
        return Parsed(name, description, short, body)
    }

    /**
     * Codex's `agents/openai.yaml` `policy.allow_implicit_invocation`: false means the skill runs only when the person
     * names it (`$name`), so it is not offered for the model to pick on its own. Absent or unreadable = allowed.
     */
    fun allowsImplicit(skillDir: File): Boolean = runCatching {
        val f = File(skillDir, "agents/openai.yaml")
        if (!f.isFile || f.length() > 64 * 1024) return true
        read(f.readText())["policy.allow_implicit_invocation"]?.trim()?.lowercase() != "false"
    }.getOrDefault(true)

    /** (front matter, body); the front matter is null when the file does not open with a `---` line closed by another. */
    internal fun split(text: String): Pair<String?, String> {
        val lines = text.split('\n')
        if (lines.firstOrNull()?.trim() != "---") return null to text
        val close = (1 until lines.size).firstOrNull { lines[it].trim() == "---" } ?: return null to text
        if (close == 1) return null to text
        return lines.subList(1, close).joinToString("\n") to lines.drop(close + 1).joinToString("\n").trimStart('\n')
    }

    /** Top-level and one-level-nested (`parent.child`) scalar values of a small YAML mapping. */
    internal fun read(yaml: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val lines = yaml.split('\n')
        var parent: String? = null
        var parentIndent = -1
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.isBlank() || line.trimStart().startsWith("#")) { i++; continue }
            val indent = line.length - line.trimStart(' ').length
            if (parent != null && indent <= parentIndent) parent = null
            val m = KEY.matchEntire(line.trimEnd())
            if (m == null) { i++; continue }
            val key = m.groupValues[1].trim().trim('"', '\'').lowercase()
            val raw = m.groupValues[2]
            val full = if (parent != null) "$parent.$key" else key
            val value = raw.trim()
            if (value.isEmpty()) {
                // A nested mapping (`metadata:` then indented keys); only one level is read.
                if (parent == null) { parent = key; parentIndent = indent }
                i++
                continue
            }
            if (value.startsWith("|") || value.startsWith(">")) {
                val folded = value.startsWith(">")
                val block = ArrayList<String>()
                var j = i + 1
                var blockIndent = -1
                while (j < lines.size) {
                    val l = lines[j]
                    val li = l.length - l.trimStart(' ').length
                    if (l.isNotBlank() && li <= indent) break
                    if (l.isNotBlank() && blockIndent < 0) blockIndent = li
                    block += if (blockIndent >= 0 && l.length >= blockIndent) l.substring(blockIndent) else l.trim()
                    j++
                }
                out[full] = if (folded) block.joinToString(" ") { it.trim() }.trim() else block.joinToString("\n").trim()
                i = j
                continue
            }
            out[full] = scalar(value)
            i++
        }
        return out
    }

    private fun scalar(v: String): String = when {
        v.length >= 2 && v.startsWith("'") && v.endsWith("'") -> v.substring(1, v.length - 1).replace("''", "'")
        v.length >= 2 && v.startsWith("\"") && v.endsWith("\"") -> v.substring(1, v.length - 1).replace("\\\"", "\"").replace("\\n", " ").replace("\\\\", "\\")
        // A trailing ` # comment` is YAML's; a `#` inside prose (`C#`) is kept, as Codex's repair does.
        else -> v.replace(Regex("""\s+#.*$"""), "")
    }

    /** Codex's sanitize_single_line: every run of whitespace becomes one space. */
    fun oneLine(s: String): String = s.split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

    private val KEY = Regex("""^\s*([A-Za-z0-9_"'][A-Za-z0-9_.\-"' ]*?)\s*:(?:\s+(.*)|\s*)$""")
}
