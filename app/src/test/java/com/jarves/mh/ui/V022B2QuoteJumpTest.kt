package com.jarves.mh.ui

import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** OUTLAW 0.2.2 B2 item 7 (Grok): the « ↪ extrait » line of a sent bubble finds the message it quotes. */
class V022B2QuoteJumpTest {
    private fun m(text: String, user: Boolean = false) = ChatMessage(fromUser = user, text = text)

    @Test fun findsTheLatestEarlierMessageWhoseSnippetIsTheQuote() {
        val long = "Voici le plan complet pour la migration de la base : d'abord on exporte les tables, puis on vérifie les index, enfin on bascule le trafic progressivement sur la nouvelle base pendant la nuit."
        val list = listOf(m("Bonjour"), m(long), m("Autre chose"), m(ReplyQuote.compose(long, "Et pour les index ?"), user = true))
        val quote = ReplyQuote.parse(list[3].text).first!!
        assertEquals(1, ReplyQuote.findQuoted(quote, list, before = 3))
        assertEquals(2, ReplyQuote.findQuoted("Autre chose", list, before = 3))
    }

    @Test fun nothingWhenTheQuotedMessageIsNotLoaded() {
        val list = listOf(m("Autre chose"), m(ReplyQuote.compose("Un message plus ancien qui n'est plus chargé", "ok"), user = true))
        assertNull(ReplyQuote.findQuoted(ReplyQuote.parse(list[1].text).first!!, list, before = 1))
        assertNull(ReplyQuote.findQuoted("", list, before = 1))
    }
}
