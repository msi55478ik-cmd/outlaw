package com.jarves.mh.arch

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-H G5 (item 27): the package cycle runs through back-edges from lower layers into the UI (session, runtime,
 * network, hooks, update -> com.jarves.mh.ui / MainActivity). Breaking them all (AppStrings -> a neutral i18n
 * package, agyReady & co -> session) touches ~22 files and comes with the module split after FINAL; this rule stops
 * the graph from getting worse now: no file outside ui/ may gain a new ui or MainActivity import, and an entry of the
 * frozen list that no longer imports it must be removed (the list can only shrink).
 */
class ArchHPackageImportRuleTest {
    private val root = listOf(File("src/main/java/com/jarves/mh"), File("app/src/main/java/com/jarves/mh")).first { it.isDirectory }
    private val back = Regex("^import com\\.jarves\\.mh\\.(ui\\.|MainActivity\\b).*")

    private fun backEdges(): Map<String, Set<String>> = root.walkTopDown()
        .filter { it.isFile && it.extension == "kt" }
        .mapNotNull { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            if (rel.startsWith("ui/") || rel == "MainActivity.kt") return@mapNotNull null
            val edges = f.readLines().map { it.trim() }.filter { back.matches(it) }.map { it.removePrefix("import ") }.toSet()
            if (edges.isEmpty()) null else rel to edges
        }.toMap()

    @Test fun noNewImportFromALowerLayerIntoTheUi() {
        val now = backEdges()
        val fresh = now.flatMap { (file, edges) -> (edges - FROZEN[file].orEmpty()).map { "$file -> $it" } }
        assertTrue("new back-edges into ui/MainActivity (move the code, or use a neutral package): $fresh", fresh.isEmpty())
    }

    @Test fun theFrozenListOnlyShrinks() {
        val now = backEdges()
        val stale = FROZEN.flatMap { (file, edges) -> (edges - now[file].orEmpty()).map { "$file -> $it" } }
        assertTrue("edges gone from the code: remove them from FROZEN: $stale", stale.isEmpty())
    }

    private companion object {
        /** Back-edges at 6c9677de (22 files, 49 imports). */
        val FROZEN: Map<String, Set<String>> = mapOf(
        "hooks/ApprovalNotifications.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "network/GitHubClient.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "network/ProviderApiClient.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/AcpRuntimeBridge.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/AndroidAppInstallReceiver.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/AndroidAppInstaller.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/AntigravityAuthController.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/AntigravityRuntimeBridge.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/ChatRunNotice.kt" to setOf("com.jarves.mh.MainActivity"),
        "runtime/ClaudeRuntimeBridge.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/DshRuntimeBridge.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/OpenCodeWebServer.kt" to setOf("com.jarves.mh.MainActivity", "com.jarves.mh.ui.AppStrings"),
        "runtime/RuntimeExecutionService.kt" to setOf("com.jarves.mh.MainActivity", "com.jarves.mh.ui.AppStrings"),
        "runtime/RuntimeInstaller.kt" to setOf("com.jarves.mh.ui.AppStrings", "com.jarves.mh.ui.localizedLabel", "com.jarves.mh.ui.localizedTitle"),
        "runtime/RuntimeSetupService.kt" to setOf("com.jarves.mh.MainActivity", "com.jarves.mh.ui.AppStrings"),
        "runtime/WorkspaceCheckpoints.kt" to setOf("com.jarves.mh.ui.AppStrings"),
        "runtime/mausbot/MausBotServer.kt" to setOf("com.jarves.mh.MainActivity", "com.jarves.mh.ui.AppStrings"),
        "session/ChatSession.kt" to setOf("com.jarves.mh.ui.AgentTurnReducer", "com.jarves.mh.ui.AgentTurnStream", "com.jarves.mh.ui.ChatHarness", "com.jarves.mh.ui.ChatHarnessActions", "com.jarves.mh.ui.HarnessHost", "com.jarves.mh.ui.LiveStream", "com.jarves.mh.ui.QueuedFollowUp", "com.jarves.mh.ui.RerunPreview", "com.jarves.mh.ui.TurnCheckpointHost", "com.jarves.mh.ui.TurnCheckpoints", "com.jarves.mh.ui.TurnRef", "com.jarves.mh.ui.TurnStrings", "com.jarves.mh.ui.VerifyHost", "com.jarves.mh.ui.VerifyLoop", "com.jarves.mh.ui.agyReady", "com.jarves.mh.ui.compactionTurns", "com.jarves.mh.ui.freshConversationPreamble", "com.jarves.mh.ui.welcomeChatMessage"),
        "session/ChatSessionHost.kt" to setOf("com.jarves.mh.ui.AppUiState", "com.jarves.mh.ui.QueuedFollowUp"),
        "session/ChatSessionManager.kt" to setOf("com.jarves.mh.ui.QueuedFollowUp", "com.jarves.mh.ui.SendQueueStore"),
        "session/ChatSessionState.kt" to setOf("com.jarves.mh.ui.HarnessState", "com.jarves.mh.ui.QueuedFollowUp", "com.jarves.mh.ui.welcomeChatMessage"),
        "update/AppUpdater.kt" to setOf("com.jarves.mh.ui.AppStrings")
        )
    }
}
