package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Design critic B1 R3 S3: in Arabic the agent's status line and its memory field keep the direction of their own words.
 * (a) the Latin name is isolated (FSI…PDI) so the Arabic verb decides the status line's paragraph direction;
 * (b) the memory field resolves its direction from its content (« Préfère les PR courtes. » keeps its full stop at the end).
 */
class AgentArabicDirectionB1R6Test {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    @Test fun statusNameIsIsolatedAndMemoryFieldFollowsItsContent() {
        // Outlaw 0.1.1 final (item 5): the visible line is « en ligne / en train d'écrire… / attend ta réponse »; the name
        // rides the spoken status (TalkBack), isolated the same way.
        val status = src("ChatPolishB2.kt").substringAfter("val spokenStatus =").substringBefore("\n")
        assertTrue("the name in the status is isolated: $status", status.contains("\\u2068") && status.contains("\\u2069"))
        // v25 (cerveaux merge): the Mémoire is edited in its own sheet (AgentMemoryCard), no longer inline on the page.
        val memory = src("myagents/AgentPageV25.kt").substringAfter("value = text, onValueChange = { text = it },").substringBefore("modifier =")
        assertTrue("the memory field uses TextDirection.Content: $memory", memory.contains("TextDirection.Content"))
    }

    /** B1 R8 (seen on the ar Modifier golden): the agent's name, title and description fields follow their own words' direction. */
    @Test fun settingsFieldsFollowTheirContent() {
        val field = src("myagents/AgentSettingsScreen.kt").substringAfter("private fun SettingsField(").substringBefore("cursorBrush")
        assertTrue("the Modifier fields use TextDirection.Content: $field", field.contains("TextDirection.Content"))
    }

    /**
     * Design critic B1 R3 NIT: the Archivés count uses the locale's digits, and the Arabic path points left, from « الوكلاء »
     * to « المؤرشفة ». B1 R8: the R4 critic expected « › » to be drawn mirrored; the ar delete_confirm render shows it is not
     * (« › » is drawn pointing right, back at « الوكلاء »), so the source character was « ‹ ». beta-4 F1: every ar path uses
     * the one unmirrored arrow « ← » between RLMs (ArPathArrowScanTest), drawn the same way by every renderer.
     */
    @Test fun archivedCountLocaleDigitsAndArabicPathSeparator() {
        val row = src("myagents/AgentsListB3.kt")
        assertTrue("the archived count is not toString(): no Western digits in Arabic", !row.contains("archived.size.toString()"))
        val ar = File(main, "res/values-ar/strings_v22feat.xml").readText()
        val body = Regex("""<string name="f22h_delete_body">([^<]*)</string>""").find(ar)!!.groupValues[1]
        assertTrue("the Arabic path separator is the isolated « ← »: $body", !body.contains("›") && !body.contains("‹") && body.contains("\u200F←\u200F"))
    }
}
