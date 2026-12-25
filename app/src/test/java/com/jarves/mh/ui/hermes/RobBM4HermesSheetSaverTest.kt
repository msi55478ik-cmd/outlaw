package com.jarves.mh.ui.hermes

import androidx.activity.ComponentActivity
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.hermes.MemoryTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** B-M4: the Hermes edit sheet and its typed draft survive a saved-state restore (rotation, process death). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class RobBM4HermesSheetSaverTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun theTypedDraftSurvivesASavedStateRestore() {
        val tester = StateRestorationTester(compose)
        var holder: MutableState<HermesSheet?>? = null
        tester.setContent {
            val st = rememberSaveable(stateSaver = HermesSheetSaver) { mutableStateOf<HermesSheet?>(null) }
            holder = st
        }
        compose.runOnUiThread { holder!!.value = HermesSheet.Edit(MemoryTarget.USER, "Guest code sur téléphone, 4G lente. « Nouveau »", error = "trop long") }
        compose.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        assertEquals(HermesSheet.Edit(MemoryTarget.USER, "Guest code sur téléphone, 4G lente. « Nouveau »", error = "trop long"), holder!!.value)
    }

    @Test fun aConfirmSheetIsNotSavedAndAnEmptyErrorRestoresAsNone() {
        val tester = StateRestorationTester(compose)
        var holder: MutableState<HermesSheet?>? = null
        tester.setContent {
            val st = rememberSaveable(stateSaver = HermesSheetSaver) { mutableStateOf<HermesSheet?>(null) }
            holder = st
        }
        compose.runOnUiThread { holder!!.value = HermesSheet.Confirm(hermesFixture(full = false).proposals!!.first()) }
        compose.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        val state = holder!!
        assertNull(state.value)
        compose.runOnUiThread { state.value = HermesSheet.Edit(MemoryTarget.MEMORY, "x") }
        compose.waitForIdle()
        tester.emulateSavedInstanceStateRestore()
        assertEquals(HermesSheet.Edit(MemoryTarget.MEMORY, "x", null), state.value)
    }

}
