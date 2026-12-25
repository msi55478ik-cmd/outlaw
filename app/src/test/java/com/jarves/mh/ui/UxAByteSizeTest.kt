package com.jarves.mh.ui

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

/** UXA DS-E #38: the real ByteSize formatter, French and English, edges of every step. */
class UxAByteSizeTest {
    private val fr = Locale.FRANCE
    private val en = Locale.US
    private val n = "\u202F"
    private val b = "\u00A0"

    @Test fun frenchBytes() {
        assertEquals("0${n}o", ByteSize.format(0, fr))
        assertEquals("512${n}o", ByteSize.format(512, fr))
        assertEquals("1023${n}o", ByteSize.format(1_023, fr))
    }

    @Test fun frenchOneDecimalUnderTenOnly() {
        assertEquals("1${n}Ko", ByteSize.format(1_024, fr))
        assertEquals("1,5${n}Ko", ByteSize.format(1_536, fr))
        assertEquals("7,4${n}Mo", ByteSize.format(7_759_462, fr))
        assertEquals("88${n}Mo", ByteSize.format(88L * 1_048_576, fr))
        assertEquals("212${n}Mo", ByteSize.format(212L * 1_048_576 + 104_857, fr))
        assertEquals("10${n}Mo", ByteSize.format((9.96 * 1_048_576).toLong(), fr))
        assertEquals("1${n}Mo", ByteSize.format(1_048_000, fr))
        assertEquals("1,5${n}Go", ByteSize.format(1_610_612_736, fr))
    }

    @Test fun englishUnits() {
        assertEquals("512${b}B", ByteSize.format(512, en))
        assertEquals("7.4${b}MB", ByteSize.format(7_759_462, en))
        assertEquals("88${b}MB", ByteSize.format(88L * 1_048_576, en))
    }

    @Test fun negativeIsZero() {
        assertEquals("0${n}o", ByteSize.format(-5, fr))
    }
}
