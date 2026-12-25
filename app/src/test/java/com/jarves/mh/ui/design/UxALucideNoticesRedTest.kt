package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX10 (RV-DRFIX8 MUST 1): the app copies Lucide icon paths (ISC, part of them from Feather, MIT) into OutlawIcons and
 * IosIcons. Whenever a main source draws with a `lucide(` builder, THIRD_PARTY_NOTICES must carry both licence texts,
 * in the repo-root file and the shipped asset copy alike (byte-identical). On 3f049946 (and up to 8fdd995e) the notices
 * credited only Material Icons. Reads the shipped sources and notices. RED there.
 */
class UxALucideNoticesRedTest {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }
    private val asset = File(main, "assets/licenses/THIRD_PARTY_NOTICES.txt")
    private val root = File(main, "../../../THIRD_PARTY_NOTICES")

    @Test fun lucideAndFeatherAreCreditedWheneverLucideGlyphsShip() {
        val users = File(main, "java").walkTopDown().filter { it.extension == "kt" && it.readText().contains("lucide(") }.map { it.name }.toList()
        assertTrue("OutlawIcons and IosIcons draw Lucide glyphs: $users", users.containsAll(listOf("OutlawIcons.kt", "IosIcons.kt")))
        val shipped = asset.readText()
        assertTrue("Lucide entry", shipped.contains("Library: Lucide — https://lucide.dev — ISC License"))
        assertTrue("Lucide copyright line", shipped.contains("All other\n  copyright (c) for Lucide are held by Lucide Contributors 2022."))
        assertTrue("ISC permission text", shipped.contains("Permission to use, copy, modify, and/or distribute this software for any purpose"))
        assertTrue("Feather entry", shipped.contains("Library: Feather"))
        assertTrue("Feather MIT copyright", shipped.contains("Copyright (c) 2013-2023 Cole Bemis"))
        assertTrue("MIT permission text", shipped.contains("Permission is hereby granted, free of charge"))
    }

    @Test fun theShippedCopyIsTheRepoRootFile() {
        assertEquals(root.readText(), asset.readText())
    }

    @Test fun noSourceClaimsACreditThatIsNotThere() {
        val shipped = asset.readText()
        val claims = File(main, "java").walkTopDown().filter { it.extension == "kt" }
            .filter { Regex("""(?i)already credited""").containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertTrue("sources claiming an existing credit: $claims", claims.isEmpty() || shipped.contains("Library: Lucide"))
    }
}
