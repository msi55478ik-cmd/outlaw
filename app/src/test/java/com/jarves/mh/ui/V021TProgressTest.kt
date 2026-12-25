package com.jarves.mh.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import com.jarves.mh.ui.v021.turn.Announcement
import com.jarves.mh.ui.v021.turn.PROGRESS_ANNOUNCER_TAG
import com.jarves.mh.ui.v021.turn.ProgressAnnouncements
import com.jarves.mh.ui.v021.turn.ProgressAnnouncer
import com.jarves.mh.ui.v021.turn.TurnProgress

/** OUTLAW 0.2.1 n°21: TalkBack hears « Réfléchit depuis 12 s » at most every 10 s, then « Réponse prête », « Annulé », « Échec ». */
@RunWith(AndroidJUnit4::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V021TProgressTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    @Test fun workingIsSaidAtMostEveryTenSecondsWithTheRealTime() {
        val p = ProgressAnnouncements()
        val w = TurnProgress.Working(startedAtMillis = 1_000L)
        assertNull(p.next(w, 1_000L))
        assertNull(p.next(w, 9_000L))
        assertEquals(Announcement(Announcement.Kind.WORKING, 12), p.next(w, 13_000L))
        assertNull(p.next(w, 14_000L))
        assertNull(p.next(w, 22_999L))
        assertEquals(Announcement(Announcement.Kind.WORKING, 22), p.next(w, 23_000L))
    }

    @Test fun eachEndIsSaidOnceAndOnlyAfterATurnWasSeen() {
        val p = ProgressAnnouncements()
        assertNull(p.next(TurnProgress.Done, 0L))
        p.next(TurnProgress.Working(0L), 0L)
        assertEquals(Announcement.Kind.DONE, p.next(TurnProgress.Done, 5_000L)?.kind)
        assertNull(p.next(TurnProgress.Done, 6_000L))
        p.next(TurnProgress.Working(10_000L), 10_000L)
        assertEquals(Announcement.Kind.CANCELLED, p.next(TurnProgress.Cancelled, 11_000L)?.kind)
        p.next(TurnProgress.Working(20_000L), 20_000L)
        assertEquals(Announcement.Kind.FAILED, p.next(TurnProgress.Failed, 21_000L)?.kind)
        assertNull(p.next(TurnProgress.Idle, 22_000L))
    }

    @Test fun theChatStateMapsToTheWords() {
        assertTrue(TurnProgress.of(true, 5L, false, false, false) is TurnProgress.Working)
        assertEquals(TurnProgress.Cancelled, TurnProgress.of(false, null, true, true, false))
        assertEquals(TurnProgress.Failed, TurnProgress.of(false, null, true, false, true))
        assertEquals(TurnProgress.Done, TurnProgress.of(false, null, true, false, false))
        assertEquals(TurnProgress.Idle, TurnProgress.of(false, null, false, false, false))
    }

    @Test fun theLiveRegionIsPoliteAndCarriesTheSentence() {
        var now = 0L
        val state = androidx.compose.runtime.mutableStateOf<TurnProgress>(TurnProgress.Working(0L))
        compose.mainClock.autoAdvance = false
        compose.setContent { ScreenshotFrame(false) { ProgressAnnouncer(state.value, clock = { now }, tickMs = 1_000L) } }
        compose.onNodeWithTag(PROGRESS_ANNOUNCER_TAG, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, androidx.compose.ui.semantics.LiveRegionMode.Polite))
        now = 12_000L
        compose.mainClock.advanceTimeBy(1_100L)
        compose.waitForIdle()
        compose.onNodeWithTag(PROGRESS_ANNOUNCER_TAG, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Réfléchit depuis 12 s")))
        compose.runOnIdle { state.value = TurnProgress.Cancelled }
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(100L)
        compose.waitForIdle()
        compose.onNodeWithTag(PROGRESS_ANNOUNCER_TAG, useUnmergedTree = true)
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf("Annulé")))
    }
}
