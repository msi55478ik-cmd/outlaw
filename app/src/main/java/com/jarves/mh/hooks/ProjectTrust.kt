package com.jarves.mh.hooks

import java.io.File
import java.security.MessageDigest

/**
 * FL4 minor 9: hooks that come with the project (its `.agents/hooks.json`, e.g. a SessionStart
 * `./scripts/annonce.sh`) run as soon as agy starts, before any tool call, so the approval hook never sees
 * them. A freshly cloned repo would run its code unasked. The person trusts a project's hooks once; any
 * change to them (a pull, a checkout) asks again. Hooks the person adds in Outlaw are trusted as written.
 * Outlaw's own managed approval hook is not part of the fingerprint. (agy 1.3.4 has no per-project MCP
 * config, so project hooks are the only project-provided code that starts with agy.)
 */
object ProjectTrust {
    const val TRUST_DIR = ".outlaw/trust"
    private const val MAX_SHOWN = 300

    data class Request(val projectId: String, val slug: String, val commands: List<String>, val fingerprint: String)

    /**
     * What to show (the project's own hook commands, "SessionStart: ./scripts/annonce.sh", sorted) and what to
     * fingerprint: the whole file minus Outlaw's managed key, so a shape the list can't read still counts.
     */
    internal fun projectState(projectDir: File): Pair<List<String>, String?> {
        val f = File(projectDir, ".agents/hooks.json").takeIf { it.isFile } ?: return emptyList<String>() to null
        // Critic 5 m11: a hooks file that exists but cannot be read is not "no hooks": it asks (fail closed).
        val text = runCatching { f.readText() }.getOrElse { return listOf(UNREADABLE) to "$UNREADABLE ${f.length()}" }
            .takeIf { it.isNotBlank() } ?: return emptyList<String>() to null
        val root = runCatching { org.json.JSONObject(text) }.getOrNull() ?: return listOf(text.take(MAX_SHOWN)) to text
        root.remove(ApprovalProtocol.HOOK_NAME)
        if (root.length() == 0) return emptyList<String>() to null
        val shown = HooksJson.rules(root, "p").filter { it.command.isNotBlank() }
            .map { "${it.event.agyKey}: ${it.command}" + if (it.matcher.isNotBlank() && it.matcher != "*") " [${it.matcher}]" else "" }
            .sorted()
        val source = root.toString()
        return shown.ifEmpty { listOf(source.take(MAX_SHOWN)) } to source
    }

    fun projectHooks(projectDir: File): List<String> = projectState(projectDir).first

    /** Shown in the trust request when the project's hooks (or the check itself) could not be read. */
    const val UNREADABLE = ".agents/hooks.json: unreadable"

    /**
     * Critic 5 m11: runs [check]; an exception is never "no hooks, agy may start" but a request the
     * person answers (the turn is refused until then), naming what failed.
     */
    fun failClosed(projectId: String, slug: String, check: () -> Request?): Request? = try {
        check()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        Request(projectId, slug, listOf("$UNREADABLE (${e.javaClass.simpleName}: ${e.message.orEmpty().take(120)})"), fingerprint = "")
    }

    private fun fingerprint(source: String?): String? {
        if (source == null) return null
        val d = MessageDigest.getInstance("SHA-256").digest(source.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun trustFile(home: File, slug: String) = File(home, "$TRUST_DIR/$slug")

    /** Null when agy may start (no project hooks, or these exact hooks are trusted); else what to show. */
    fun check(home: File?, projectDir: File, projectId: String, slug: String): Request? {
        if (home == null) return null
        val (commands, source) = projectState(projectDir)
        val fp = fingerprint(source) ?: return null
        val trusted = runCatching { trustFile(home, slug).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()
        return if (trusted == fp) null else Request(projectId, slug, commands, fp)
    }

    /** Trusts the project's hooks as they are now. */
    fun trustCurrent(home: File, projectDir: File, slug: String) {
        val fp = fingerprint(projectState(projectDir).second)
        val f = trustFile(home, slug)
        if (fp == null) { f.delete(); return }
        f.parentFile?.mkdirs()
        f.writeText(fp + "\n")
    }
}
