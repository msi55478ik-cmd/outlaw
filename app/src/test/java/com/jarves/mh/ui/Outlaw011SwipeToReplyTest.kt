package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Outlaw 0.1.1 H (Guest 2026-10-31: swipe to reply, like WhatsApp): a swipe toward the end answers the message (toward the
 * start in RTL), TalkBack has « Répondre »; the reply carries the quote to the agent and the bubble shows it, never the `>`.
 * RED on fee097c7 (no reply at all).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr")
class Outlaw011SwipeToReplyTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    @Test fun theQuoteTravelsWithTheReply_andTheBubbleShowsItAsAStrip() {
        val sent = ReplyQuote.compose("Le build casse sur\n\nla page Réglages", "Corrige ça")
        assertEquals("> Le build casse sur la page Réglages\n\nCorrige ça", sent)
        assertEquals("Le build casse sur la page Réglages" to "Corrige ça", ReplyQuote.parse(sent))
        assertNull(ReplyQuote.parse("Bonjour\n\nà toi").first)
        assertTrue(ReplyQuote.snippet("x".repeat(400)).length <= ReplyQuote.MAX)
        // A reply to a reply quotes the words, not the earlier quote.
        assertEquals("Corrige ça", ReplyQuote.snippet(sent))
        assertTrue(ReplyQuote.canReply(ChatMessage(id = "a", text = "Fait.", fromUser = false)))
        assertTrue(!ReplyQuote.canReply(ChatMessage(id = "b", text = "", fromUser = false)))
    }

    private fun swipe(rtl: Boolean, toEnd: Boolean): Int {
        var replies = 0
        compose.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(Modifier.fillMaxWidth().height(64.dp).testTag("m").swipeToReply { replies++ })
            }
        }
        compose.onNodeWithTag("m").performTouchInput { if (toEnd == !rtl) swipeRight() else swipeLeft() }
        compose.waitForIdle()
        return replies
    }

    @Test fun swipeTowardTheEndReplies() = assertEquals(1, swipe(rtl = false, toEnd = true))

    @Test fun swipeTheOtherWayDoesNot() = assertEquals(0, swipe(rtl = false, toEnd = false))

    @Test fun inRtlTheSwipeMirrors() = assertEquals(1, swipe(rtl = true, toEnd = true))

    @Test fun talkBackHasRepondre() {
        var replies = 0
        compose.setContent { Box(Modifier.fillMaxWidth().height(64.dp).testTag("m").swipeToReply { replies++ }) }
        val actions = compose.onNodeWithTag("m").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals("Répondre", actions.single().label)
        actions.single().action()
        assertEquals(1, replies)
    }
}
