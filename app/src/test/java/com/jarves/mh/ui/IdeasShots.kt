package com.jarves.mh.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziTaskType
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.github.takahirom.roborazzi.provideRoborazziContext
import com.jarves.mh.R
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.FileDecision
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.harness.TurnReviewer
import com.jarves.mh.hooks.ProjectApprovalMode
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.AutoKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.outlaw.run.QueueBlocker
import com.jarves.mh.outlaw.run.ScheduleRepeat
import com.jarves.mh.outlaw.run.ScheduleRun
import com.jarves.mh.outlaw.run.ScheduleRunState
import com.jarves.mh.outlaw.ux.LoadedContext
import com.jarves.mh.ui.tools.LoadedContextPage
import org.junit.Test
import org.robolectric.annotation.Config

/** IDEAS-1c goldens: the Autonomie card's run history, the « Passer en arrière-plan » shell card, « Ce que l'agent a chargé ». */
abstract class IdeasShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @Test fun autonomyHistory() {
        val m = ProjectApprovalMode.DEMANDER
        compose.setContent {
            ScreenshotFrame(dark) {
                androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                    OutlawAutonomyCard(
                        OutlawAutonomyUi(
                            visible = true,
                            schedules = listOf(
                                OutlawScheduleRow("a", "Lancer les tests", ScheduleRepeat.WEEKDAYS, 1L, true, history = listOf(
                                    ScheduleRun("sched-a-1", 3L, m, ScheduleRunState.DELIVERED),
                                    ScheduleRun("sched-a-2", 4L, m, ScheduleRunState.FAILED, "Projet hors ligne"),
                                    // IDEAS-2: a run cut by a reboot, re-run once on its own (« interrompue · relancée »), and its re-run.
                                    ScheduleRun("sched-a-3", 5L, m, ScheduleRunState.FAILED, "interrompue", interrupted = true, relaunchedAs = "sched-a-4"),
                                    ScheduleRun("sched-a-4", 6L, m, ScheduleRunState.DELIVERED, attempt = 2),
                                )),
                            ),
                            // IDEAS-1d (DR-IDEAS1 MUST-2): the « Compacter au repos » switch is rendered (a null callback hides it).
                            idleCompaction = true,
                            onIdleCompaction = {},
                            formatTime = { when { it == 1L -> "lun. 07:00"; it <= 4L -> "ven. 07:00"; it == 6L -> "sam. 07:03"; else -> "sam. 07:00" } },
                        ),
                    )
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ideas_autonomy_history.png")
    }

    @Test fun shellDetachCard() {
        compose.setContent {
            ScreenshotFrame(dark) {
                // Critic R4 N6: the spinner as an open arc, not its first frame's « , ».
                androidx.compose.runtime.CompositionLocalProvider(LocalSpinnerStillSweep provides SHOT_SPINNER_SWEEP) {
                    androidx.compose.foundation.layout.Box(Modifier.padding(16.dp)) {
                        ToolCard(ActivityItem("shell", "./gradlew test", kind = ActivityKind.TOOL, tool = com.jarves.mh.outlaw.tool.ShellTool.NAME, isComplete = false), running = true, detachable = true)
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ideas_shell_detach.png")
    }

    @Test fun loadedContextPage() {
        val lines = listOf(
            LoadedContext.Line(LoadedContext.Kind.RULES, "OUTLAW.md", "OUTLAW.md"),
            LoadedContext.Line(LoadedContext.Kind.RULES, "AGENTS.md", "AGENTS.md"),
            LoadedContext.Line(LoadedContext.Kind.SKILL, "release", ".outlaw/skills/release/SKILL.md"),
            LoadedContext.Line(LoadedContext.Kind.AGENT, "relecteur", ".outlaw/agents"),
            LoadedContext.Line(LoadedContext.Kind.HOOK, "PreToolUse shell", ".outlaw/hooks.json"),
            LoadedContext.Line(LoadedContext.Kind.PLUGIN, "lint-pack 1.2", ".outlaw/plugins/lint-pack", active = false),
            LoadedContext.Line(LoadedContext.Kind.MCP, "github", ".mcp.json"),
        )
        compose.setContent { ScreenshotFrame(dark) { LoadedContextPage(lines, onBack = {}) } }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/${prefix}_ideas_loaded_context.png")
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class IdeasShotsFrLight : IdeasShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class IdeasShotsFrDark : IdeasShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class IdeasShotsFrFont150 : IdeasShots("fr_font150", false)
