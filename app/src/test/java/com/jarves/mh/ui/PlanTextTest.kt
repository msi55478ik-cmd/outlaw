package com.jarves.mh.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class PlanTextTest {
    @Test fun dropsBoldPlanTitle() = assertEquals("1. A\n2. B", planBodyWithoutTitle("**Plan**\n1. A\n2. B"))
    @Test fun dropsHeadingWithColon() = assertEquals("- step", planBodyWithoutTitle("## Plan :\n\n- step"))
    @Test fun keepsLongTitle() {
        val text = "## Migrer le lecteur vers Media3\n1. A"
        assertEquals(text, planBodyWithoutTitle(text))
    }
    @Test fun keepsPlainFirstLine() {
        val text = "Je vais faire trois choses.\n1. A"
        assertEquals(text, planBodyWithoutTitle(text))
    }
    @Test fun keepsTitleOnlyMessage() = assertEquals("**Plan**", planBodyWithoutTitle("**Plan**"))
    @Test fun keepsBoldLeadInSentence() {
        val text = "**Plan** pour le mode sombre\n1. A"
        assertEquals(text, planBodyWithoutTitle(text))
    }
}
