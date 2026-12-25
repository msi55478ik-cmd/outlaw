package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Outlaw 0.1.1 final, items 12 and 17, as the fr_light_chatfix_grouped golden still showed them after the first lot:
 * a step's title cut in its middle (« Sous-agent véri… tests », Stitch via Guest 4:02 PM) and the raw words of a failed
 * internal step drawn open under it (« error: task t-3 not found (alread… », AUDIT_011). RED on 6ddfe0de.
 */
class Outlaw011StepsEndCutNoRawTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val chat = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
    private fun fn(name: String) = chat.substringAfter(name).substringBefore("\n}\n")

    @Test fun item17_aStepLineIsCutAtItsEndOnly() {
        listOf("internal fun ToolCard(", "private fun QuietActionsRow(").forEach {
            assertFalse("$it: never a middle ellipsis on a step", fn(it).contains("MiddleEllipsisText("))
        }
    }

    @Test fun item12_aFailedStepOpensByItselfOnlyForTheCommandsOwnOutput() {
        val open = fn("internal fun ToolCard(").lines().single { it.trim().startsWith("val open =") }
        // A failed command (npm test, a build) still opens on its tail: that output is the person's program, not an error of
        // ours. Any other failed step (a task, a sub-agent, a read) stays closed on its plain reason; the raw is a tap away.
        assertTrue("only a command opens on a failure: $open", open.contains("stackCommand"))
    }
}
