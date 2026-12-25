package com.jarves.mh.ui.firstrun

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Round 2 (critic CRITIC_ONB_R1 N1/N2/N4): French typography in the onboarding strings — a no-break space (U+00A0 or
 * U+202F) before : ; ? ! and inside « », no « Raison : » prefix, no tilde for « environ ».
 */
class FirstRunV3FrenchTypographyTest {
    private fun file(): File = listOf(File("src/main/res/values-fr/strings_onb3.xml"), File("app/src/main/res/values-fr/strings_onb3.xml")).first { it.isFile }

    private fun strings(): Map<String, String> =
        Regex("""<string name="([^"]+)">(.*?)</string>""").findAll(file().readText()).associate { it.groupValues[1] to it.groupValues[2] }

    @Test fun noBreakSpaceBeforeHighPunctuationAndInsideGuillemets() {
        val bad = strings().filter { (_, v) ->
            Regex("""[^\s\u00A0\u202F][:;?!]""").containsMatchIn(v.replace(Regex("""https?://\S+|%\d\$[sd]"""), "")) ||
                Regex(""" [:;?!]""").containsMatchIn(v) || v.contains("\u00AB ") || v.contains(" \u00BB")
        }.keys
        assertTrue("French punctuation without a no-break space: $bad", bad.isEmpty())
    }

    @Test fun noReasonPrefixAndNoTilde() {
        val all = strings()
        assertTrue("« Raison : » is gone", all.values.none { it.startsWith("Raison") })
        assertTrue("no tilde in prose: ${all.filterValues { "~" in it }.keys}", all.values.none { "~" in it })
    }
}
