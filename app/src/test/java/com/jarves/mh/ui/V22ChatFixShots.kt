package com.jarves.mh.ui

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * v22-chatfix (Guest 2026-10-26 13:03Z « Il y a trop d'autorisation », 5 screenshots): Guest's agy run in the real chat —
 * quiet steps folded into « 5 actions » and « 3 actions » rows around the subagent card, then the write, the long test run and the failed step with its reason.
 * Goldens fr dark / fr light / ar dark (src/test/screenshots/<prefix>_chatfix_grouped.png).
 */
abstract class V22ChatFixShots(private val prefix: String, private val dark: Boolean, private val arabic: Boolean = false) : ScreenshotBase() {
    private fun bash(cmd: String, ms: Long = 1_200L) = ActivityItem("Bash", cmd, kind = ActivityKind.TOOL, tool = "Bash", isCommand = true, durationMillis = ms, output = "")
    private fun tool(name: String, detail: String, ms: Long = 800L, failed: Boolean = false, output: String? = null) =
        ActivityItem(name, detail, kind = ActivityKind.TOOL, tool = name, durationMillis = ms, failed = failed, output = output)

    private fun run() = listOf(
        ChatMessage(fromUser = true, text = if (arabic) "تحقق من المشروع وأصلح الاختبار المعطّل." else "Vérifie le projet et corrige le test qui casse."),
        ChatMessage(
            fromUser = false, text = "", workedMillis = 78_000L,
            workItems = listOf(
                bash("ls -la /workspace/quiet-curie/ 2>/dev/null", 5_300L),
                tool("Read file", "{\"AbsolutePath\":\"/workspace/quiet-curie/README.md\"}"),
                bash("cat -n /workspace/quiet-curie/main.py | head -30"),
                bash("grep -n TODO /workspace/quiet-curie/main.py 2>/dev/null", 1_900L),
                tool("Manage subagents", "{\"Action\":\"list\"}"),
                tool("Invoke subagent", "{\"Prompt\":\"vérifie les tests\"}", 25_000L),
                tool("Read file", "{\"AbsolutePath\":\"/workspace/quiet-curie/test_main.py\"}"),
                bash("ls /workspace/quiet-curie/assets 2>/dev/null"),
                bash("wc -l main.py"),
                tool("Write file", "{\"TargetFile\":\"/workspace/quiet-curie/main.py\"}", output = "+6 -2"),
                ActivityItem("Bash", "python3 -m pytest -q", kind = ActivityKind.TOOL, tool = "Bash", isCommand = true, durationMillis = 41_000L, output = "12 passed in 40.2s"),
                tool("Manage task", "Action: kill", failed = true, output = "error: task t-3 not found (already finished)"),
            ),
        ),
        ChatMessage(
            fromUser = false,
            text = if (arabic) "تم الإصلاح: `main.py` يتعامل الآن مع القائمة الفارغة، وكل الاختبارات الـ 12 تنجح."
            else "C’est corrigé\u00A0: `main.py` gère maintenant la liste vide, et les 12\u00A0tests passent.",
        ),
    )

    @Composable private fun Chat() = CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalObsidianActions provides com.jarves.mh.ui.obsidian.ObsidianActions(installApk = {})) {
        ChatTab(
            state = ChatTabState(
                messages = run(),
                isRunning = false,
                agentKind = AgentKind.ANTIGRAVITY,
                projectName = "quiet-curie",
                composerModel = ComposerModel(label = "Argon 4", effortLabel = stringResource(R.string.chat_effort_medium), mode = AgyMode.REVIEW),
                chatId = "chatfix",
                harness = HarnessState(chatId = "chatfix"),
            ),
            actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, resume = {}),
            listState = rememberLazyListState(initialFirstVisibleItemIndex = 0),
        )
    }

    @Test fun grouped() {
        shot("${prefix}_chatfix_grouped_review", dark) { Chat() }
        // Design loop r1 (Guest Nov 9 « pas de mécanismes »): the whole finished stretch is ONE quiet « Ce que j’ai fait ›
        // » line (it was two quiet rows around the subagent's card), nothing of it shown before a tap.
        assertEquals(1, compose.onAllNodes(hasTestTag(V027_DONE_LINE_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, compose.onAllNodes(hasTestTag(QUIET_GROUP_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        // 0.2.2 B3 (A3-10): the stop on a task that had already finished is no longer a red failure (« Déjà terminée », grey).
        assertEquals(0, compose.onAllNodes(hasTestTag(TOOL_FAIL_REASON_TAG), useUnmergedTree = true).fetchSemanticsNodes().size)
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_chatfix_grouped.png")
    }

    @OptIn(com.github.takahirom.roborazzi.ExperimentalRoborazziApi::class)
    @Test fun groupedOpen() {
        shot("${prefix}_chatfix_grouped_open_tmp", dark, checkContrast = false) { Chat() }
        compose.onAllNodes(hasTestTag(V027_DONE_LINE_TAG), useUnmergedTree = true).onFirst().performClick()
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${prefix}_chatfix_grouped_open.png", RoborazziOptions(taskType = type))
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V22ChatFixShotsFrDark : V22ChatFixShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V22ChatFixShotsFrLight : V22ChatFixShots("fr_light", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V22ChatFixShotsArDark : V22ChatFixShots("ar_dark", true, arabic = true)
