package com.jarves.mh.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.selfimprove.Proposal
import com.jarves.mh.ui.firstrun.FirstRunLanguageStep
import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.obsidian.ObsidianHeader
import com.jarves.mh.ui.obsidian.ObsidianIdleHero
import com.jarves.mh.ui.obsidian.SelfImproveReviewSheet
import com.jarves.mh.ui.poste.PosteActions
import com.jarves.mh.ui.poste.PosteComposer
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.PosteScreen
import com.jarves.mh.ui.poste.PosteUiState
import com.jarves.mh.ui.poste.ProjectChip
import com.jarves.mh.ui.poste.RecentGroup
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * OBSIDIAN v3 in real Compose (AUDIT v3 / mockups v3_*): home, chat with its one-line trace (closed and sprung open),
 * drawer, Studio and welcome, from the app's own composables. Review shots under build/outputs/roborazzi.
 */
abstract class ObsidianV3Shots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private fun n(name: String) = "${prefix}_obs_v3_$name"
    private val web = ProjectChip("p1", "outlaw-web", 4)

    @Test fun home() = shot(n("home"), dark) {
        PosteScreen(
            PosteUiState(projects = listOf(web, ProjectChip("p2", "ttf", 2)), project = web),
            PosteActions(),
            header = { ObsidianHeader(projectName = "outlaw-web", branch = "main", onMenu = {}, onPill = {}, onNew = null, showMore = false, showPill = false) },
            idle = { ObsidianIdleHero() },
            composer = { PosteComposer("outlaw-web", { true }) },
        )
    }

    private fun tracedAnswer() = listOf(
        ChatMessage(fromUser = true, text = "Passe le bouton du thème en pilule de verre et lance le build."),
        ChatMessage(
            fromUser = false,
            text = "C’est fait : `ThemeToggle.kt` utilise maintenant la pilule de verre, et le build passe. L’APK de debug est prêt.",
            workedMillis = 11_000L,
            workItems = listOf(
                ActivityItem("Read", "app/src/main/java/ui/ThemeToggle.kt", tool = "Read", durationMillis = 300L),
                ActivityItem("Read", "app/src/main/java/ui/theme/Glass.kt", tool = "Read", durationMillis = 200L),
                ActivityItem("Edit", "{\"Path\":\"/workspace/outlaw-web/app/src/main/java/ui/ThemeToggle.kt\"}", tool = "Edit", durationMillis = 900L, output = "+24 -3"),
                ActivityItem(
                    "Bash", "outlaw-apk-build", tool = "Bash", isCommand = true, durationMillis = 14_000L,
                    output = "BUILD SUCCESSFUL in 14s\napp/build/outputs/apk/debug/app-debug.apk",
                ),
            ),
        ),
    )

    @Composable private fun Chat(messages: List<ChatMessage>) = ChatTab(
        state = ChatTabState(
            messages = messages,
            isRunning = false,
            agentKind = AgentKind.ANTIGRAVITY,
            projectName = "outlaw-web",
            composerModel = ComposerModel(label = "Antigravity", effortLabel = stringResource(R.string.chat_effort_medium), mode = AgyMode.REVIEW),
            chatId = "obs-v3",
            harness = HarnessState(chatId = "obs-v3"),
        ),
        actions = ChatTabActions(retry = {}, editLast = {}, openModelSheet = {}, resume = {}),
        listState = rememberLazyListState(initialFirstVisibleItemIndex = 0),
    )

    @Test fun chatTrace() = shot(n("chat_trace"), dark) {
        CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalObsidianActions provides com.jarves.mh.ui.obsidian.ObsidianActions(installApk = {})) {
            Chat(tracedAnswer())
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun chatTraceOpen() {
        shot(n("chat_trace_open_tmp"), dark, checkContrast = false) {
            CompositionLocalProvider(com.jarves.mh.ui.obsidian.LocalObsidianActions provides com.jarves.mh.ui.obsidian.ObsidianActions(installApk = {})) {
                Chat(tracedAnswer())
            }
        }
        // Design loop r1 (Guest Nov 9 « pas de mécanismes »): no « 11 étapes » counter left to open; the trace's notes stay quiet.
        org.junit.Assert.assertTrue(compose.onAllNodes(hasClickAction() and hasText("11", substring = true), useUnmergedTree = false).fetchSemanticsNodes().isEmpty())
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitForIdle()
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/${n("chat_trace_open")}.png", RoborazziOptions(taskType = type))
    }

    private fun row(id: String, title: String, project: String, age: ChatAge?) =
        PosteRow(missionId = id, projectId = "p1", title = title, status = RowStatus.Done(null, ""), tone = RowTone.Neutral, age = age, projectName = project)

    @Test fun drawer() = shot(n("drawer"), dark) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(0.84f)) {
            ObsidianDrawerContent(
                DrawerUi(
                    projects = listOf(web, ProjectChip("p2", "ttf", 2)),
                    currentProjectId = "p1",
                    groups = listOf(
                        RecentGroup(ChatAge.TODAY, listOf(row("m1", "Bouton thème en pilule", "outlaw-web", ChatAge.TODAY), row("m2", "Corriger le build Gradle", "outlaw-web", ChatAge.TODAY))),
                        RecentGroup(ChatAge.YESTERDAY, listOf(row("m3", "Tests hors ligne du panier", "ttf", ChatAge.YESTERDAY))),
                    ),
                    proposals = 2,
                    linuxReady = true,
                ),
                DrawerActions(),
            )
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    @Test fun studio() {
        val ui = OutlawSelfImproveUi(
            loaded = true,
            off = false,
            pending = listOf(
                Proposal(
                    id = "p1",
                    summary = "Relire le fichier avant chaque modification",
                    files = mapOf("prompts/system.md" to "Relis toujours un fichier avant de le modifier."),
                    evidence = "3 modifications sur 10 écrasaient un changement récent.",
                    cause = "Le prompt système ne demande pas de relire le fichier.",
                    predictedGain = "+14 %",
                    risk = "faible",
                ),
                Proposal(id = "p2", summary = "Build hors ligne d’abord", files = mapOf("scripts/build.sh" to "outlaw-apk-build --offline"), predictedGain = "+6 %"),
            ),
        )
        shot(n("studio_tmp"), dark, checkContrast = false) { SelfImproveReviewSheet(ui, onDismiss = {}) }
        val type = if (provideRoborazziContext().options.taskType.isEnabled()) RoborazziTaskType.Record else RoborazziTaskType.None
        captureScreenRoboImage("build/outputs/roborazzi/${n("studio")}.png", RoborazziOptions(taskType = type))
    }

    @Test fun welcome() = shot(n("welcome"), dark) { FirstRunLanguageStep("fr", {}, {}) }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ObsidianV3ShotsFrDark : ObsidianV3Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ObsidianV3ShotsFrLight : ObsidianV3Shots("fr_light", false)
