package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA A4 (UX_CHAT #12): in French resources a guillemet followed (« ␠) or preceded (␠ ») by an ordinary space lets the
 * » wrap alone onto the next line. Every one must use a no-break space (U+00A0) or a narrow no-break space (U+202F).
 * Reads the real resource files that ship. RED on 3f049946 (78 ordinary spaces).
 */
class UxAFrenchGuillemetNbspRedTest {
    private fun resDir(): File = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }

    @Test
    fun frenchGuillemetsUseNoBreakSpaces() {
        val files = resDir().listFiles { f -> f.isDirectory && (f.name == "values-fr" || f.name.startsWith("values-fr-")) }.orEmpty()
            .flatMap { d -> d.listFiles { f -> f.name.endsWith(".xml") }.orEmpty().toList() }
        assertTrue("French resource files found", files.isNotEmpty())
        val bad = files.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                if (line.contains("\u00AB ") || line.contains(" \u00BB")) "${f.name}:${i + 1}" else null
            }
        }
        assertTrue("guillemets with an ordinary space: $bad", bad.isEmpty())
    }
}
