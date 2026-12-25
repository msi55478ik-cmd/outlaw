package com.jarves.mh.outlaw.vault

/**
 * OUTLAW 0.2.0 U3/U4: the Coffre's « Adresses » (kept in the vault, a postal code proposes its city, a street already
 * used is proposed again) and the import of a password export (1Password, Chrome, Bitwarden CSV): read once from the
 * stream (never copied to disk), each login stored in the vault, the source file deleted, « 42 connexions rangées ».
 */
data class SavedAddress(val name: String, val street: String, val postalCode: String, val city: String) {
    fun oneLine(): String = listOf(street, "$postalCode $city".trim()).filter { it.isNotBlank() }.joinToString(", ")
}

class AddressBook(private val vault: SecretVault) {
    fun all(): List<SavedAddress> = vault.list().filter { it.handle.namespace == NS }.mapNotNull { e ->
        vault.resolve(e.handle)?.let { v -> try { decode(e.label, String(v)) } finally { v.fill('\u0000') } }
    }.sortedBy { it.name.lowercase() }

    fun save(a: SavedAddress) {
        val slot = slotOf(a.name)
        vault.store(NS, slot, a.name.trim(), encode(a).toCharArray(), service = "adresse")
    }

    fun remove(name: String) { vault.list().filter { it.handle.namespace == NS && it.handle.slot == slotOf(name) }.forEach { vault.remove(it.handle) } }

    companion object {
        const val NS = "addresses"
        private fun slotOf(name: String) = "a" + Integer.toHexString(name.trim().lowercase().hashCode()).replace('-', 'm')
        private fun encode(a: SavedAddress) = listOf(a.street, a.postalCode, a.city).joinToString("\n") { it.replace("\n", " ").trim() }
        private fun decode(name: String, v: String): SavedAddress? = v.split("\n").takeIf { it.size == 3 }?.let { SavedAddress(name, it[0], it[1], it[2]) }

        /** The city a French postal code names, for the codes the app knows (big cities); null otherwise. */
        fun cityOf(postalCode: String): String? {
            val p = postalCode.trim()
            if (!Regex("\\d{5}").matches(p)) return null
            val n = p.toInt()
            return when {
                n in 75001..75020 || n == 75116 -> "Paris"
                n in 69001..69009 -> "Lyon"
                n in 13001..13016 -> "Marseille"
                else -> CITIES[p]
            }
        }

        private val CITIES = mapOf(
            "31000" to "Toulouse", "06000" to "Nice", "44000" to "Nantes", "67000" to "Strasbourg", "34000" to "Montpellier",
            "33000" to "Bordeaux", "59000" to "Lille", "35000" to "Rennes", "51100" to "Reims", "83000" to "Toulon",
            "38000" to "Grenoble", "21000" to "Dijon", "49000" to "Angers", "37000" to "Tours", "76000" to "Rouen",
        )

        /** Streets already saved that start like [typed] (at most 3), for the « rue proposée » line. */
        fun streetsLike(typed: String, saved: List<SavedAddress>): List<String> {
            val t = typed.trim().lowercase()
            if (t.length < 2) return emptyList()
            return saved.map { it.street }.filter { it.lowercase().contains(t) && !it.equals(typed.trim(), true) }.distinct().take(3)
        }
    }
}

object PasswordCsv {
    data class Row(val site: String, val user: String, val password: String)

    /** Parses a 1Password / Chrome / Bitwarden export (header row decides the columns). Rows without a site or a password are skipped. */
    fun parse(text: String): List<Row> {
        val lines = records(text)
        if (lines.isEmpty()) return emptyList()
        val head = lines.first().map { it.trim().lowercase() }
        fun col(vararg names: String) = head.indexOfFirst { it in names }
        val url = col("url", "login_uri", "website", "origin_url")
        val user = col("username", "login_username", "user", "email")
        val pass = col("password", "login_password")
        val name = col("name", "title")
        if (pass < 0 || (url < 0 && name < 0)) return emptyList()
        return lines.drop(1).mapNotNull { r ->
            val p = r.getOrNull(pass).orEmpty()
            val site = SiteLoginStore.siteOf(r.getOrNull(url)?.takeIf { it.isNotBlank() } ?: r.getOrNull(name).orEmpty())
            if (p.isEmpty() || site.isBlank() || '.' !in site) null else Row(site, r.getOrNull(user).orEmpty(), p)
        }
    }

    /** CSV records with quotes ("a,b", "" for a quote, newlines inside quotes). */
    private fun records(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        val t = text.removePrefix("\uFEFF")
        while (i < t.length) {
            val ch = t[i]
            when {
                quoted && ch == '"' && i + 1 < t.length && t[i + 1] == '"' -> { cell.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                !quoted && ch == ',' -> { row.add(cell.toString()); cell.setLength(0) }
                !quoted && (ch == '\n' || ch == '\r') -> {
                    if (ch == '\r' && i + 1 < t.length && t[i + 1] == '\n') i++
                    row.add(cell.toString()); cell.setLength(0)
                    if (row.any { it.isNotEmpty() }) out.add(row)
                    row = ArrayList()
                }
                else -> cell.append(ch)
            }
            i++
        }
        row.add(cell.toString()); cell.setLength(0)
        if (row.any { it.isNotEmpty() }) out.add(row)
        return out
    }

    /** A password export is small; anything bigger is not one (and is never read whole). */
    const val MAX_BYTES = 2 * 1024 * 1024

    /**
     * Reads [input] once (in memory, never written anywhere, at most [MAX_BYTES]), stores every login, then
     * [deleteSource]s the plain-text export — only when it really was one (at least one login stored). A file that is
     * not a password export, or too big, is left untouched (gauntlet R1 code MUST 3). Returns how many were stored.
     */
    fun import(input: java.io.InputStream, logins: SiteLoginStore, deleteSource: () -> Unit): Int {
        val bytes = input.use { com.jarves.mh.outlaw.tool.builtin.readUpTo(it, MAX_BYTES + 1) }
        if (bytes.size > MAX_BYTES) return 0
        val rows = runCatching { parse(String(bytes, Charsets.UTF_8)) }.getOrDefault(emptyList())
        var n = 0
        rows.forEach { r -> runCatching { logins.save(r.site, r.user, r.password.toCharArray()); n++ } }
        if (n > 0) runCatching { deleteSource() }
        return n
    }
}
