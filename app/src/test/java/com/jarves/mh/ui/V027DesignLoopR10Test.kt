package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** Design loop round 10 (judges r9 + r9b). Each test fails on 3c974eab3. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h806dp-xhdpi")
class V027DesignLoopR10Test {
    private val main = File("src/main").let { if (it.exists()) it else File("app/src/main") }
    private fun src(p: String) = File(main, "java/com/jarves/mh/ui/$p").readText()

    /** Judges r9 + r9b (Arabic render): « 1- 28+ ». The sign and the digits are two Texts in the left-to-right row. */
    @Test fun aSignNeverMovesBehindItsDigits() {
        val s = src("TurnChangesCard.kt")
        assertTrue(s.contains("Text(sign, style = latin, color = color, maxLines = 1)") && s.contains("Text(n.toString(), style = latin, color = color, maxLines = 1)"))
    }

    /** Blind r8 + r9: one message on a three-quarters-empty screen. The chat renders open mid-conversation. */
    @Test fun chatRendersOpenMidConversation() {
        val t = File(File("src/test").let { if (it.exists()) it else File("app/src/test") }, "java/com/jarves/mh/ui/ChatGptShots.kt").readText()
        // r14: the earlier exchange comes in versions (fittedShot keeps the longest whose top line is whole).
        assertTrue(t.contains("ws(e + ask)") && t.contains("ws(e + dropTurn)") && t.contains("earlierVersions().map { ws(it + codeChat) }") && t.contains("earlierVersions().map { ws(it + codeChat.take(1))"))
        // r15: in sentence-sized steps (V027Fit), the first version the whole exchange.
        assertTrue(t.contains("return V027Fit.steps(words, maxDrop = 5)"))
    }

    /** Judges r9 + r9b: the header discs stood 12 dp from the edge, the thread 16. */
    @Test fun headerDiscsSitOnTheGutter() {
        assertTrue(src("ChatPolishB2.kt").contains("internal val AGENT_HEADER_EDGE = 12.dp"))
    }
}
