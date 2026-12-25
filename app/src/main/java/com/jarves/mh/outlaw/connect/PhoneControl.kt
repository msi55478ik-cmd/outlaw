package com.jarves.mh.outlaw.connect

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.outlaw.tool.builtin.BuiltinTool
import com.jarves.mh.outlaw.tool.fs.Args
import com.jarves.mh.outlaw.tool.fs.intProp
import com.jarves.mh.outlaw.tool.fs.objectSchema
import com.jarves.mh.outlaw.tool.fs.stringProp
import com.jarves.mh.tools.ApprovalKind

/**
 * OUTLAW 0.2.3 — « Contrôle du téléphone », after Phone Harness (github.com/ShawnPana/phone-harness, MIT; see
 * THIRD_PARTY_NOTICES): an engine reads what is on the phone's screen, taps, types, scrolls and goes back or home, through
 * Outlaw's own accessibility service (the person turns it on in Android's settings; nothing works before that).
 * Phone Harness drives a phone over adb from a computer; here the same verbs run on the phone itself. Every action is a
 * tool of the « telephone » server, so the approval policy reads it as phone data: it ASKS every time, never « Toujours »
 * (a tap can send, a read can show a message). Password fields are never read back.
 */
interface PhoneScreen {
    /** One element on screen: [id] is its index in the last read (the engine names it back to tap or type). */
    data class Node(
        val id: Int,
        val text: String,
        val clickable: Boolean,
        val editable: Boolean,
        val scrollable: Boolean,
        val password: Boolean = false,
    )
    data class Snapshot(val app: String, val nodes: List<Node>)
    enum class Nav { BACK, HOME, RECENTS, NOTIFICATIONS }
    enum class Direction { UP, DOWN }

    /** True when the person turned Outlaw's accessibility service on. */
    fun enabled(): Boolean
    fun read(): Snapshot?
    fun tap(id: Int): Boolean
    fun type(id: Int, text: String): Boolean
    fun scroll(direction: Direction): Boolean
    fun nav(to: Nav): Boolean
}

object PhoneControl {
    const val MAX_NODES = 80
    const val MAX_TEXT = 120
    /** What the engine reads when the service is off: the person turns it on (the app shows where). */
    const val OFF = "phone control is off: the person turns on « Outlaw · contrôle du téléphone » in Android's accessibility settings (Outlaw › Téléphone shows the way); do not retry before"

    /** The screen as the engine reads it: one line per element, numbered, short; a password field is never shown. */
    fun render(s: PhoneScreen.Snapshot): String = buildString {
        append("app: ").append(s.app.take(60)).append('\n')
        s.nodes.take(MAX_NODES).forEach { n ->
            val label = if (n.password) "••••" else com.jarves.mh.outlaw.vault.VaultMask.scrub(n.text.replace('\n', ' ').trim().take(MAX_TEXT))
            val kinds = listOfNotNull("tap".takeIf { n.clickable }, "type".takeIf { n.editable && !n.password }, "scroll".takeIf { n.scrollable })
            append('[').append(n.id).append("] ").append(label.ifEmpty { "(sans texte)" })
            if (kinds.isNotEmpty()) append(" · ").append(kinds.joinToString(","))
            append('\n')
        }
        if (s.nodes.size > MAX_NODES) append("… ").append(s.nodes.size - MAX_NODES).append(" more (scroll)\n")
    }

    /** True when [id] is a field the engine may type in (never a password field: secrets never pass through an engine). */
    fun canType(s: PhoneScreen.Snapshot?, id: Int): Boolean = s?.nodes?.firstOrNull { it.id == id }?.let { it.editable && !it.password } == true

    fun tools(screen: PhoneScreen): List<Tool> = listOf(Read(screen), Tap(screen), Type(screen), Scroll(screen), Navigate(screen))

    private abstract class ControlTool(val screen: PhoneScreen, tool: String, description: String, schema: String) :
        BuiltinTool(PhoneTools.SERVER, tool, description, schema, ToolAccess.NETWORK) {
        abstract fun label(a: Args?): String
        /** Phone data and possible sends: asked every time, never « Toujours ». */
        override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
            ApprovalPreview(ApprovalKind.OTHER, com.jarves.mh.outlaw.vault.VaultMask.scrub(label(args(call))), com.jarves.mh.outlaw.vault.VaultMask.scrub(call.argumentsJson.take(400)), canAlwaysAllow = false)
        protected fun ok(text: String, summary: String) = ToolOutcome(text, summary)
    }

    private class Read(s: PhoneScreen) : ControlTool(s, "screen_read", "Read what is on the phone's screen now (numbered elements to tap or type into). Asks the person first.", objectSchema(emptyList())) {
        override fun label(a: Args?) = "Lire ton écran"
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!screen.enabled()) return err(OFF)
            val snap = screen.read() ?: return err("the screen could not be read (try again in a moment)")
            Shared.last = snap
            return ok(render(snap), "écran : ${snap.nodes.size} éléments")
        }
    }

    private class Tap(s: PhoneScreen) : ControlTool(s, "tap", "Tap an element of the last screen_read by its number. Asks the person first.", objectSchema(listOf("id" to intProp("The element's number from screen_read")), listOf("id"))) {
        override fun label(a: Args?) = "Toucher sur ton écran · " + (Shared.labelOf(a?.int("id")) ?: "élément ${a?.int("id") ?: "?"}")
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!screen.enabled()) return err(OFF)
            val id = args(call)?.int("id") ?: return bad("id is missing", "{\"id\":3}")
            return if (screen.tap(id)) ok("tapped [$id]; read the screen again to see the result", "toucher : fait") else err("element [$id] is gone; read the screen again")
        }
    }

    private class Type(s: PhoneScreen) : ControlTool(s, "type", "Type text into an editable element of the last screen_read (never a password field). Asks the person first.", objectSchema(listOf("id" to intProp("The field's number from screen_read"), "text" to stringProp("The text to type")), listOf("id", "text"))) {
        override fun label(a: Args?) = "Écrire sur ton écran · « " + a?.str("text").orEmpty().take(60) + " »"
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!screen.enabled()) return err(OFF)
            val a = args(call)
            val id = a?.int("id") ?: return bad("id is missing", "{\"id\":3,\"text\":\"Bonjour\"}")
            val text = a.str("text").orEmpty().take(2000)
            if (!canType(Shared.last, id)) return err("element [$id] is not a field Outlaw may type in (never a password field)")
            return if (screen.type(id, text)) ok("typed into [$id]", "écrire : fait") else err("element [$id] is gone; read the screen again")
        }
    }

    private class Scroll(s: PhoneScreen) : ControlTool(s, "scroll", "Scroll the screen up or down. Asks the person first.", objectSchema(listOf("direction" to stringProp("up | down")), listOf("direction"))) {
        override fun label(a: Args?) = "Faire défiler ton écran"
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!screen.enabled()) return err(OFF)
            val d = if (args(call)?.str("direction")?.trim()?.lowercase() == "up") PhoneScreen.Direction.UP else PhoneScreen.Direction.DOWN
            return if (screen.scroll(d)) ok("scrolled ${d.name.lowercase()}", "défiler : fait") else err("nothing to scroll here")
        }
    }

    private class Navigate(s: PhoneScreen) : ControlTool(s, "navigate", "Go back, home, to the recent apps or open the notifications. Asks the person first.", objectSchema(listOf("to" to stringProp("back | home | recents | notifications")), listOf("to"))) {
        override fun label(a: Args?) = when (a?.str("to")?.trim()?.lowercase()) { "home" -> "Revenir à l’accueil du téléphone"; "recents" -> "Ouvrir les applis récentes"; "notifications" -> "Ouvrir tes notifications"; else -> "Revenir en arrière sur ton téléphone" }
        override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
            if (!screen.enabled()) return err(OFF)
            val to = when (args(call)?.str("to")?.trim()?.lowercase()) { "home" -> PhoneScreen.Nav.HOME; "recents" -> PhoneScreen.Nav.RECENTS; "notifications" -> PhoneScreen.Nav.NOTIFICATIONS; else -> PhoneScreen.Nav.BACK }
            return if (screen.nav(to)) ok("done: ${to.name.lowercase()}", "téléphone : ${to.name.lowercase()}") else err("the phone refused that action")
        }
    }

    /** The last screen read (the card names the element the engine is about to tap). */
    internal object Shared {
        @Volatile var last: PhoneScreen.Snapshot? = null
        fun labelOf(id: Int?): String? = last?.nodes?.firstOrNull { it.id == id }?.let { n -> if (n.password) null else n.text.take(40).takeIf { it.isNotBlank() }?.let { "« $it »" } }
    }
}
