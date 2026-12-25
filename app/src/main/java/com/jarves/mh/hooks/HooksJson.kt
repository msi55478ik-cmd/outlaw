package com.jarves.mh.hooks

import com.jarves.mh.tools.HookEvent
import com.jarves.mh.tools.HookRule
import org.json.JSONArray
import org.json.JSONObject

/**
 * agy's hooks.json <-> [HookRule]s, one rule per handler. Unknown keys are kept on rewrite.
 *
 * File shape: `{ "<hook name>": { "enabled": bool, "PreToolUse": [{"matcher": "...", "hooks": [handler]}],
 * "Stop": [handler], ... } }` (grouped for Pre/PostToolUse, flat for the other events).
 * Rule id: "<scope>|<hook name>|<event key>|<group index>|<handler index>" (group index 0 for flat events).
 * Outlaw writes each rule it creates as its own hook named "outlaw-…", so toggling one never affects
 * another; a handler that shares a hook with others is split out into its own hook when edited.
 */
object HooksJson {
    data class Ref(val scope: String, val hook: String, val event: HookEvent, val group: Int, val handler: Int) {
        fun id(): String = listOf(scope, hook, event.agyKey, group, handler).joinToString("|")
    }

    fun parseRef(id: String): Ref? {
        val p = id.split('|')
        if (p.size != 5) return null
        val event = HookEvent.entries.firstOrNull { it.agyKey == p[2] } ?: return null
        return Ref(p[0], p[1], event, p[3].toIntOrNull() ?: return null, p[4].toIntOrNull() ?: return null)
    }

    fun read(text: String?): JSONObject =
        text?.takeIf { it.isNotBlank() }?.let { runCatching { JSONObject(it) }.getOrNull() } ?: JSONObject()

    fun rules(root: JSONObject, scope: String): List<HookRule> {
        val out = ArrayList<HookRule>()
        for (name in root.keys().asSequence().toList().sorted()) {
            val hook = root.optJSONObject(name) ?: continue
            val enabled = hook.optBoolean("enabled", true)
            for (event in HookEvent.entries) {
                val arr = hook.optJSONArray(event.agyKey) ?: continue
                if (event.hasMatcher) {
                    for (g in 0 until arr.length()) {
                        val group = arr.optJSONObject(g) ?: continue
                        val handlers = group.optJSONArray("hooks") ?: continue
                        for (h in 0 until handlers.length()) {
                            val handler = handlers.optJSONObject(h) ?: continue
                            out += rule(Ref(scope, name, event, g, h), handler, group.optString("matcher", ""), enabled)
                        }
                    }
                } else {
                    for (h in 0 until arr.length()) {
                        val handler = arr.optJSONObject(h) ?: continue
                        out += rule(Ref(scope, name, event, 0, h), handler, "", enabled)
                    }
                }
            }
        }
        return out
    }

    private fun rule(ref: Ref, handler: JSONObject, matcher: String, enabled: Boolean) = HookRule(
        id = ref.id(),
        event = ref.event,
        matcher = matcher,
        command = handler.optString("command", ""),
        timeoutSeconds = handler.optInt("timeout", DEFAULT_TIMEOUT),
        enabled = enabled,
        managed = ref.hook == ApprovalProtocol.HOOK_NAME,
    )

    fun handlerCount(root: JSONObject, hook: String): Int = rules(root, "x").count { parseRef(it.id)?.hook == hook }

    /** Adds [rule] as its own hook [name]; returns the new rule (with its id under [scope]). */
    fun addAsHook(root: JSONObject, scope: String, name: String, rule: HookRule): HookRule {
        val handler = JSONObject().put("type", "command").put("command", rule.command)
        if (rule.timeoutSeconds != DEFAULT_TIMEOUT) handler.put("timeout", rule.timeoutSeconds)
        val hook = JSONObject()
        if (!rule.enabled) hook.put("enabled", false)
        val list = if (rule.event.hasMatcher) {
            JSONArray().put(JSONObject().put("matcher", rule.matcher.ifBlank { "*" }).put("hooks", JSONArray().put(handler)))
        } else JSONArray().put(handler)
        hook.put(rule.event.agyKey, list)
        root.put(name, hook)
        return rule.copy(id = Ref(scope, name, rule.event, 0, 0).id(), managed = name == ApprovalProtocol.HOOK_NAME)
    }

    /** Removes one handler and any container it leaves empty. False when [ref] no longer exists. */
    fun remove(root: JSONObject, ref: Ref): Boolean {
        val hook = root.optJSONObject(ref.hook) ?: return false
        val arr = hook.optJSONArray(ref.event.agyKey) ?: return false
        if (ref.event.hasMatcher) {
            val group = arr.optJSONObject(ref.group) ?: return false
            val handlers = group.optJSONArray("hooks") ?: return false
            if (ref.handler !in 0 until handlers.length()) return false
            handlers.remove(ref.handler)
            if (handlers.length() == 0) arr.remove(ref.group)
        } else {
            if (ref.handler !in 0 until arr.length()) return false
            arr.remove(ref.handler)
        }
        if (arr.length() == 0) hook.remove(ref.event.agyKey)
        if (HookEvent.entries.none { hook.has(it.agyKey) }) root.remove(ref.hook)
        return true
    }

    /**
     * One top-level key per line at two spaces, whatever org.json build formats the values (0.4 L8: the
     * git clean filter in [GitHookShield] finds the managed key by that shape; JVM org.json inlines
     * single-key objects, Android's does not).
     */
    fun write(root: JSONObject): String {
        val keys = root.keys().asSequence().toList()
        if (keys.isEmpty()) return "{}\n"
        return buildString {
            append("{\n")
            keys.forEachIndexed { i, k ->
                val v = root.get(k)
                val text = when (v) {
                    is JSONObject -> v.toString(2)
                    is org.json.JSONArray -> v.toString(2)
                    else -> JSONObject.wrap(v)?.let { w -> if (w is String) JSONObject.quote(w) else w.toString() } ?: "null"
                }
                append("  ").append(JSONObject.quote(k)).append(": ").append(text.replace("\n", "\n  "))
                append(if (i < keys.size - 1) ",\n" else "\n")
            }
            append("}\n")
        }
    }

    fun newHookName(existing: Set<String>): String {
        var i = 1
        while ("outlaw-rule-$i" in existing) i++
        return "outlaw-rule-$i"
    }

    const val DEFAULT_TIMEOUT = 30
}
