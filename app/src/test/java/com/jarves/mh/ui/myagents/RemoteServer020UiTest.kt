package com.jarves.mh.ui.myagents

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.remote.MemoryHostKeyPins
import com.jarves.mh.outlaw.remote.RemoteSetup
import com.jarves.mh.outlaw.remote.RemoteStep
import com.jarves.mh.outlaw.remote.RemoteTarget
import com.jarves.mh.outlaw.remote.SshResult
import com.jarves.mh.outlaw.remote.SshRunner
import com.jarves.mh.outlaw.remote.StepStatus
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 K1, screen half: the one line, the address, then one Autoriser / Refuser per step. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class RemoteServer020UiTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val ran = mutableListOf<String>()
    private val ssh = object : SshRunner {
        override suspend fun hostKey(target: RemoteTarget) = "ssh-ed25519 AAAAhost"
        override suspend fun run(target: RemoteTarget, pinned: String, command: String): SshResult { ran += command; return SshResult(0) }
    }
    private val controller = RemoteServerController(
        publicKey = { "ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIExampleKeyExampleKey outlaw" },
        setupFor = { approve -> RemoteSetup(ssh, MemoryHostKeyPins(), approve) },
    )

    @Test fun eachStepWaitsForItsOwnAutoriserAndRefuserStops() {
        compose.setContent { ScreenshotFrame(false) { ConnectServerScreen(controller, onBack = {}) } }
        compose.onNodeWithText("Copier").assertExists()
        compose.onNodeWithTag(V020_SERVER_FIELD_TAG).performTextInput("ubuntu@203.0.113.7")
        compose.onNodeWithTag(V020_SERVER_START_TAG).performClick()
        compose.waitUntil(5_000) { controller.ui.value.asking == RemoteStep.CONNECT }
        assertTrue(ran.isEmpty())
        compose.onNodeWithTag(V020_SERVER_ALLOW_TAG).performClick()
        compose.waitUntil(5_000) { controller.ui.value.asking == RemoteStep.SECURE }
        assertEquals(listOf("true"), ran)
        compose.onNodeWithTag(V020_SERVER_REFUSE_TAG).performScrollTo().performClick()
        compose.waitUntil(5_000) { !controller.ui.value.running }
        assertEquals(1, ran.size)
        assertEquals(StepStatus.REFUSED, controller.ui.value.steps[RemoteStep.SECURE.ordinal].status)
        compose.onNodeWithText("Refusé").assertExists()
        compose.onNodeWithTag(V020_SERVER_RETRY_TAG).assertExists()
    }

    @Test fun aBadAddressCannotStart() {
        compose.setContent { ScreenshotFrame(false) { ConnectServerScreen(controller, onBack = {}) } }
        compose.onNodeWithTag(V020_SERVER_FIELD_TAG).performTextInput("ubuntu@host; rm -rf /")
        compose.onNodeWithTag(V020_SERVER_START_TAG).performClick()
        compose.waitForIdle()
        assertTrue(controller.ui.value.steps.isEmpty())
        compose.onNodeWithText("Écris-la comme utilisateur@adresse.").assertExists()
    }
}
