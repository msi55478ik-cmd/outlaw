package com.jarves.mh.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** OUTLAW 0.2.0 (carried): opening the keyboard keeps the last message in view when the reader was at the end. */
class ImePin020Test {
    @Test fun theKeyboardHeightRePinsTheEnd() {
        val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
        val src = File(main, "java/com/jarves/mh/ui/ChatScreen.kt").readText()
        assertTrue("the IME bottom is read", src.contains("WindowInsets.ime.getBottom("))
        val effect = src.substringAfter("LaunchedEffect(footerHeight, chatTopInset, imeBottom) {").substringBefore("\n    }\n")
        assertTrue("only a reader at the end is followed", effect.trimStart().startsWith("if (!readerAtEnd) return@LaunchedEffect"))
        assertTrue("scrolls to the end", effect.contains("scrollToChatEnd("))
    }
}
