package com.jarves.mh.ui.firstrun

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.runtime.RuntimeInstaller
import com.jarves.mh.ui.StartupStage
import com.jarves.mh.ui.projects.ProjectDraft
import com.jarves.mh.ui.projects.ProjectDrafts
import com.jarves.mh.ui.projects.ProjectSource
import com.jarves.mh.ui.engines.EngineId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.security.MessageDigest

/** S2: the whole first run, step by step, with a real interrupted + resumed download and a process death mid-flow. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class FirstRunFlowTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Before fun clean() {
        context.getSharedPreferences(FirstRunStore.FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    // Onboarding V3 (Guest 2026-10-26 11:27Z « Fait un bon écran de démarrage outlaw, il est confus »): the steps are now
    // Bienvenue -> IA -> Ubuntu (-> account sign-in on the account path only); the project step left the first run.
    private fun facts(
        language: Boolean = false, engine: Boolean = false, stage: StartupStage = StartupStage.SETUP_REQUIRED,
        onboarded: Boolean = false, path: AiPath? = null,
    ) = FirstRunFacts(language, engine, stage, onboarded, detailedSetupProgress = true, aiPath = path)

    @Test
    fun wholeWalkLanguageEngineRuntimeInterruptedResumedSignInProject() = runBlocking {
        val store = FirstRunStore(context)
        store.seedFromLegacy(onboardingComplete = false, runtimeSetupComplete = false)
        assertEquals(FirstRunStep.WELCOME, FirstRunFlow.step(facts()))
        assertEquals(FirstRunStep.AI, FirstRunFlow.step(facts(language = true, engine = store.engineChosen)))
        store.engineChosen = true
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(facts(true, store.engineChosen)))

        // The Linux download: cut on 4G, then (new installer = app restarted) resumed and finished.
        val payload = ByteArray(300_000) { (it % 211).toByte() }
        val sha = MessageDigest.getInstance("SHA-256").digest(payload).joinToString("") { "%02x".format(it) }
        val file = File(context.cacheDir, "runtime-downloads/flow-test.tar.zst").apply { parentFile!!.mkdirs(); delete(); File(parentFile, "$name.part").delete() }
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(facts(true, true, StartupStage.INSTALLING)))
        RangeServer(payload) { 25_000 }.use { cut ->
            runCatching { RuntimeInstaller(context).apply { retryDelayUnitMs = 1L }.downloadVerified(cut.url, file, sha) { _, _ -> } }
        }
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(facts(true, true, StartupStage.ERROR)))
        val pending = RuntimeInstaller(context).pendingDownloadBytes()
        assertTrue(pending > 0L)
        assertTrue(RuntimeDownload.ui(StartupStage.ERROR, 0f, null, true, pending, 0L).canResume)
        RangeServer(payload) { Int.MAX_VALUE }.use { good ->
            RuntimeInstaller(context).apply { retryDelayUnitMs = 1L }.downloadVerified(good.url, file, sha) { _, _ -> }
            assertEquals("bytes=$pending-", good.ranges.single())
        }
        file.delete()

        // V3: the account path signs in once Linux is there; a key or « plus tard » ends the first run on its own.
        assertEquals(FirstRunStep.CONNECT, FirstRunFlow.step(facts(true, true, StartupStage.MODEL_SETUP, path = AiPath.ACCOUNT)))
        assertEquals(FirstRunStep.FINISHING, FirstRunFlow.step(facts(true, true, StartupStage.MODEL_SETUP, path = AiPath.KEY)))
        // V3: no project is asked before the first chat (Poste starts a mission without one).
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(facts(true, true, StartupStage.READY, onboarded = true)))
        val draft = ProjectDraft(name = "Mon site")
        assertNull(ProjectDrafts.validate(draft))
        assertEquals(ProjectApprovalMode.DEMANDER, draft.mode)
    }

    @Test
    fun processDeathMidFlowLosesNothing() {
        val before = FirstRunStore(context)
        before.seedFromLegacy(false, false)
        before.engineChosen = true
        before.outlawPreselected = true
        val draft = ProjectDraft(name = "api", source = ProjectSource.GIT, gitUrl = "https://github.com/outlaw/api.git", engine = EngineId.CLAUDE_CODE, mode = ProjectApprovalMode.PLAN)
        before.saveDraft(draft)
        // The process dies: a fresh store reads the same file; the seed never overwrites the saved answers.
        val after = FirstRunStore(context)
        after.seedFromLegacy(false, false)
        assertTrue(after.engineChosen)
        assertTrue(after.outlawPreselected)
        assertEquals(draft, after.draft())
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(facts(true, after.engineChosen)))
        after.clearDraft()
        assertEquals(ProjectDraft(), FirstRunStore(context).draft())
    }

    @Test
    fun peopleComingFrom043NeverSeeTheFirstRunAgain() {
        val store = FirstRunStore(context)
        store.seedFromLegacy(onboardingComplete = true, runtimeSetupComplete = true)
        assertTrue(store.engineChosen)
        assertTrue(store.projectDone)
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(facts(true, true, StartupStage.READY, onboarded = true)))
        // A deleted Linux on an onboarded phone goes straight to the download, not back to the language.
        assertEquals(FirstRunStep.RUNTIME, FirstRunFlow.step(facts(true, true, StartupStage.SETUP_REQUIRED, onboarded = true)))
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(facts(true, true, StartupStage.ERROR, onboarded = true)))
        assertEquals(FirstRunStep.DONE, FirstRunFlow.step(facts(false, false, StartupStage.CHECKING)))
    }

    @Test
    fun frenchComesFirstAmongSevenLanguages() {
        assertEquals(7, FIRST_RUN_LANGUAGES.size)
        assertEquals("fr", FIRST_RUN_LANGUAGES.first().code)
    }
}
