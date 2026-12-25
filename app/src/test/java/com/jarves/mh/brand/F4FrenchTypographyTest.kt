package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Critic F4 S8: in the French strings lane F4 wrote, « ? », « ! », « : », « ; » and « % » follow a no-break space
 * (U+00A0, as the guillemets do) or a narrow one (U+202F), never an ordinary space that lets them wrap alone.
 * Red before the fix (« Linux ? », « %1$d % », « amélioration : », « Trop long : », « Google : »).
 */
class F4FrenchTypographyTest {
    private val fr = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }.resolve("values-fr")

    private fun strings(file: String, only: Set<String>? = null): Map<String, String> =
        Regex("""<string name="([^"]+)"[^>]*>(.*?)</string>""").findAll(File(fr, file).readText())
            .map { it.groupValues[1] to it.groupValues[2] }
            .filter { only == null || it.first in only }.toMap()

    @Test fun noOrdinarySpaceBeforeHighPunctuation() {
        val checked = strings("strings_f4.xml") // v23-int: onb3_ai_account_sub is gone (decision 3b)
        assertTrue(checked.size > 20)
        val bad = checked.filter { (_, v) ->
            Regex(""" (\?|!|:(?!//)|;|%%)""").containsMatchIn(Regex("""%\d\$[sd]""").replace(v, "X"))
        }.keys
        assertTrue("ordinary space before ? ! : ; %: $bad", bad.isEmpty())
    }
}
