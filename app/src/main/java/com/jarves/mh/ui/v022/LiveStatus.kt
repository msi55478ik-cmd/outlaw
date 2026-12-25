package com.jarves.mh.ui.v022

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.jarves.mh.R
import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * 0.2.2 (Guest 3 Nov « quand il est en recherche ça doit s'afficher recherche, quand il écrit en train d'écrire… »): ONE
 * mapping from the agent's real current step to the short live label, shared by the chat header pill, the agents list
 * rows and the in-thread live line. « écrit… » only while the answer's text streams; « attend ta réponse » in amber.
 */
object LiveStatus {
    enum class Step { THINKS, SEARCHES, READS, READS_MANY, TYPES, EDITS, RUNS, TESTS, BROWSES, WAITS }

    private val TESTS = Regex("(^|[\\s/;&|])(gradle\\S*\\s+\\S*test|gradlew\\s+\\S*(test|check|lint)|npm (run )?test|pnpm test|yarn test|pytest|jest|vitest|cargo test|go test|mvn test|outlaw-apk-build)")
    private val READ_CMDS = setOf("ls", "cat", "head", "tail", "sed", "less", "find", "tree", "rg", "grep", "wc", "stat", "file", "du", "pwd", "realpath")
    private val WEB_CMDS = setOf("curl", "wget", "http", "xh")

    /** The first program a shell line runs (« cd x && ls -la » → « ls »). */
    fun program(command: String): String {
        val parts = command.trim().split(Regex("\\s*(&&|\\|\\||;|\\|)\\s*")).map { it.trim() }.filter { it.isNotEmpty() }
        val first = parts.firstOrNull { p -> p.substringBefore(' ') !in setOf("cd", "export", "set", "source", ".") } ?: parts.firstOrNull().orEmpty()
        val words = first.split(Regex("\\s+")).dropWhile { it.contains('=') || it == "sudo" || it == "timeout" || it.matches(Regex("\\d+[smh]?")) || it == "env" }
        return words.firstOrNull().orEmpty().substringAfterLast('/')
    }

    /** What a step is (by tool id and, for a shell step, by the command it runs). */
    fun stepOf(item: ActivityItem): Step {
        if (item.kind == ActivityKind.THINK) return Step.THINKS
        // 0.2.7 polish: Outlaw's own loop names its tools with underscores (« read_file », « edit_file », « web_fetch »).
        val tool = item.tool?.lowercase().orEmpty().replace('_', ' ')
        val detail = item.detail.trim()
        return when {
            tool == "bash" || item.isCommand -> {
                val p = program(detail)
                when {
                    TESTS.containsMatchIn(detail.lowercase()) -> Step.TESTS
                    p in READ_CMDS -> Step.READS_MANY
                    p in WEB_CMDS -> Step.SEARCHES
                    else -> Step.RUNS
                }
            }
            tool == "read" || tool == "view file" || tool == "read file" -> Step.READS
            tool == "list files" || tool == "search" || tool == "grep" || tool == "glob" || tool == "find by name" -> Step.READS_MANY
            tool in setOf("write", "edit", "multiedit", "notebookedit", "edit file", "write file", "replace in file") -> Step.EDITS
            tool.contains("browser") || tool.contains("navigate") -> Step.BROWSES
            tool.contains("web") || tool.contains("url") || tool == "websearch" || tool == "webfetch" -> Step.SEARCHES
            tool == "wait" || tool == "manage task" -> Step.RUNS
            else -> Step.THINKS
        }
    }

    /**
     * The step to show now. Null when the agent is idle (the name shows). A step still running wins; otherwise text
     * that is streaming is « écrit… »; otherwise the agent is thinking.
     */
    fun of(running: Boolean, waiting: Boolean, latest: ActivityItem?, streaming: Boolean): Step? = when {
        waiting -> Step.WAITS
        !running -> null
        latest != null && !latest.isComplete && latest.kind != ActivityKind.EARLIER -> stepOf(latest)
        streaming -> Step.TYPES
        else -> Step.THINKS
    }

    @StringRes fun label(step: Step): Int = when (step) {
        Step.THINKS -> R.string.v022_live_thinks
        Step.SEARCHES -> R.string.v022_live_searches
        Step.READS -> R.string.v022_live_reads
        Step.READS_MANY -> R.string.v022_live_reads_many
        Step.TYPES -> R.string.v022_live_types
        Step.EDITS -> R.string.v022_live_edits
        Step.RUNS -> R.string.v022_live_runs
        Step.TESTS -> R.string.v022_live_tests
        Step.BROWSES -> R.string.v022_live_browses
        Step.WAITS -> R.string.v022_live_waits
    }

    /** « attend ta réponse » is amber (AA as text: #B45309 on light, #FBBF24 on dark); every other step is secondary grey. */
    @Composable fun color(step: Step?): Color {
        val c = OutlawTheme.colors
        return if (step == Step.WAITS) (if (c.background.luminance() < 0.5f) Color(0xFFFBBF24) else Color(0xFFB45309)) else c.textSecondary
    }
}
