package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * Design critic B1 R3 MUST 1: the agent page carries no helper sentence and no « not available » placeholder
 * (Guest: no helper sentences, no greyed « Bientôt » rows). Read from the sources so it runs without Robolectric.
 */
class AgentPageNoHelperB1R6Test {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    @Test fun routinesAndMailboxSectionsHaveNoFooterAndNoPlaceholder() {
        val routines = src("myagents/AgentRoutines.kt").substringAfter("fun AgentRoutinesSection(").substringBefore("private fun SmallCapsule")
        assertFalse("Routines has no footer", routines.contains("footer ="))
        assertFalse("Routines has no « pas disponibles » row", routines.contains("ab2_r_unavailable"))
        val mail = src("connect/AgentMail.kt").substringAfter("fun AgentMailboxContent(")
        assertFalse("Boîte mail has no footer", mail.contains("footer ="))
        assertFalse("the empty mail row has no instruction subtitle", mail.contains("cb2_agent_mail_connect"))
        val page = src("myagents/MyAgentsScreen.kt")
        assertFalse("no Routines item when it can neither list nor add", Regex("""item\(key = "routines"\) \{ AgentRoutinesSection""").containsMatchIn(page))
    }

    @Test fun theHelperStringsAreGoneInEveryLocale() {
        val keys = listOf("ab2_r_footer", "ab2_r_unavailable", "cb2_agent_mail_footer", "cb2_agent_mail_connect")
        val left = File(main, "res").listFiles { f -> f.name.startsWith("values") }!!.flatMap { dir ->
            dir.listFiles { f -> f.name.endsWith(".xml") }!!.flatMap { x -> keys.filter { k -> x.readText().contains("name=\"$k\"") }.map { "${dir.name}/${x.name}: $it" } }
        }
        assertEquals("helper strings left: $left", emptyList<String>(), left)
    }
}
