package com.jarves.mh.harness

import com.jarves.mh.atelier.StudioWorkspace
import com.jarves.mh.hooks.ApprovalGuard
import com.jarves.mh.hooks.ApprovalProtocol
import com.jarves.mh.hooks.HooksJson
import org.json.JSONArray
import org.json.JSONObject

/**
 * v22-dupimg (Guest 2026-10-26 10:34, « 20 fichiers modifiés » for one dog picture, starting with `.agents/hooks.json`
 * then HISTORY.md « nouveau »): what the APP writes in the person's project is not the person's change. The diff card
 * neither lists nor counts it, and its Annuler / Tout défaire never touches it ([TurnCheckpoints] leaves it out when it
 * records a turn; [forPerson] filters cards saved before that).
 *
 * Only what the app itself writes (critic R1 S7): everything else an agent edits — the person's AGENTS.md / GEMINI.md
 * rule files, a changelog called HISTORY.md, the project's own hooks, `.gemini/settings.json`, `.codex/config.toml` —
 * stays on the card, reviewable, with its per-file Annuler.
 *  - `.outlaw-harness/` ([StudioWorkspace.IN_PROJECT]): the Studio folder rewritten in the running project (MANIFEST.md,
 *    HISTORY.md, STATUS.md, bin/, live/, harness/…), at any depth;
 *  - `.outlaw/`: attachments and app state, at any depth;
 *  - `.agents/hooks.json` at the project root, only when the edit is Outlaw's managed approval hook
 *    ([ApprovalProtocol.HOOK_NAME]) installed exactly as the app writes it, and nothing else ([isAppOnlyEdit]).
 */
object AgentInternalPaths {
    val DIRS: Set<String> = setOf(".outlaw", StudioWorkspace.IN_PROJECT)
    const val AGY_HOOKS = ".agents/hooks.json"

    private fun normal(path: String) = path.replace('\\', '/').trim().removePrefix("./").trimStart('/')

    /** A path inside a folder only the app writes (by path alone: no content needed, for cards saved before). */
    fun isInternal(path: String): Boolean {
        val p = normal(path)
        if (p.isEmpty()) return false
        val parts = p.split('/')
        return parts.dropLast(1).any { it in DIRS } || (parts.size == 1 && parts[0] in DIRS)
    }

    /**
     * Whether a turn's change of [path] is the app's alone: [isInternal], or `.agents/hooks.json` whose content outside
     * the managed approval hook is the same before and after, AND whose managed hook is either exactly the one the app
     * installs for [slug] after the turn ([ApprovalGuard.expectedRule], written by [HooksJson.addAsHook]) or absent both
     * before and after (critic R2 S-A). A turn that removes, disables or rewrites the managed hook is the person's edit:
     * the diff card is their audit trail, and Libre asks nothing. A file that is not JSON (a merge conflict), a stored
     * copy that cannot be read ([before] / [after] throw), or an unknown [slug] is always shown. [before] / [after] are
     * read only for that one path (null = absent).
     */
    fun isAppOnlyEdit(path: String, slug: String?, before: () -> ByteArray?, after: () -> ByteArray?): Boolean {
        if (isInternal(path)) return true
        if (normal(path) != AGY_HOOKS) return false
        return runCatching {
            val b = parse(before()) ?: return false
            val a = parse(after()) ?: return false
            val managedBefore = b.opt(ApprovalProtocol.HOOK_NAME)
            val managedAfter = a.opt(ApprovalProtocol.HOOK_NAME)
            val appsHook = when {
                managedAfter == null -> managedBefore == null
                slug.isNullOrBlank() -> false
                else -> canonical(managedAfter) == expectedHook(slug)
            }
            if (!appsHook) return false
            b.remove(ApprovalProtocol.HOOK_NAME)
            a.remove(ApprovalProtocol.HOOK_NAME)
            canonical(b) == canonical(a)
        }.getOrDefault(false)
    }

    /** A stored copy of a file that exists but cannot be read: never compared as absent (critic R2 NIT). */
    class Unreadable(path: String) : java.io.IOException("stored copy of $path cannot be read")

    /** The managed hook exactly as the app writes it for [slug] (the shape [ApprovalGuard.install] saves). */
    private fun expectedHook(slug: String): String =
        canonical(JSONObject().also { HooksJson.addAsHook(it, "p", ApprovalProtocol.HOOK_NAME, ApprovalGuard.expectedRule(slug)) }.opt(ApprovalProtocol.HOOK_NAME))

    /** A hooks.json; an absent or empty file is `{}`, null when not JSON. */
    private fun parse(bytes: ByteArray?): JSONObject? {
        val text = bytes?.toString(Charsets.UTF_8).orEmpty()
        if (text.isBlank()) return JSONObject()
        return runCatching { JSONObject(text) }.getOrNull()
    }

    /** Key-sorted text of a JSON value (Android's org.json has no `similar`). */
    private fun canonical(v: Any?): String = when (v) {
        is JSONObject -> v.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { k -> JSONObject.quote(k) + ":" + canonical(v.opt(k)) }
        is JSONArray -> (0 until v.length()).joinToString(",", "[", "]") { canonical(v.opt(it)) }
        is String -> JSONObject.quote(v)
        null, JSONObject.NULL -> "null"
        is Number -> v.toDouble().let { d -> if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString() }
        else -> v.toString()
    }
}

/** The changes the person made the agent do: [TurnChanges] without the app's own files ([AgentInternalPaths]). */
fun TurnChanges.forPerson(): TurnChanges =
    if (files.none { AgentInternalPaths.isInternal(it.path) }) this else copy(files = files.filterNot { AgentInternalPaths.isInternal(it.path) })
