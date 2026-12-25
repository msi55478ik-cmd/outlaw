package com.jarves.mh.runtime

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ARCH-2: prompts, chat history, engine output and changed file lists never reach logcat (R8 does not strip
 * Log.d, and the bug report copies logcat). Lengths and counts are fine; the text itself is not.
 */
class Arch2NoContentInLogsTest {
    private fun srcDir(): File = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private val logCall = Regex("""\bLog\.[vdiwe]\(""")
    private val contentRef = Regex("""\$\{?(line|command|contextPrompt|prompt|changed|output|history|conversationHistory|delta|text)\b(?!\.(size|length|count))""")

    @Test
    fun runtimeBridgesLogNoPromptOrOutputText() {
        val dir = File(srcDir(), "com/jarves/mh/runtime")
        val offenders = dir.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l ->
                if (logCall.containsMatchIn(l) && contentRef.containsMatchIn(l)) "${f.name}:${i + 1}: ${l.trim()}" else null
            }
        }.toList()
        assertTrue("content in logs:\n" + offenders.joinToString("\n"), offenders.isEmpty())
    }

    /**
     * SEC-P5e (RV-125 #6): an engine bridge never logs a throwable (Log.x(tag, msg, error) prints its message: the raw
     * engine/SDK/agent failure text) nor any `.message` — the class name and the exit code only.
     */
    @Test
    fun runtimeBridgesNeverLogAThrowableOrItsMessage() {
        val throwableArg = Regex("""\bLog\.[vdiwe]\(\s*("[^"]*"|\w+)\s*,\s*("(?:[^"\\]|\\.)*"|[^,]+?)\s*,\s*\w+\s*\)""")
        val messageRef = Regex("""\b(message|localizedMessage|stackTraceToString|lastDiagnostic|failure)\b""")
        val dir = File(srcDir(), "com/jarves/mh/runtime")
        val offenders = dir.listFiles { f -> f.isFile && f.name.endsWith("RuntimeBridge.kt") }.orEmpty().flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l ->
                val call = logCall.containsMatchIn(l)
                if (call && (throwableArg.containsMatchIn(l) || messageRef.containsMatchIn(l.substringAfter("Log.")))) "${f.name}:${i + 1}: ${l.trim()}" else null
            }
        }
        assertTrue("throwable or error text in logs:\n" + offenders.joinToString("\n"), offenders.isEmpty())
        assertTrue("sanity: the guard sees the bridges", (dir.listFiles { f -> f.name.endsWith("RuntimeBridge.kt") }?.size ?: 0) >= 3)
    }

    @Test
    fun claudeBridgeNoLongerLogsBaseUrlOrEveryOutputLine() {
        val text = File(srcDir(), "com/jarves/mh/runtime/ClaudeRuntimeBridge.kt").readText()
        assertTrue(!text.contains("\"OUTPUT: "))
        assertTrue(!text.contains("\"TRAILING OUTPUT: "))
        assertTrue(!text.contains("BaseUrl: \${provider.baseUrl}"))
    }

    @Test
    fun bugReportLogcatGoesThroughTheNonContentFilter() {
        val text = File(srcDir(), "com/jarves/mh/outlaw/devtools/BugReportTool.kt").readText()
        val own = text.substringAfter("private fun ownLogcat(").substringBefore("companion object")
        assertTrue(own, own.contains("BugLogFilter.nonContent("))
    }
}
