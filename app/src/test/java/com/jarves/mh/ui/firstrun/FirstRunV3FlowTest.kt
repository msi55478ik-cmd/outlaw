package com.jarves.mh.ui.firstrun

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.StartupStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Onboarding V3 state machine (Guest 2026-10-26 11:27Z « Fait un bon écran de démarrage outlaw, il est confus »):
 * at most three screens before the first chat, skip always possible, back works, a process death resumes on the same
 * screen, a setup error stays on the Ubuntu screen with its retry.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FirstRunV3FlowTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun clean() {
        context.getSharedPreferences(FirstRunStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun f(
        language: Boolean = false, engine: Boolean = false, stage: StartupStage = StartupStage.SETUP_REQUIRED,
        onboarded: Boolean = false, path: AiPath? = null, connected: Boolean = false,
    ) = FirstRunFacts(language, engine, stage, onboarded, detailedSetupProgress = true, aiPath = path, engineConnected = connected)

    @Test
    fun keyPathIsThreeScreensThenTheChat() {
        val seen = listOf(
            FirstRunFlow.step(f()),
            FirstRunFlow.step(f(language = true)),
            FirstRunFlow.step(f(true, true, path = AiPath.KEY)),
            FirstRunFlow.step(f(true, true, StartupStage.INSTALLING, path = AiPath.KEY)),
        ).distinct()
        assertEquals(listOf(FirstRunStep.WELCOME, FirstRunStep.AI, FirstRunStep.RUNTIME), seen)
        // Linux is there: nothing more to ask, the first run ends on its own (no sign-in page, no project sheet).
        assertEquals(FirstRunStep.FINISHING, FirstRunFlow.step(f(true, true, StartupStage.MODEL_SETUP, path = AiPath.KEY)))
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(f(true, true, StartupStage.READY, onboarded = true, path = AiPath.KEY)))
    }

    @Test
    fun skipAndLaterNeverAskAnythingElse() {
        assertEquals(FirstRunStep.FINISHING, FirstRunFlow.step(f(true, true, StartupStage.MODEL_SETUP, path = AiPath.LATER)))
        // An old install with no recorded path (null) is never trapped on a sign-in page either.
        assertEquals(FirstRunStep.FINISHING, FirstRunFlow.step(f(true, true, StartupStage.MODEL_SETUP, path = null)))
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(f(true, true, StartupStage.READY, onboarded = true, path = AiPath.LATER)))
    }

    @Test
    fun accountPathSignsInOnlyWhileNotConnected() {
        assertEquals(FirstRunStep.CONNECT, FirstRunFlow.step(f(true, true, StartupStage.MODEL_SETUP, path = AiPath.ACCOUNT)))
        assertEquals(FirstRunStep.FINISHING, FirstRunFlow.step(f(true, true, StartupStage.MODEL_SETUP, path = AiPath.ACCOUNT, connected = true)))
    }

    @Test
    fun backGoesToThePreviousScreen() {
        // Back on « IA » = the language/welcome fact cleared; back on « Ubuntu » (not started) = the engine fact cleared.
        assertEquals(FirstRunStep.WELCOME, FirstRunFlow.step(f(language = false, engine = false)))
        assertEquals(FirstRunStep.AI, FirstRunFlow.step(f(language = true, engine = false, path = AiPath.KEY)))
        assertTrue(FirstRunFlow.canGoBack(FirstRunStep.AI, StartupStage.SETUP_REQUIRED))
        assertTrue(FirstRunFlow.canGoBack(FirstRunStep.RUNTIME, StartupStage.SETUP_REQUIRED))
        assertTrue(FirstRunFlow.canGoBack(FirstRunStep.RUNTIME, StartupStage.ERROR))
        // A running download is not « back »: it keeps going and back sends Outlaw to the background instead.
        assertEquals(false, FirstRunFlow.canGoBack(FirstRunStep.RUNTIME, StartupStage.INSTALLING))
        assertEquals(false, FirstRunFlow.canGoBack(FirstRunStep.WELCOME, StartupStage.SETUP_REQUIRED))
    }

    @Test
    fun setupErrorStaysOnUbuntuWithRetry() {
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(f(true, true, StartupStage.ERROR, path = AiPath.KEY)))
        val ui = RuntimeDownload.ui(StartupStage.ERROR, 0f, null, online = true, pendingBytes = 0L, stalledMs = 0L)
        assertTrue(ui.canResume || ui.canStart)
    }

    @Test
    fun processDeathResumesOnTheSameScreen() {
        val before = FirstRunStore(context)
        before.seedFromLegacy(false, false)
        before.aiPath = AiPath.ACCOUNT
        before.engineChosen = true
        val after = FirstRunStore(context)
        after.seedFromLegacy(false, false)
        assertEquals(AiPath.ACCOUNT, after.aiPath)
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(f(true, after.engineChosen, path = after.aiPath)))
        assertEquals(FirstRunStep.CONNECT, FirstRunFlow.step(f(true, after.engineChosen, StartupStage.MODEL_SETUP, path = after.aiPath)))
        after.aiPath = null
        assertNull(FirstRunStore(context).aiPath)
    }

    @Test
    fun launchCheckIsNeverAFirstRunScreen() {
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(f(stage = StartupStage.CHECKING)))
    }
}
