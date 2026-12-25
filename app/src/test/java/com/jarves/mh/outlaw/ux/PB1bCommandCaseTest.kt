package com.jarves.mh.outlaw.ux

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** PB1-11 (RV-H8 S8, case): a command typed in another case resolves, and its args never keep the typed name. */
class PB1bCommandCaseTest {
    private val all = listOf(
        Commands.SlashCommand("review", "", Commands.Source.BUILTIN, template = "Relis : ${'$'}ARGUMENTS"),
        Commands.SlashCommand("plan", "", Commands.Source.BUILTIN, template = "Planifie : ${'$'}ARGUMENTS"),
    )

    @Test fun typedCaseResolvesAndArgsAreOnlyWhatFollowsTheName() {
        val r = Commands.resolve("/Review src/a.ts", all) as Commands.Resolved.Prompt
        assertEquals("Relis : src/a.ts", r.text)
        assertTrue("Review" !in r.text)
        val p = Commands.resolve("/PLAN la page", all) as Commands.Resolved.Prompt
        assertEquals("Planifie : la page", p.text)
        assertTrue("plan mode follows the name whatever its case", p.planMode)
        val u = Commands.resolve("/NoSuch x", all) as Commands.Resolved.Unknown
        assertEquals("nosuch", u.name)
    }
}
