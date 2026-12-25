package com.jarves.mh.ui.myagents

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Design critic B1 R1 S5: « Ordinateur d’Astra », « Ordinateur de Todd ». */
class FrenchElisionTest {
    @Test fun vowelsElideOthersKeepDe() {
        listOf("Astra", "Opal", "Élise", "Îlot", "Œdipe", "ursule", "  Eve").forEach { assertTrue(it, elidesDe(it)) }
        listOf("Todd", "Jules", "Mariner", "Hugo", "Yves", "", "  ", "42").forEach { assertFalse(it, elidesDe(it)) }
    }
}
