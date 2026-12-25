package com.jarves.mh.ui.poste

import com.jarves.mh.mission.MissionState
import com.jarves.mh.mission.MissionSummary
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** N3 (RV-N MUST 4): Poste search reads message bodies again, across projects, older chunks included. */
class PosteSearchBodiesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun chat(project: String, id: String, vararg texts: String, older: List<String> = emptyList()) {
        val dir = File(tmp.root, "chats/$project").apply { mkdirs() }
        fun arr(list: List<String>) = list.joinToString(",", "[", "]") { org.json.JSONObject().put("text", it).toString() }
        File(dir, "$id.json").writeText(arr(texts.toList()))
        if (older.isNotEmpty()) File(dir, "$id.older").apply { mkdirs() }.resolve("0001.json").writeText(arr(older))
    }

    private fun m(id: String, project: String, updated: Long) =
        MissionSummary(id = id, projectId = project, title = "Mission $id", state = MissionState.Done(), updatedAt = updated, preview = "C'est fait.")

    @Test fun aWordOnlyInAnOldMessageOfAnOlderMissionIsFound() {
        chat("p1", "new", "Bonjour", "C'est fait.")
        chat("p2", "old", "Ajoute le reçu PDF", "C'est fait.", older = listOf("Installe stripe dans le panier"))
        val hits = searchMissionBodies(tmp.root, "Stripe", listOf(m("new", "p1", 2_000), m("old", "p2", 1_000)))
        assertEquals(setOf("old"), hits.keys)
        assertTrue(hits.getValue("old"), hits.getValue("old").contains("stripe"))
    }

    @Test fun oneCharacterQueriesAndUnreadableChatsFindNothing() {
        File(tmp.root, "chats/p1").mkdirs()
        File(tmp.root, "chats/p1/bad.json").writeText("{not json")
        assertTrue(searchMissionBodies(tmp.root, "s", listOf(m("bad", "p1", 1))).isEmpty())
        assertTrue(searchMissionBodies(tmp.root, "stripe", listOf(m("bad", "p1", 1), m("missing", "p1", 2))).isEmpty())
    }
}
