package com.jarves.mh.ui

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * DRFIX15: guard, not a red test (it passes on 3f049946 by design). The localized separator leaves French as it was:
 * the real chat still reads « Voir tout · 40 » and joins the work headline with « · ». Split out of
 * UxAChatWorkRowArabicRedTest so every *RedTest there fails on 3f049946.
 */
@RunWith(AndroidJUnit4::class)
class UxAChatWorkRowFrenchTest : ChatWorkRowFixture() {
    @Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-notnight-xhdpi")
    @Test fun frenchWorkRowKeepsItsDot() {
        val all = chatTexts()
        // Design loop r1 (Guest Nov 9 « pas de mécanismes »): the finished turn folds into ONE quiet line, no counter.
        assertTrue("« Ce que j’ai fait » in French: $all", all.any { it == "Ce que j’ai fait" })
        assertTrue("no step counter, no « Voir tout · 40 »: $all", all.none { Regex("""· 3 \S""").containsMatchIn(it) || it.startsWith("Voir tout") })
    }
}
