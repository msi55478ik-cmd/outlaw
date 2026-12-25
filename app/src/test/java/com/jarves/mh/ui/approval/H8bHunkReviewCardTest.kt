package com.jarves.mh.ui.approval

import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** H8b: the « Te demande » card's per-hunk review — a subset only through allowHunks, never « Toujours ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class H8bHunkReviewCardTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val two = listOf(
        HunkChoice("h1", "app/A.kt", "@@ -1,2 +1,3 @@", 1, 0),
        HunkChoice("h2", "app/A.kt", "@@ -10,2 +11,2 @@", 1, 1),
    )
    private val ask = TeDemandeSamples.file.copy(hunks = two, alwaysScope = "app/A.kt")

    private fun show(port: FakeApprovalPort) {
        port.set(listOf(ask))
        compose.setContent {
            ScreenshotFrame(false) { TeDemandeCard(port.asks.collectAsState().value.first(), port, reduceMotion = true) }
        }
    }

    @Test fun everyHunkKeptIsThePlainAllow() {
        val port = FakeApprovalPort()
        show(port)
        compose.onNodeWithTag("te_demande_hunks").assertExists()
        compose.onNodeWithTag("te_demande_always").assertExists()
        compose.onNodeWithText("Autoriser").performClick()
        compose.waitForIdle()
        assertEquals(listOf("allow:${ask.requestId}"), port.calls)
    }

    @Test fun aSubsetGoesThroughAllowHunksAndHidesAlways() {
        val port = FakeApprovalPort()
        show(port)
        compose.onNodeWithTag("te_demande_hunk_h2").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("te_demande_always").assertDoesNotExist()
        compose.onNodeWithText("Autoriser 1/2 morceaux").performClick()
        compose.waitForIdle()
        assertEquals(listOf("hunks:${ask.requestId}:h1"), port.calls)
    }

    @Test fun noHunkKeptCannotAllow() {
        val port = FakeApprovalPort()
        show(port)
        compose.onNodeWithTag("te_demande_hunk_h1").performClick()
        compose.onNodeWithTag("te_demande_hunk_h2").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Autoriser 0/2 morceaux").performClick()
        compose.waitForIdle()
        assertTrue(port.calls.isEmpty())
    }

    @Test fun aSurfaceWithoutSubsetSupportRefusesInsteadOfAllowingAll() {
        val calls = mutableListOf<String>()
        val actions = object : TeDemandeActions {
            override fun allow(requestId: String) { calls += "allow" }
            override fun refuse(requestId: String) { calls += "refuse" }
            override fun alwaysAllow(requestId: String) { calls += "always" }
            override fun answer(requestId: String, text: String) {}
            override fun resume(requestId: String) {}
            override fun seeAll(requestId: String) {}
        }
        actions.allowHunks("r1", listOf("h1"))
        assertEquals(listOf("refuse"), calls)
    }

    @Test fun mapperOffersHunksOnlyForTwoOrMore() {
        val diff = "--- a/app/A.kt\n+++ b/app/A.kt\n@@ -1,2 +1,3 @@\n a\n+b\n c\n@@ -10,2 +11,2 @@\n-x\n+y\n z\n"
        val choices = TeDemandeMapper.hunkChoices(diff)
        assertEquals(listOf("h1", "h2"), choices.map { it.id })
        assertEquals(1, choices[0].added)
        assertEquals(1, choices[1].removed)
        val one = "--- a/app/A.kt\n+++ b/app/A.kt\n@@ -1,2 +1,3 @@\n a\n+b\n c\n"
        assertTrue(TeDemandeMapper.hunkChoices(one).isEmpty())
    }
}
