package com.jarves.mh.outlaw.agents

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.7 item 3: a room automation's webhook no longer needs the app on screen (it was queued for the open app only). */
@RunWith(androidx.test.ext.junit.runners.AndroidJUnit4::class)
@Config(sdk = [35])
class V027HookBackgroundTest {
    private val token = "a".repeat(30)

    @After fun reset() { BuzzHooks.background = null; while (BuzzHooks.calls.tryReceive().isSuccess) Unit }

    @Test fun withTheAppClosed_theTokenRunsInTheBackground() {
        val ran = mutableListOf<String>()
        BuzzHooks.background = { _, t -> ran += t }
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>()
        assertTrue(BuzzHooks.receive(app, token))
        assertEquals(listOf(token), ran)
        assertTrue("not queued twice for the open app", BuzzHooks.calls.tryReceive().isFailure)
    }

    @Test fun aBadTokenDoesNothing() {
        val ran = mutableListOf<String>()
        BuzzHooks.background = { _, t -> ran += t }
        assertFalse(BuzzHooks.receive(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>(), "short"))
        assertFalse(BuzzHooks.receive(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.app.Application>(), "x".repeat(30) + "!"))
        assertTrue(ran.isEmpty())
    }

    @Test fun withoutTheBackgroundDoor_theOpenAppStillGetsIt() {
        assertTrue(BuzzHooks.receive(null, token))
        assertEquals(token, BuzzHooks.calls.tryReceive().getOrNull())
    }
}
