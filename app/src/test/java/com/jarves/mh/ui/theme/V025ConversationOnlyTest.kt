package com.jarves.mh.ui.theme

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.5 item 6 (Hermes « verbose vs conversation only »): a finished turn's work lines can leave the thread. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V025ConversationOnlyTest {
    @Test fun savedAndOnlyForFinishedTurns() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        ChatDetails.setConversationOnly(ctx, true)
        ChatDetails.setConversationOnly(ctx, false)
        ChatDetails.load(ctx)
        assertFalse(ChatDetails.conversationOnly)
        assertFalse(ChatDetails.hidesWork(turnRunning = false))
        ChatDetails.setConversationOnly(ctx, true)
        ChatDetails.load(ctx)
        assertTrue(ChatDetails.conversationOnly)
        assertTrue(ChatDetails.hidesWork(turnRunning = false))
        // While the agent works, its steps stay visible (Stop / steer need them).
        assertFalse(ChatDetails.hidesWork(turnRunning = true))
        ChatDetails.setConversationOnly(ctx, false)
    }
}
