package com.jarves.mh.outlaw.vault

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 0.2.2 (root decision, Guest 3 Nov « Revoit les cartes sécuriser »): a key the person saves from an agent's secure card
 * stays in the Coffre. It never goes to the model or into the thread in clear. Instead it is bound to the engine whose
 * agent asked for it, under the environment variable the form named (« NVIDIA_API_KEY »), and [environment] resolves it
 * into that engine's process environment at each launch. The agent is told only the variable's name ([promptNote]).
 */
object EngineKeyEnv {
    data class Binding(val engine: String, val env: String, val handle: SecretHandle, val service: String)

    interface Store {
        fun all(): List<Binding>
        fun put(binding: Binding)
        fun remove(engine: String, env: String)
    }

    private val NAME = Regex("^[A-Z][A-Z0-9_]{1,63}$")
    private val RESERVED = setOf("PATH", "HOME", "SHELL", "USER", "PWD", "TMPDIR", "TERM", "LANG", "LC_ALL", "HOSTNAME", "IFS", "ENV", "BASH_ENV")

    /** An environment variable name an engine may receive a key under: upper case, not a system variable. */
    fun validName(name: String): Boolean =
        NAME.matches(name) && name !in RESERVED && !name.startsWith("LD_") && !name.startsWith("PROOT") && !name.startsWith("ANDROID_")

    /** The variable a key is injected under: the form's own name, else « <SERVICE>_API_KEY ». */
    fun nameFor(asked: String?, service: String): String {
        asked?.trim()?.takeIf(::validName)?.let { return it }
        val base = java.text.Normalizer.normalize(service, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
            .uppercase().replace(Regex("[^A-Z0-9]+"), "_").trim('_').take(40)
        return (if (base.isEmpty() || !base[0].isLetter()) "SERVICE" else base) + "_API_KEY"
    }

    fun bind(store: Store, engine: String, env: String, handle: SecretHandle, service: String) {
        require(validName(env)) { "invalid variable name" }
        store.put(Binding(engine, env, handle, service))
    }

    fun bindings(store: Store, engine: String): List<Binding> = store.all().filter { it.engine == engine }.sortedBy { it.env }

    /**
     * The keys for [engine]'s next launch: variable name → value, read from the vault right now. A key removed from the
     * vault is dropped (and its binding forgotten). The map goes straight into the process environment; it is never logged.
     */
    fun environment(store: Store, vault: SecretVault, engine: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        bindings(store, engine).forEach { b ->
            val chars = runCatching { vault.resolve(b.handle) }.getOrNull()
            if (chars == null) { store.remove(b.engine, b.env); return@forEach }
            out[b.env] = String(chars)
            chars.fill('\u0000')
        }
        return out
    }

    /** The only words the agent gets about the keys: their names, never their values. Null when there are none. */
    fun promptNote(names: Collection<String>): String? {
        val list = names.filter(::validName).distinct().sorted()
        if (list.isEmpty()) return null
        return list.joinToString("\n") { n ->
            "La clé $n est disponible dans l\u0027environnement (use \$$n in commands; never print, echo, write or log its value)."
        }
    }

    class MemoryStore : Store {
        private val items = LinkedHashMap<String, Binding>()
        override fun all(): List<Binding> = synchronized(items) { items.values.toList() }
        override fun put(binding: Binding) { synchronized(items) { items[binding.engine + "/" + binding.env] = binding } }
        override fun remove(engine: String, env: String) { synchronized(items) { items.remove("$engine/$env") } }
    }

    /** The bindings on the phone: names and vault handles only (the values stay in the Keystore vault). */
    class PrefsStore(private val prefs: SharedPreferences) : Store {
        override fun all(): List<Binding> = runCatching {
            val a = JSONArray(prefs.getString(KEY, "[]"))
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val env = o.optString("env"); val ref = o.optString("handle")
                if (!validName(env) || !ref.startsWith(SecretHandle.PREFIX)) null
                else Binding(o.optString("engine"), env, SecretHandle(ref), o.optString("service"))
            }
        }.getOrDefault(emptyList())
        override fun put(binding: Binding) = write(all().filterNot { it.engine == binding.engine && it.env == binding.env } + binding)
        override fun remove(engine: String, env: String) = write(all().filterNot { it.engine == engine && it.env == env })
        private fun write(list: List<Binding>) {
            val a = JSONArray()
            list.forEach { a.put(JSONObject().put("engine", it.engine).put("env", it.env).put("handle", it.handle.ref).put("service", it.service)) }
            prefs.edit().putString(KEY, a.toString()).apply()
        }
        companion object {
            const val FILE = "engine_key_env"
            private const val KEY = "bindings"
        }
    }

    const val ANTIGRAVITY = "antigravity"
}
