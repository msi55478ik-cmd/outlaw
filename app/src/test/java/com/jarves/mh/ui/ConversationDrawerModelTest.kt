package com.jarves.mh.ui

import com.jarves.mh.model.ProjectChat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class ConversationDrawerModelTest {
    private val now = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 14, 15, 0, 0) }.timeInMillis
    private val day = 86_400_000L
    private val title: (ProjectChat) -> String = { it.title }
    private fun chat(id: String, t: String, ago: Long) = ProjectChat(id = id, title = t, updatedAtMillis = now - ago)

    private val chats = listOf(
        chat("today", "Page panier", 3_600_000),
        chat("yday", "Paiement Wave", day),
        chat("week", "Corriger le build", 3 * day),
        chat("old", "Paramètres réseau", 30 * day),
        chat("arch", "Vieille idée", 2 * day),
        chat("del", "Supprimée", 1_000),
    )
    private val meta = mapOf(
        "week" to ChatMeta(pinnedAtMillis = 1),
        "old" to ChatMeta(pinnedAtMillis = 2, title = "Réglages réseau"),
        "arch" to ChatMeta(archived = true),
        "del" to ChatMeta(deletedAtMillis = 5),
    )

    @Test fun ages() {
        assertEquals(ChatAge.TODAY, chatAge(now - 60_000, now))
        assertEquals(ChatAge.YESTERDAY, chatAge(now - day, now))
        assertEquals(ChatAge.WEEK, chatAge(now - 6 * day, now))
        assertEquals(ChatAge.EARLIER, chatAge(now - 8 * day, now))
    }

    @Test fun listingPinnedFirstThenDatedHidesArchivedAndDeleted() {
        val l = drawerListing(chats, meta, title, now)
        val pinned = l.groups.first() as DrawerGroup.Pinned
        assertEquals(listOf("old", "week"), pinned.chats.map { it.id }) // most recently pinned first
        assertEquals("Réglages réseau", pinned.chats.first().title) // rename wins
        val dated = l.groups.drop(1).map { it as DrawerGroup.Dated }
        assertEquals(listOf(ChatAge.TODAY, ChatAge.YESTERDAY), dated.map { it.age })
        assertEquals(listOf("today", "yday"), dated.flatMap { it.chats }.map { it.id })
        assertEquals(1, l.archivedCount)
    }

    @Test fun emptyListing() {
        val l = drawerListing(emptyList(), emptyMap(), title, now)
        assertTrue(l.isEmpty)
        assertEquals(0, l.archivedCount)
    }

    @Test fun archivedList() {
        assertEquals(listOf("arch"), archivedChats(chats, meta, title).map { it.id })
    }

    @Test fun searchIsAccentAndCaseInsensitiveAndUsesRenamedTitles() {
        assertEquals(listOf("old"), drawerSearch(chats, meta, title, "REGLAGES").map { it.id })
        assertTrue(drawerSearch(chats, meta, title, "paramètres").isEmpty()) // old title no longer shown
        assertEquals(listOf("arch"), drawerSearch(chats, meta, title, "idee").map { it.id }) // archived included
        assertTrue(drawerSearch(chats, meta, title, "supprim").isEmpty()) // deleted never
        assertTrue(drawerSearch(chats, meta, title, "   ").isEmpty())
    }

    @Test fun titleHitsBeforeBodyHitsWithSnippet() {
        val r = drawerSearch(chats, meta, title, "wave", bodyHits = mapOf("today" to "…bouton Payer avec Wave…", "yday" to "dup"))
        assertEquals(listOf("yday", "today"), r.map { it.id })
        assertEquals(null, r[0].snippet)
        assertEquals("…bouton Payer avec Wave…", r[1].snippet)
    }

    @Test fun bodySearchFindsTextAndCapsHits() {
        val texts = mapOf("a" to listOf("rien"), "b" to listOf("Le build échoue sur Gradle 8.14"), "c" to listOf("echoue aussi"))
        val hits = searchChatBodies("échoue", listOf("a", "b", "c"), load = { texts[it].orEmpty() })
        assertEquals(setOf("b", "c"), hits.keys)
        assertTrue(hits.getValue("b").contains("échoue"))
        assertEquals(1, searchChatBodies("echoue", listOf("a", "b", "c"), load = { texts[it].orEmpty() }, limit = 1).size)
        assertTrue(searchChatBodies("e", listOf("b"), load = { texts[it].orEmpty() }).isEmpty()) // 1 char: titles only
    }

    @Test fun snippetCentersOnMatchWithEllipses() {
        val text = "Voici un long message. ".repeat(6) + "Le bouton Payer avec Wave ouvre le lien. " + "Fin du message. ".repeat(6)
        val s = snippetAround(text, searchKey("wave"))
        assertTrue(s, s.startsWith("…") && s.endsWith("…"))
        assertTrue(s, s.contains("Payer avec Wave"))
        assertTrue(s.length < 100)
        assertEquals("court texte", snippetAround("court   texte", "texte"))
    }
}
