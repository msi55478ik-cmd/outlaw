package com.jarves.mh.ui

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.model.AgentKind
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * F2 fix round (critic S2, commit 1bbdcec9): the Hermes Agent / OpenClaw key is asked of OpenRouter before it is saved.
 * Before the fix, « Oublier » tapped while that check was still waiting on the network did not stop it: the answer came
 * back afterwards and the key was saved again, so the engine read « Connecté » with a key the person had just removed.
 * The real view model and its real vault; the network call is replaced by one that waits until the test lets it answer.
 * The JVM has no Android Keystore, so a software one stands in ([SoftwareAndroidKeyStore]); without it every save threw
 * and the Oublier cases passed for nothing (r5, 2026-10-27: the control below failed, which is what it is there for).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F2KeyCheckForgetTest {
    private val app get() = ApplicationProvider.getApplicationContext<android.app.Application>()
    private val original = OpenRouterKeyCheck.status
    @Before fun keystore() = SoftwareAndroidKeyStore.install()
    @After fun restore() { OpenRouterKeyCheck.status = original; SoftwareAndroidKeyStore.uninstall() }

    private fun waitUntil(what: String, cond: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!cond() && System.currentTimeMillis() < deadline) Thread.sleep(10)
        assertTrue(what, cond())
    }

    /** Taps « Oublier » while the check is in flight, then lets OpenRouter accept the key. */
    private fun forgetDuringCheck(kind: AgentKind, interruptible: Boolean): MainViewModel {
        val vm = MainViewModel(app)
        val asked = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val answered = CountDownLatch(1)
        OpenRouterKeyCheck.status = {
            asked.countDown()
            try {
                if (interruptible) {
                    answer.await(10, TimeUnit.SECONDS)
                } else {
                    // A blocking socket read does not wake on an interrupt: wait for the answer whatever happens.
                    val until = System.currentTimeMillis() + 10_000
                    while (answer.count > 0 && System.currentTimeMillis() < until) {
                        try { answer.await(50, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { /* keep waiting */ }
                    }
                }
                200
            } finally { answered.countDown() }
        }
        vm.acpAuth.saveToken(kind, "sk-or-v1-forgotten")
        assertTrue("the check reached OpenRouter", asked.await(10, TimeUnit.SECONDS))
        assertTrue("the check runs", vm.acpAuth.ui.value.running)

        vm.acpAuth.forgetToken(kind)
        answer.countDown()
        assertTrue("OpenRouter's answer came back", answered.await(10, TimeUnit.SECONDS))
        Thread.sleep(300) // whatever the late answer would do, it has done it by now
        return vm
    }

    @Test fun oublierDuringTheCheckSavesNothingAfterwards() {
        val vm = forgetDuringCheck(AgentKind.HERMES_AGENT, interruptible = true)
        assertFalse("the forgotten key is not saved back", vm.acpAuth.hasToken(AgentKind.HERMES_AGENT))
        val ui = vm.acpAuth.ui.value
        assertNotEquals("the card does not read accepted", OpenRouterKeyCheck.Result.OK, ui.keyCheck)
        assertFalse("nothing runs any more", ui.running)
    }

    @Test fun aCheckThatIgnoresTheInterruptStillSavesNothing() {
        // The HTTP call itself may not stop on cancel; the save is guarded after it.
        val vm = forgetDuringCheck(AgentKind.OPENCLAW, interruptible = false)
        assertFalse("the forgotten key is not saved back", vm.acpAuth.hasToken(AgentKind.OPENCLAW))
        assertNotEquals(OpenRouterKeyCheck.Result.OK, vm.acpAuth.ui.value.keyCheck)
    }

    @Test fun withoutOublierTheAcceptedKeyIsSaved() {
        // The control: the same check, left alone, does save (so the two tests above prove the cancel, not a dead save).
        val vm = MainViewModel(app)
        OpenRouterKeyCheck.status = { 200 }
        vm.acpAuth.saveToken(AgentKind.HERMES_AGENT, "sk-or-v1-kept")
        waitUntil("the accepted key is saved") { vm.acpAuth.hasToken(AgentKind.HERMES_AGENT) }
        waitUntil("the card reads accepted") { vm.acpAuth.ui.value.keyCheck == OpenRouterKeyCheck.Result.OK }
        vm.acpAuth.forgetToken(AgentKind.HERMES_AGENT)
        assertFalse(vm.acpAuth.hasToken(AgentKind.HERMES_AGENT))
    }

    @Test fun aKeyCheckLeavesAnotherEnginesSignInStateAlone() {
        // Before the fix the check shared the sign-in's job and wrote its result over whatever card was showing.
        val vm = MainViewModel(app)
        val answer = CountDownLatch(1)
        OpenRouterKeyCheck.status = { answer.await(10, TimeUnit.SECONDS); 401 }
        vm.acpAuth.saveToken(AgentKind.HERMES_AGENT, "sk-or-v1-bad")
        vm.acpAuth.saveToken(AgentKind.CURSOR, "cursor-token") // the card now belongs to Cursor
        answer.countDown()
        Thread.sleep(300)
        val ui = vm.acpAuth.ui.value
        assertEquals(AgentKind.CURSOR, ui.agent)
        assertFalse("Hermes's refusal is not written onto Cursor's card", ui.failed)
        assertEquals(null, ui.keyCheck)
        assertFalse(vm.acpAuth.hasToken(AgentKind.HERMES_AGENT))
        vm.acpAuth.forgetToken(AgentKind.CURSOR)
    }

    @Test fun anAcceptedKeyTheVaultCannotStoreReadsFailedNotConnected() {
        // A Keystore that fails on the phone must not crash the app from the check's coroutine, nor read « accepted ».
        SoftwareAndroidKeyStore.uninstall()
        val vm = MainViewModel(app)
        OpenRouterKeyCheck.status = { 200 }
        vm.acpAuth.saveToken(AgentKind.HERMES_AGENT, "sk-or-v1-unstorable")
        waitUntil("the check ends") { !vm.acpAuth.ui.value.running }
        val ui = vm.acpAuth.ui.value
        assertTrue("the card says it failed", ui.failed)
        assertNotEquals(OpenRouterKeyCheck.Result.OK, ui.keyCheck)
        assertFalse(vm.acpAuth.hasToken(AgentKind.HERMES_AGENT))
    }
}
