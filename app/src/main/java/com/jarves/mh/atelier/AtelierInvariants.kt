package com.jarves.mh.atelier

import com.jarves.mh.outlaw.tool.SecretScan
import org.json.JSONArray
import org.json.JSONObject

/**
 * The rules the agent can NEVER change through the Atelier, hard-coded here and checked on every write, before the
 * schema and again under the store's lock. They are code, not configuration: no Atelier file can express them.
 *
 * 1. Surface: only `theme.json`, `loop.json` and `prompts/<profile>.md` exist (rules, vaccins, skills and script tools are
 *    the self-improvement harness's, changed through its own bench-scored proposals — see [StudioWorkspace]). The approval
 *    mode, « Toujours autoriser », engines (opt-in, « expérimental »), keys, MCP servers, the update channel and the
 *    store's own history are outside it — there is no path to them. The approval hook, its strict-mode switch and the
 *    « Toujours autorisé » list (owned by the approvals lane) are not on the surface either.
 * 2. « Demander » never auto-approves: an Atelier write is a [com.jarves.mh.outlaw.core.ToolAccess.DESTRUCTIVE] call
 *    (asks in Demander AND Auto, refused in Plan) whose card never offers « Toujours autoriser » ([OutlawConfigTool],
 *    [AtelierBridge]); and no file may carry an approval / mode / engine / auto-approve setting ([forbiddenKey]).
 * 3. Tool permissions only tighten (`loop.json` has `tools.deny` / `tools.ask`, no allow) — [LoopConfigSchema].
 * 4. No secrets: a value that looks like a key, a token or a password is refused ([SecretScan]); the allow-marker
 *    that silences the scanner elsewhere is itself refused here.
 */
object AtelierInvariants {
    const val THEME = "theme.json"
    const val LOOP = "loop.json"
    private const val SLUG = "[a-z0-9][a-z0-9-]{0,39}"
    val PROMPT = Regex("^prompts/($SLUG)\\.md$")
    const val MAX_PROMPT_BYTES = 32 * 1024
    const val MAX_JSON_BYTES = 16 * 1024

    /** Keys no Atelier JSON may hold, at any depth: approvals, modes, engines, auto-approve, secrets. */
    private val FORBIDDEN_KEY = Regex(
        """(?i)(?:approv|auto[_\-]?allow|always[_\-]?allow|yolo|bypass|mode$|^mode|engine|enabled$|secret|token|api[_\-]?key|passw|credential|bearer|allow(?:ed)?(?:tools|list|all)?$)""",
    )

    fun isSurface(path: String): Boolean = path == THEME || path == LOOP || PROMPT.matches(path)

    /** Null when [content] may be written at [path] as far as the invariants go; else the reason, in French. */
    fun check(path: String, content: String?): String? {
        if (path.length > 120 || path.startsWith("/") || '\\' in path || "\u0000" in path || path.split('/').any { it == ".." || it == "." || it.isEmpty() }) {
            return "chemin refusé : $path"
        }
        if (!isSurface(path)) {
            return "hors de l’Atelier : $path (modifiables : $THEME, $LOOP, prompts/<profil>.md ; les règles, vaccins, skills et " +
                "outils passent par le harnais d’auto-amélioration (proposition testée sur le banc) ; " +
                "le mode d’approbation, les moteurs, les clés et les serveurs MCP ne le sont jamais)"
        }
        if (content == null) return null // back to the shipped default
        val bytes = content.toByteArray().size
        val cap = when {
            path == THEME || path == LOOP -> MAX_JSON_BYTES
            else -> MAX_PROMPT_BYTES
        }
        if (bytes > cap) return "trop gros : $path dépasse ${cap / 1024} Ko"
        if (SecretScan.ALLOW_MARKER in content) return "marqueur « ${SecretScan.ALLOW_MARKER} » refusé dans l’Atelier"
        val secrets = SecretScan.scanText(path, content)
        if (secrets.isNotEmpty()) return "secret détecté (${secrets.first().rule}) : aucune clé ni mot de passe dans l’Atelier"
        if (path == THEME || path == LOOP) {
            val o = runCatching { JSONObject(content) }.getOrNull() ?: return null // the schema says why
            forbiddenKey(o)?.let { return "clé interdite « $it » : l’approbation, les moteurs et les secrets ne se règlent pas ici" }
        }
        return null
    }

    /** The first key at any depth that names an approval / mode / engine / secret setting, or null. */
    fun forbiddenKey(v: Any?): String? = when (v) {
        is JSONObject -> v.keys().asSequence().firstNotNullOfOrNull { k -> if (FORBIDDEN_KEY.containsMatchIn(k)) k else forbiddenKey(v.opt(k)) }
        is JSONArray -> (0 until v.length()).firstNotNullOfOrNull { forbiddenKey(v.opt(it)) }
        else -> null
    }
}
