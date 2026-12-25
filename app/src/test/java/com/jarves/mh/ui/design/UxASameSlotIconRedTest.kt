package com.jarves.mh.ui.design

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * DRFIX12 (RV-DRFIX10 SHOULD 2 / RV-DRFIX8 S6): one button swapped a Material check with a Lucide pencil or refresh in the
 * same slot (CustomModelEntry, ProviderEngineSection), so the glyph changed weight when the state changed. Reads the
 * shipped sources: no `if (…) <Material> else <OutlawIcons>` swap (or the reverse) is left in those files.
 * RED on 3f049946 (Material check/edit swap) and d5924717 (mixed families).
 */
class UxASameSlotIconRedTest {
    private val ui = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }.resolve("com/jarves/mh/ui")
    private val material = """Icons\.(?:AutoMirrored\.)?(?:Outlined|Default|Filled|Rounded|Sharp|TwoTone)\.\w+"""
    private val mixed = Regex("""if \([^)]*\) (?:$material else OutlawIcons\.\w+|OutlawIcons\.\w+ else $material)""")

    @Test fun noSameSlotFamilySwap() {
        val offenders = listOf("CustomModelEntry.kt", "engines/ProviderEngineSection.kt").flatMap { f ->
            mixed.findAll(ui.resolve(f).readText()).map { "$f: ${it.value}" }.toList()
        }
        assertEquals(emptyList<String>(), offenders)
        val custom = ui.resolve("CustomModelEntry.kt").readText()
        val engine = ui.resolve("engines/ProviderEngineSection.kt").readText()
        // v2i moved the glyph into SheetActionRow(icon = …); the same one-family swap is pinned there.
        assertTrue("custom model button", "icon = if (inUse) OutlawIcons.Check else OutlawIcons.Pencil," in custom)
        assertTrue("Claude token button", "if (selectedKind == ProviderKind.CLAUDE) OutlawIcons.Check else OutlawIcons.RefreshCw" in engine)
    }
}
