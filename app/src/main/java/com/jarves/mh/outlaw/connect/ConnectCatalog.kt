package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.tool.builtin.RemotePresets
import java.net.URI
import java.text.Normalizer

/**
 * v22-mcp (Guest 11:17-11:24): ONE Connecteurs page — a search field, then rows icon + name + « Connecter » /
 * « Connecté ». API connectors and remote MCP servers live in the same list; remote servers appear when searched or once
 * connected (no pre-listed rows of switched-off servers); the built-ins are always on and not listed.
 */
object ConnectCatalog {
    /** F2 (audit B #12): ENABLED = switched on (and its key saved) but not reached yet: « Actif », not « Connecté ». */
    enum class RemoteState { OFF, ENABLED, CONNECTING, CONNECTED, ERROR }

    /** The category chips (after « Tout » and « Connectés »), in this order. */
    enum class Shelf { DEV, PRODUCTIVITY, SOCIAL, AI, CREATIVE, COMMERCE, STORAGE }

    fun shelfOf(c: ConnectorCategory): Shelf = when (c) {
        ConnectorCategory.PRODUCTIVITY -> Shelf.PRODUCTIVITY
        ConnectorCategory.DEV -> Shelf.DEV
        ConnectorCategory.SOCIAL -> Shelf.SOCIAL
        ConnectorCategory.AI -> Shelf.AI
        ConnectorCategory.STORAGE -> Shelf.STORAGE
    }

    /** A remote server's shelf (the person's own URL servers go to Code). */
    fun remoteShelf(id: String): Shelf = when (id) {
        "notion", "linear", "atlassian", "asana", "zapier", "monday" -> Shelf.PRODUCTIVITY
        "intercom" -> Shelf.SOCIAL
        "huggingface", "higgsfield", "reason" -> Shelf.AI
        "canva" -> Shelf.CREATIVE
        "stripe", "paypal", "square", "wix", "webflow" -> Shelf.COMMERCE
        "dropbox" -> Shelf.STORAGE
        else -> Shelf.DEV
    }

    /** One remote MCP server as the list shows it. [error] = the short reason shown on tap, never a secret. */
    data class Remote(
        val id: String,
        val title: String,
        val auth: RemotePresets.AuthKind,
        val state: RemoteState,
        val error: String? = null,
        val custom: Boolean = false,
        /** A preset that only works with a pasted key (GitHub's MCP): listed only while it is on. */
        val keyRequired: Boolean = false,
    )

    /**
     * Blender and Godot: one row each, « Installer » / « Installé », no switch. Their code lives on lanes v22-bl and
     * v22-gd; each registers itself in [LocalApps] at merge (nothing is listed on a branch without them).
     */
    /** [checking]: its install state is not known yet (F2 fix round, critic S4): no « Installer » / « Installé » shown. */
    data class LocalApp(val id: String, val title: String, val installed: Boolean, val checking: Boolean = false)

    /** What a row is, for the chips and the search (pure; the screen draws it). */
    enum class Kind { API, REMOTE, OWN, CUSTOM, LOCAL }

    data class Item(
        val kind: Kind,
        val key: String,
        val title: String,
        val shelf: Shelf,
        val connected: Boolean,
        val error: Boolean = false,
        /** F2 fix round (critic S7): switched on or saved but not reached yet (« Actif », « Clé enregistrée »). */
        val on: Boolean = false,
    )

    /** The chip filter: null = « Tout », [CONNECTED] = « Connectés », else one shelf. */
    sealed interface Chip {
        data object All : Chip
        data object Connected : Chip
        data class Of(val shelf: Shelf) : Chip
    }

    /**
     * Every row the page lists, before the chip: the real API connectors, the remote servers (catalog + own URLs; a key-only
     * preset only while on), the person's own servers (by name), their custom API connectors and the local apps.
     */
    fun items(
        api: List<ConnectorId>,
        apiConnected: (ConnectorId) -> Boolean,
        apiTitle: (ConnectorId) -> String,
        remotes: List<Remote>,
        own: List<Pair<String, Boolean>>,
        ownErrors: Set<String>,
        custom: List<String>,
        local: List<LocalApp>,
        /** F2 (audit B #11): the custom connectors whose last test reached the service; the others are not « Connecté ». */
        customVerified: Set<String> = emptySet(),
    ): List<Item> = buildList {
        api.forEach { add(Item(Kind.API, it.name, apiTitle(it), shelfOf(it.category), apiConnected(it))) }
        searchable(remotes).forEach { r ->
            add(Item(Kind.REMOTE, r.id, r.title, remoteShelf(r.id), r.state == RemoteState.CONNECTED, r.state == RemoteState.ERROR, on = r.state != RemoteState.OFF))
        }
        // « Erreur » only for a server that failed to start; a switched-off or starting one is neither connected nor failing.
        own.forEach { (name, ok) -> add(Item(Kind.OWN, name, name, Shelf.DEV, ok && name !in ownErrors, name in ownErrors)) }
        custom.forEach { add(Item(Kind.CUSTOM, it, it, Shelf.DEV, it in customVerified, on = true)) }
        // F2: Blender and Godot are creative apps; the built-in tools (web search, memory, time) sit with the AI tools.
        local.forEach { add(Item(Kind.LOCAL, it.id, it.title, if (it.id == "builtin") Shelf.AI else Shelf.CREATIVE, it.installed)) }
    }

    fun filter(items: List<Item>, chip: Chip): List<Item> = when (chip) {
        Chip.All -> items
        // F2 fix round (critic S7): what is on but not reached yet stays here too, with its pending word.
        Chip.Connected -> items.filter { it.connected || it.error || it.on }
        is Chip.Of -> items.filter { it.shelf == chip.shelf }
    }

    /** The shelves that have at least one row (chips for empty shelves are not shown). */
    fun shelves(items: List<Item>): List<Shelf> = Shelf.entries.filter { s -> items.any { it.shelf == s } }

    /** Search over the rows (accents and case folded); an https URL is offered as « Connecter » for that URL instead. */
    fun searchItems(query: String, items: List<Item>): List<Item> {
        val q = fold(query.trim())
        if (q.isEmpty() || customUrl(query) != null) return if (q.isEmpty()) items else emptyList()
        return items.filter { fold(it.title).contains(q) || fold(it.key).contains(q) }
            .sortedWith(compareBy({ !fold(it.title).startsWith(q) }, { it.title.lowercase() }))
    }

    data class Results(val api: List<ConnectorId>, val remotes: List<Remote>, val customUrl: String?)

    /**
     * The API connectors the list offers: real ones only (no « Bientôt »). Notion's pasted-token connector gives way to the
     * Notion OAuth server unless it is already connected; Google Drive has no client registration (hidden).
     */
    // MCP_SERVER is not a row: « Ajouter une URL » at the end of the page is the one way to add a server by address.
    fun apiRows(connected: (ConnectorId) -> Boolean): List<ConnectorId> =
        ConnectorId.entries.filter { it.real && it != ConnectorId.MCP_SERVER && (it != ConnectorId.NOTION || connected(it)) }

    /**
     * The searchable remote servers: OAuth and keyless presets plus the person's OAuth servers added by URL. A key preset
     * (GitHub's MCP needs a pasted token; the GitHub connector already covers GitHub) is listed only while it is on.
     */
    fun searchable(remotes: List<Remote>): List<Remote> =
        remotes.filter { !it.keyRequired || it.state != RemoteState.OFF }

    /** What the list shows with no query: connected (or failing, or signing in) remote servers only. */
    fun connected(remotes: List<Remote>): List<Remote> = remotes.filter { it.state != RemoteState.OFF }

    fun search(query: String, api: List<ConnectorId>, apiTitle: (ConnectorId) -> String, remotes: List<Remote>): Results {
        val q = fold(query.trim())
        if (q.isEmpty()) return Results(api, connected(remotes), null)
        val url = customUrl(query)
        val apiHits = api.filter { fold(apiTitle(it)).contains(q) || fold(it.brand).contains(q) || fold(it.domain).contains(q) }
        val remoteHits = searchable(remotes).filter { fold(it.title).contains(q) || fold(it.id).contains(q) }
            .sortedWith(compareBy({ !fold(it.title).startsWith(q) }, { it.title.lowercase() }))
        val known = url != null && remotes.any { r -> RemotePresets.all.firstOrNull { it.id == r.id }?.url == url }
        return Results(if (url != null) emptyList() else apiHits, if (url != null) emptyList() else remoteHits, url.takeIf { !known })
    }

    /** An https URL the person typed (« Connecter » runs OAuth discovery on it), or null. */
    fun customUrl(query: String): String? {
        val t = query.trim()
        if (!t.startsWith("https://", ignoreCase = true) || t.any { it.isWhitespace() }) return null
        val host = runCatching { URI(t).host }.getOrNull()
        return t.takeIf { !host.isNullOrBlank() && host.contains('.') }
    }

    private val MARKS = Regex("\\p{Mn}+")
    fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD).replace(MARKS, "").lowercase()
}
