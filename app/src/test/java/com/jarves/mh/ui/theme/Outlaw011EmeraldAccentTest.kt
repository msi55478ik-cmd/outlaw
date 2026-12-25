package com.jarves.mh.ui.theme

import androidx.compose.ui.graphics.Color
import com.jarves.mh.ui.design.IosTileColors
import com.jarves.mh.ui.design.ios.IosColors
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest 2026-10-31: « KEEP the emerald as the single signature accent », design review R5): one action
 * colour, emerald (#10B981 on dark, #047857 on light) — the accent, switches ON, the iOS-blue tiles and actions; amber
 * is for warnings only. The old blues and the amber switch are gone from the code.
 */
class Outlaw011EmeraldAccentTest {
    // 0.2.5 (Guest Nov 6 « enlève l'émeraude »): the one action colour is the spatial accent (V025SpatialAccentTest).
    private val darkEmerald = SpatialAccents.C.darkAccent
    private val lightEmerald = SpatialAccents.C.lightAccent

    @Test fun theAccentIsEmerald() {
        assertEquals(darkEmerald, GraphiteDark.accent)
        assertEquals(darkEmerald, GraphiteDark.needsYouDot)
        assertEquals(lightEmerald, GraphiteLight.accent)
        assertEquals(lightEmerald, GraphiteLight.accentText)
        assertEquals(lightEmerald, GraphiteLight.needsYouDot)
    }

    @Test fun switchesAndActionsAreEmerald() {
        assertEquals(darkEmerald, IosColors.switchOn(GraphiteDark))
        assertEquals(lightEmerald, IosColors.switchOn(GraphiteLight))
        assertEquals(darkEmerald, IosTileColors.blue(true))
        assertEquals(lightEmerald, IosTileColors.blue(false))
    }

    @Test fun noStrayBlueOrAmberActionColourInTheCode() {
        val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val banned = Regex("(?i)0xFF(48AAFF|0B66D0|7AB7FF|007AFF|0A84FF|0066FF|F5B941|14202C|E5F0FC)")
        val hits = src.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, l -> if (banned.containsMatchIn(l)) "${f.name}:${i + 1}: ${l.trim()}" else null }
        }.toList()
        assertTrue(hits.joinToString("\n"), hits.isEmpty())
    }
}
