package com.jarves.mh.ui.tools

import com.jarves.mh.tools.ToolError
import com.jarves.mh.tools.ToolErrorKind
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Stitch review, fr_light_d6_git_conflict): a rose « Conflit » card stacked on the amber « Fusion en cours »
 * banner said the same thing twice and pushed the files down. One alert: the banner. RED on fee097c7.
 */
class Outlaw011GitOneAlertTest {
    @Test fun duringAConflictTheBannerIsTheOnlyAlert() {
        assertNull(gitErrorShown(ToolError(ToolErrorKind.GIT_CONFLICT), conflicted = true))
        val net = ToolError(ToolErrorKind.NETWORK)
        assertEquals(net, gitErrorShown(net, conflicted = true))
        val c = ToolError(ToolErrorKind.GIT_CONFLICT)
        assertEquals("no banner yet: the note says it", c, gitErrorShown(c, conflicted = false))
        val src = listOf(File("src/main/java/com/jarves/mh/ui/tools/GitPanel.kt"), File("app/src/main/java/com/jarves/mh/ui/tools/GitPanel.kt")).first { it.exists() }.readText()
        assertTrue(src.contains("gitErrorShown(state.error, status.conflicted)"))
    }
}
