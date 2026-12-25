package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Code critic B1 R7 NIT 6: a routine stopped because its agent was archived says so in the person's language. The stored
 * detail stays the stable token [com.jarves.mh.outlaw.run.Schedules.AGENT_ARCHIVED]; the schedule card shows a string resource for it.
 */
class SchedArchivedDetailB1R8Test {
    private val main = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }

    @Test fun archivedAgentDetailIsAStringInSevenLocales() {
        val locales = listOf("values", "values-fr", "values-ar", "values-es", "values-hi", "values-ru", "values-zh")
        val missing = locales.filter { dir ->
            val f = File(main, "res/$dir/strings_v22feat.xml")
            !Regex("""<string name="f22h_sched_agent_archived">[^<]+</string>""").containsMatchIn(f.readText())
        }
        assertTrue("f22h_sched_agent_archived missing in $missing", missing.isEmpty())
        val card = File(main, "java/com/jarves/mh/ui/OutlawAutonomyCard.kt").readText()
        assertTrue("the schedule card maps AGENT_ARCHIVED to its string",
            card.contains("Schedules.AGENT_ARCHIVED") && card.contains("R.string.f22h_sched_agent_archived"))
    }
}
