package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA P2 (DA #37), red-first on 3f049946: the app draws ONE switch. Reads the real main sources: no Material
 * `Switch(` call, no `material3.Switch` import, no second home-made switch (SettingsSpringSwitch, Mcp1SpringSwitch,
 * OutlawSwitchVisual, IosToggle) and no `outlawSwitchColors`; exactly one `fun OutlawSwitch(` (ui/design/ios/Controls.kt).
 * On 3f049946 there were five implementations with two « activé » colours, so this is red there.
 */
class UxAOneSwitchRedTest {
    private val root = File("src/main/java")

    private fun hits(rx: Regex): List<String> =
        root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line -> if (rx.containsMatchIn(line)) "${f.path}:${i + 1}" else null }
        }.toList()

    @Test
    fun oneSwitchImplementationInTheApp() {
        assertTrue("run from the app module: ${root.absolutePath}", root.isDirectory)
        val others = hits(Regex("""(?<![A-Za-z0-9_.])Switch\(|material3\.Switch\b|SpringSwitch|OutlawSwitchVisual|outlawSwitchColors|IosToggle"""))
        assertEquals("other switch implementations still used: $others", emptyList<String>(), others)
        val defs = hits(Regex("""fun OutlawSwitch\("""))
        assertEquals("exactly one OutlawSwitch: $defs", 1, defs.size)
        assertTrue(defs.single(), defs.single().replace('\\', '/').contains("ui/design/ios/Controls.kt"))
    }
}
