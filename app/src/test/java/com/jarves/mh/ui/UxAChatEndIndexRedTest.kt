package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX6 (DR-DRFIX N1, MUST 3 reopened): on 3f049946 nothing opened a chat list on a REAL last index with the end
 * offset, so l4_review_findings showed the top of the last card and « Corriger » cut in half. Reads the shipped
 * ChatScreen.kt. RED on 3f049946.
 */
class UxAChatEndIndexRedTest {
    private fun src(path: String): String = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        .resolve(path).readText()

    @Test fun theChatOpensOnARealLastIndex() {
        val s = src("com/jarves/mh/ui/ChatScreen.kt")
        assertTrue("fun rememberChatEndListState(messageCount: Int)" in s)
        assertTrue("(messageCount - 1).coerceAtLeast(0)" in s)
    }
}
