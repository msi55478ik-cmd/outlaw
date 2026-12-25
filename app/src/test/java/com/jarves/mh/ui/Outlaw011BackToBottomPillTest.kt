package com.jarves.mh.ui

import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.motion.ChatEdgeToEdge
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/** Outlaw 0.1.1 (Stitch review): « Revenir en bas » is smaller and solid — nothing of the chat shows through it. RED on fee097c7. */
class Outlaw011BackToBottomPillTest {
    @Test fun thePillIsSmallAndSolid() {
        assertTrue(ChatEdgeToEdge.SCROLL_PILL_HEIGHT <= 30.dp)
        val src = listOf(File("src/main/java/com/jarves/mh/ui/ChatScreen.kt"), File("app/src/main/java/com/jarves/mh/ui/ChatScreen.kt")).first { it.exists() }.readText()
        val pill = src.substring(src.indexOf("OBSIDIAN_BACK_TO_BOTTOM_TAG") - 600, src.indexOf("OBSIDIAN_BACK_TO_BOTTOM_TAG"))
        assertTrue(pill.contains("obsidianSolidPillFill()"))
    }
}
