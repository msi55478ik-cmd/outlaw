package com.jarves.mh.ui

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ChatMessage
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * F2 (critic S9): the running chat at 150 % text in Arabic (RTL), the header's live label with agy's /usage gauge and
 * the timer wrapped on the second line (at the end side, which is the left in RTL). A golden under the fr_dark prefix,
 * the way the other ar goldens are guarded; same scene as ScreenShots.chatRunning.
 */
@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class F2HeaderArLargeFontShots : ScreenshotBase() {
    @Test fun chatRunning() = shot("fr_dark_f2_ar_font150_chat_running", true) {
        // R3: the live timers read a pinned clock, so the scene says 12 s however loaded the machine is.
        val now = remember { System.currentTimeMillis() }
        CompositionLocalProvider(LocalWallClock provides { now }) { WorkspaceScreen(
            state = workspaceState().withChat {
                copy(
                    messages = sampleMessages + ChatMessage(fromUser = true, text = tr("Ajoute aussi Orange Money.", "Add Orange Money too.", "أضف Orange Money أيضًا.")),
                    isRunning = true,
                    liveThinking = true,
                    liveThinkingText = tr("Le paiement Wave est déjà branché.", "Wave payment is already wired.", "الدفع عبر Wave يعمل."),
                    liveProcess = listOf(ActivityItem("Read completed", "lib/paiement.ts"), ActivityItem("Running Search", "Wave", false)),
                    taskStartedAtMillis = now - 12_000,
                )
            },
        ) }
    }
}
