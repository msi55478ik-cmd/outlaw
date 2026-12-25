package com.jarves.mh.ui.motion

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * ADR 0006 / WORK_BREAKDOWN §3 M: no raw `spring(` / `tween(` outside `ui/motion` (fails the build).
 * Files written before 0.5 are a ratchet: their count may only go down (the lanes that own them replace
 * the screens); a new file, or a higher count, fails.
 */
class MotionGrepTest {
    private val raw = Regex("""(?<![A-Za-z0-9_.])(spring|tween)\s*(<[^>]*>)?\s*\(""")

    /** Pre-0.5 call sites (path under src/main/java → max count), measured on v05 @a58ae1c. */
    private val legacy = mapOf(
        "com/jarves/mh/ui/AgentComponents.kt" to 1,
        "com/jarves/mh/ui/ChatScreen.kt" to 7,
        "com/jarves/mh/ui/HarnessCards.kt" to 2,
        "com/jarves/mh/ui/StartupScreens.kt" to 1,
    )

    @Test fun noRawSpringOrTweenOutsideUiMotion() {
        val root = File("src/main/java")
        assertTrue("run from the app module", root.isDirectory)
        val problems = mutableListOf<String>()
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
            val rel = f.relativeTo(root).invariantSeparatorsPath
            if (rel.startsWith("com/jarves/mh/ui/motion/") && !rel.startsWith("com/jarves/mh/ui/motion/interactions/")) return@forEach
            val count = f.readLines().count { line ->
                val code = line.substringBefore("//").trim()
                !code.startsWith("*") && raw.containsMatchIn(code)
            }
            val allowed = legacy[rel] ?: 0
            if (count > allowed) problems += "$rel: $count raw spring(/tween( (allowed $allowed) — use OutlawSprings / motionSpec"
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    @Test fun theGrepSeesWhatItMustSee() {
        assertTrue(raw.containsMatchIn("animationSpec = spring(dampingRatio = 0.8f)"))
        assertTrue(raw.containsMatchIn("tween<Float>(200)"))
        assertTrue(!raw.containsMatchIn("OutlawSprings.spec(token)"))
        assertTrue(!raw.containsMatchIn("val springy = 1"))
    }
}
