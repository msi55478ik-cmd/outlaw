package com.jarves.mh.ui.picker

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.MainViewModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * v2i round 2 (code critic MUST 2, pre-existing since b4a2ede0): the « Vérifier » command field of « Moteur et modèle »
 * is controlled by the view model, which trimmed on every keystroke — a space typed after « npm » vanished and the next
 * letter gave « npmt ». The field must keep exactly what was typed; the command is trimmed where it runs.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class VerifyCommandTypingTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun aSpaceTypedInTheVerifyCommandIsKept() {
        val vm = MainViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()
        // Keystroke by keystroke, the way the controlled field calls it.
        "npm test".forEachIndexed { i, _ ->
            val typed = "npm test".take(i + 1)
            vm.setVerifyCommand(typed)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("after typing « $typed »", typed, vm.state.value.verifyCommand)
        }
        assertEquals("npm test", vm.state.value.verifyCommand)
    }

    @Test
    fun theCommandStaysCappedAt500Characters() {
        val vm = MainViewModel(app)
        vm.setVerifyCommand("x".repeat(600))
        assertEquals(500, vm.state.value.verifyCommand.length)
    }

    // v21 (v2i open items): a key typed into the command never reaches the project's settings in clear, and the settings
    // are written once typing pauses, not on every keystroke. RED on f3c779b1.
    private fun projectVm(): Pair<MainViewModel, String> {
        val vm = MainViewModel(app)
        shadowOf(Looper.getMainLooper()).idle()
        org.junit.Assert.assertTrue(vm.startFreeChat("Bonjour")); shadowOf(Looper.getMainLooper()).idle()
        val p = vm.state.value.activeProject?.id
        org.junit.Assert.assertNotNull(p)
        vm.stopTask(); shadowOf(Looper.getMainLooper()).idle()
        return vm to p!!
    }

    private fun settle(ms: Long) { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(ms)) }

    @Test
    fun aKeyTypedIntoTheCommandIsNeverSavedInClear() {
        val (vm, p) = projectVm()
        vm.setVerifyCommand("npm test"); settle(MainViewModel.VERIFY_SAVE_DEBOUNCE_MS + 100)
        assertEquals("npm test", vm.projectSettings.load(p)?.verifyCommand)
        val key = "sk-ant-" + "api03-Zq7Lm2Np8Rt4Vx6Bc1Df3Gh5Jk9"
        vm.setVerifyCommand("ANTHROPIC_API_KEY=$key npm test"); settle(MainViewModel.VERIFY_SAVE_DEBOUNCE_MS + 100)
        val raw = vm.projectSettings.raw(p).orEmpty()
        org.junit.Assert.assertFalse("the key is in the settings: $raw", raw.contains(key))
        assertEquals("the last key-free command stays", "npm test", vm.projectSettings.load(p)?.verifyCommand)
        assertEquals("the field keeps what was typed", "ANTHROPIC_API_KEY=$key npm test", vm.state.value.verifyCommand)
    }

    @Test
    fun theSettingsAreWrittenOnceTypingPauses() {
        val (vm, p) = projectVm()
        "pnpm test".forEachIndexed { i, _ -> vm.setVerifyCommand("pnpm test".take(i + 1)); settle(50) }
        org.junit.Assert.assertNotEquals("not written mid-typing", "pnpm test", vm.projectSettings.load(p)?.verifyCommand)
        settle(MainViewModel.VERIFY_SAVE_DEBOUNCE_MS + 100)
        assertEquals("pnpm test", vm.projectSettings.load(p)?.verifyCommand)
    }

    // v21 critic R1 S2: a key saved in clear by 2.0 is scrubbed from disk on first load (it still runs this session).
    @Test
    fun aKeySavedByAnOlderVersionIsScrubbedOnLoad() {
        val (vm, p) = projectVm()
        val key = "sk-ant-" + "api03-Hh2Kk4Mm6Pp8Rr1Tt3Vv5Xx7"
        vm.projectSettings.save(p, com.jarves.mh.data.ProjectAgentSettings(verifyCommand = "ANTHROPIC_API_KEY=$key npm test"))
        // The project's settings are read back (project open, engine change, modes reload).
        vm.applyAgentSettingsForProject(p); shadowOf(Looper.getMainLooper()).idle()
        org.junit.Assert.assertFalse(vm.projectSettings.raw(p).orEmpty().contains(key))
        assertEquals("this session keeps it", "ANTHROPIC_API_KEY=$key npm test", vm.state.value.verifyCommand)
    }

    // v21 critic R1 S3: a project reload inside the debounce window neither drops nor reverts the edit.
    @Test
    fun aReloadInsideTheDebounceWindowKeepsTheEdit() {
        val (vm, p) = projectVm()
        vm.setVerifyCommand("yarn test")
        vm.applyAgentSettingsForProject(p); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("yarn test", vm.state.value.verifyCommand)
        assertEquals("flushed on the reload", "yarn test", vm.projectSettings.load(p)?.verifyCommand)
    }
}
