package com.jarves.mh.brand

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA DS-E #38 follow-up: the app wrote kilo-octets two ways — « 12 Ko » (ui/ByteSize.kt, the #38 formatter) and
 * « 1,8 ko » (d04_size_kb, used by the Files sheet and design/Sizes.kt). One spelling now: « Ko », like Mo / Go.
 * Reads the shipped French string and the #38 formatter source. RED on 3f049946.
 */
class UxAKiloUnitOneSpellingRedTest {
    private fun root(): File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test
    fun frenchKiloIsKoEverywhere() {
        val line = File(root(), "res/values-fr/strings_d04.xml").readLines().single { it.contains("name=\"d04_size_kb\"") }
        // UXB1: with the narrow no-break space (U+202F) every French size carries, like « 42 % ».
        assertEquals("%1\$s\u202fKo", line.substringAfter(">").substringBeforeLast("</string>"))
        val fmt = File(root(), "java/com/jarves/mh/ui/ByteSize.kt")
        assertTrue("ByteSize.kt exists", fmt.isFile)
        assertTrue("the #38 formatter also writes Ko", fmt.readText().contains("\"Ko\""))
    }
}
