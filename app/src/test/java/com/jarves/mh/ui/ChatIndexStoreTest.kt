package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** M12: the drawer metadata store must survive process death (a fresh instance reads what the last one wrote). */
class ChatIndexStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun store() = ChatIndexStore.forProject(tmp.root, "p1")
    private fun reopened() = ChatIndexStore.forProject(tmp.root, "p1")

    @Test fun emptyWhenNoFile() {
        assertTrue(store().all().isEmpty())
        assertEquals(ChatMeta(), store()["x"])
    }

    @Test fun renamePinArchiveSurviveReopen() {
        val s = store()
        s.rename("a", "  Paiement   Wave \n ")
        s.setPinned("b", true, now = 1_000)
        s.setArchived("c", true)
        val r = reopened()
        assertEquals("Paiement Wave", r["a"].title)
        assertEquals(1_000L, r["b"].pinnedAtMillis)
        assertTrue(r["c"].archived)
        assertTrue(File(tmp.root, "chats/p1/drawer-index.json").exists())
        assertFalse(File(tmp.root, "chats/p1/drawer-index.json.tmp").exists())
    }

    @Test fun blankRenameRestoresAutoTitleAndDropsEntry() {
        val s = store()
        s.rename("a", "Titre")
        s.rename("a", "   ")
        assertNull(reopened()["a"].title)
        assertTrue(reopened().all().isEmpty())
    }

    @Test fun titleIsCapped() {
        val s = store()
        s.rename("a", "x".repeat(200))
        assertEquals(ChatIndexStore.MAX_TITLE, reopened()["a"].title!!.length)
    }

    @Test fun pinKeepsFirstPinTimeAndUnpinClears() {
        val s = store()
        s.setPinned("a", true, now = 5)
        s.setPinned("a", true, now = 9)
        assertEquals(5L, s["a"].pinnedAtMillis)
        s.setPinned("a", false)
        assertFalse(reopened()["a"].pinned)
    }

    @Test fun archivingUnpinsAndUndoRestoresExactState() {
        val s = store()
        s.setPinned("a", true, now = 7)
        val before = s["a"]
        s.setArchived("a", true)
        assertFalse(s["a"].pinned)
        assertTrue(s["a"].archived)
        s.put("a", before)
        assertEquals(before, reopened()["a"])
    }

    @Test fun deleteTombstoneRestoreAndExpiry() {
        val s = store()
        s.rename("a", "Gardée")
        s.markDeleted("a", now = 100)
        assertTrue(reopened()["a"].deleted)
        assertTrue(s.expiredTombstones(now = 100 + ChatIndexStore.UNDO_WINDOW_MILLIS - 1).isEmpty())
        assertEquals(listOf("a"), s.expiredTombstones(now = 100 + ChatIndexStore.UNDO_WINDOW_MILLIS))
        s.restore("a")
        assertFalse(reopened()["a"].deleted)
        assertEquals("Gardée", reopened()["a"].title)
    }

    @Test fun forgetAndPrune() {
        val s = store()
        s.rename("a", "A"); s.rename("b", "B"); s.rename("c", "C")
        s.forget(listOf("a"))
        assertEquals(setOf("b", "c"), reopened().all().keys)
        s.prune(emptyList())
        assertEquals(setOf("b", "c"), reopened().all().keys)
        s.prune(listOf("c", "z"))
        assertEquals(setOf("c"), reopened().all().keys)
    }

    @Test fun corruptOrFutureFileReadsAsEmpty() {
        val f = File(tmp.root, "chats/p1/drawer-index.json").apply { parentFile!!.mkdirs(); writeText("{not json") }
        assertTrue(store().all().isEmpty())
        f.writeText("""{"v":99,"chats":{"a":{"title":"x"}}}""")
        assertTrue(store().all().isEmpty())
        store().rename("a", "ok")
        assertEquals("ok", reopened()["a"].title)
    }

    @Test fun projectsAreIsolated() {
        store().rename("a", "P1")
        assertNull(ChatIndexStore.forProject(tmp.root, "p2")["a"].title)
    }

    @Test fun readChatTextsSkipsWelcomeAndSurvivesGarbage() {
        val dir = File(tmp.root, "chats/p1").apply { mkdirs() }
        File(dir, "c1.json").writeText(
            """[{"id":"w","fromUser":false,"text":"Bienvenue","welcome":true},{"id":"1","fromUser":true,"text":"Ajoute le paiement Wave"}]""",
        )
        File(dir, "c2.json").writeText("garbage")
        assertEquals(listOf("Ajoute le paiement Wave"), readChatTexts(tmp.root, "p1", "c1"))
        assertTrue(readChatTexts(tmp.root, "p1", "c2").isEmpty())
        assertTrue(readChatTexts(tmp.root, "p1", "missing").isEmpty())
    }
}
