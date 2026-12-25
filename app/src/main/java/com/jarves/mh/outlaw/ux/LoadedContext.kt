package com.jarves.mh.outlaw.ux

import java.io.File

/**
 * IDEAS-1b (5) « Ce que l'agent a chargé »: what a run of this project reads from the project folder — rule files,
 * skills, custom agents, hook rules, plugins and project MCP servers — each with where it comes from (a path relative to
 * the project, language-neutral). Read-only: it lists, it never loads or approves anything.
 */
object LoadedContext {
    enum class Kind { RULES, SKILL, AGENT, HOOK, PLUGIN, MCP }

    data class Line(val kind: Kind, val name: String, val origin: String, val active: Boolean = true)

    /** The rule files OutlawMemoryFile reads or imports (OUTLAW.md first). */
    val RULE_FILES = listOf("OUTLAW.md", "AGENTS.md", "CLAUDE.md", "GEMINI.md", ".cursorrules", ".clinerules", ".windsurfrules")

    /**
     * [guestHome]: the phone's Linux home, so a skill there shows as `~/…` (RV-v24 design MUST 2); a skill outside both
     * the project and the home (the bundled ones before Linux is installed, the global ones) shows its folder and file.
     */
    fun collect(root: File, ext: RepoExtensions, guestHome: File? = null): List<Line> {
        if (!root.isDirectory) return emptyList()
        val out = mutableListOf<Line>()
        // v24 (Codex): AGENTS.override.md replaces AGENTS.md; the AGENTS.md of sub-folders are followed too (RV-v24 design S5).
        val override = File(root, com.jarves.mh.outlaw.context.OutlawMemoryFile.AGENTS_OVERRIDE).isFile
        RULE_FILES.forEach { n ->
            val shown = if (n == "AGENTS.md" && override) com.jarves.mh.outlaw.context.OutlawMemoryFile.AGENTS_OVERRIDE else n
            if (File(root, shown).exists()) out += Line(Kind.RULES, shown, shown)
        }
        runCatching { com.jarves.mh.outlaw.context.OutlawMemoryFile.nestedAgentsFiles(root) }.getOrDefault(emptyList())
            .forEach { p -> out += Line(Kind.RULES, p, p) }
        runCatching { ext.skills(root) }.getOrDefault(emptyList()).forEach { s -> out += Line(Kind.SKILL, s.name, origin(root, guestHome, s.file)) }
        runCatching { ext.agents(root) }.getOrDefault(emptyList()).forEach { a -> out += Line(Kind.AGENT, a.name, ".outlaw/agents") }
        runCatching { ext.hooks(root) }.getOrDefault(emptyList()).forEach { h -> out += Line(Kind.HOOK, "${h.event} ${h.matcher.pattern}", ".outlaw/hooks.json") }
        val plugins = runCatching { ext.plugins(root) }.getOrDefault(emptyList())
        plugins.forEach { p -> out += Line(Kind.PLUGIN, "${p.name} ${p.version}".trim(), rel(root, p.dir), active = p.approved) }
        mcpNames(File(root, ".mcp.json")).forEach { n -> out += Line(Kind.MCP, n, ".mcp.json") }
        plugins.forEach { p -> p.mcpServers.forEach { n -> out += Line(Kind.MCP, n, rel(root, p.dir), active = p.approved) } }
        return out
    }

    internal fun mcpNames(f: File): List<String> = runCatching {
        if (!f.isFile) return emptyList()
        val servers = org.json.JSONObject(f.readText()).optJSONObject("mcpServers") ?: return emptyList()
        servers.keys().asSequence().toList().sorted()
    }.getOrDefault(emptyList())

    private fun rel(root: File, f: File): String = runCatching { f.relativeTo(root).path }.getOrDefault(f.name)

    private fun under(dir: File?, f: File): String? = runCatching {
        dir ?: return null
        val d = dir.canonicalFile
        val c = f.canonicalFile
        if (c.path.startsWith(d.path + File.separator)) c.relativeTo(d).path else null
    }.getOrNull()

    internal fun origin(root: File, guestHome: File?, f: File): String =
        under(root, f) ?: under(guestHome, f)?.let { "~/$it" } ?: listOfNotNull(f.parentFile?.name, f.name).joinToString("/")
}
