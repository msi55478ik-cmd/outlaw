package com.jarves.mh.ui.myagents

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.ui.ScreenshotFrame
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.0 O1 + O2: the relay line between agents, « Jules a retenu : … » and « Oublier ». */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class Teamwork020Test {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()
    private val jules = PersonalAgent(id = "a1", name = "Jules", role = "")

    @Test fun forgetRemovesExactlyThatNote() {
        val mem = "## 1 nov.\nGuest préfère le train.\n\n## 2 nov.\nSon chat s’appelle Ferrari.\nIl travaille le matin."
        assertEquals("## 1 nov.\nGuest préfère le train.\n\n## 2 nov.\nIl travaille le matin.", MemoryForget.remove(mem, "Son chat s’appelle Ferrari."))
        assertEquals("## 2 nov.\nSon chat s’appelle Ferrari.\nIl travaille le matin.", MemoryForget.remove(mem, "Guest préfère le train."))
        assertEquals(mem, MemoryForget.remove(mem, "absent"))
    }

    @Test fun keptLineThenForget() {
        var forgotten: String? = null
        compose.setContent {
            ScreenshotFrame(false) {
                CompositionLocalProvider(LocalChatAgent provides jules, LocalForgetMemory provides { n: String -> forgotten = n }) { AgentMemoryNote("Guest préfère le train.") }
            }
        }
        compose.onNodeWithText("Jules a retenu\u202f: Guest préfère le train.", substring = true).assertExists().performClick()
        compose.onNodeWithTag(MEMORY_FORGET_TAG).performClick()
        assertEquals("Guest préfère le train.", forgotten)
        compose.onNodeWithText("Jules l’a oublié").assertExists()
    }

    @Test fun relayAsksThenDone() {
        compose.setContent {
            ScreenshotFrame(false) {
                androidx.compose.foundation.layout.Column {
                    RelayPill("Jules", DelegateeUi("Todd", null, DelegateeState.SENT)) {}
                    RelayPill("Jules", DelegateeUi("Opal", null, DelegateeState.REPLIED)) {}
                }
            }
        }
        // 0.2.5 (steer 3): names inside the app's words are bidi-isolated (FSI … PDI).
        compose.onNodeWithText("\u2068Jules\u2069 demande à \u2068Todd\u2069…").assertExists()
        compose.onNodeWithText("\u2068Opal\u2069 · fini").assertExists()
    }
}
