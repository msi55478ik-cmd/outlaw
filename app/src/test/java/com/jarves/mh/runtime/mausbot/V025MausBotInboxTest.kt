package com.jarves.mh.runtime.mausbot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.2.5 item 7: MausBot's « À traiter » inbox brought into Outlaw (shapes measured on 0.1.144, Nov 7). */
class V025MausBotInboxTest {
    private val body = """{"botId":"b","threadId":"t","anchor":"r2","rows":[
        {"id":"r1","kind":"message","tab":"x","from":{"name":"MausBot"},"text":"Rapport du matin\nprêt","at":100,"unread":true},
        {"id":"r2","kind":"ask","from":{"name":"Chief"},"text":"Je réserve la table pour 20 h ?","at":50,"unread":true},
        {"id":"r3","kind":"result","from":{"name":"MausBot"},"text":"Fait","at":200,"unread":false},
        {"kind":"message","text":"sans id"}]}"""

    @Test fun rowsAndWhatNeedsYou() {
        val rows = MausBotInbox.parse(body)
        assertEquals(listOf("r1", "r2", "r3"), rows.map { it.id })
        assertEquals("Rapport du matin prêt", rows[0].text)
        assertEquals("Chief", rows[1].from)
        assertEquals("an ask first, read rows never", listOf("r2", "r1"), MausBotInbox.needsYou(rows).map { it.id })
        assertEquals(listOf("r1"), MausBotInbox.toAnnounce(rows, setOf("r2")).map { it.id })
        assertTrue(MausBotInbox.parse("not json").isEmpty())
        assertTrue(MausBotInbox.parse(null).isEmpty())
    }

    @Test fun signsInLikeTheWebViewAndKeepsTheTokenOutOfLogs() {
        val seen = mutableListOf<String>()
        val token = MausBotInbox.signIn("o".repeat(43)) { method, path, header, value, json ->
            seen += "$method $path ${header ?: "-"}"
            when (path) {
                MausBotPins.PAIRING_PATH -> if (value == "o".repeat(43)) 200 to """{"code":"L8RX-WFQL-V5LC","credential":"omb_pair_x"}""" else 403 to "{}"
                MausBotInbox.PAIR_PATH -> if (json!!.contains("L8RX-WFQL-V5LC")) 200 to """{"token":"omb_sess_EL0xq4W9e-YQ7-vgQBJg4E78ZIpGGpjkNMrOtq7pWbY"}""" else 400 to "{}"
                else -> 404 to "{}"
            }
        }
        assertEquals("omb_sess_EL0xq4W9e-YQ7-vgQBJg4E78ZIpGGpjkNMrOtq7pWbY", token)
        assertEquals(listOf("POST /api/auth/pairing ${MausBotPins.OWNER_HEADER}", "POST /api/auth/pair -"), seen)
        assertNull("a refused pairing stops there", MausBotInbox.signIn("bad") { _, _, _, _, _ -> 403 to "{}" })
        assertNull("not a MausBot session", MausBotInbox.sessionToken("""{"token":"abc"}"""))
    }

    @Test fun backgroundKeepsTheServerWhenTheScreenCloses() {
        assertTrue(MausBotGates.stopOnLeave(isChangingConfigurations = false, keepInBackground = false))
        assertTrue(!MausBotGates.stopOnLeave(isChangingConfigurations = false, keepInBackground = true))
        assertTrue(!MausBotGates.stopOnLeave(isChangingConfigurations = true, keepInBackground = false))
    }
}
