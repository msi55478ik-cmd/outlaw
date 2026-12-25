package com.jarves.mh.ui.agy

import com.jarves.mh.R
import com.jarves.mh.runtime.AgyBundledSkills
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v22-ag critic R4 N-r4-6: our bundled /blender and /godot rows read in the person's language. */
class AgyPaletteR4Test {
    @Test fun ourBundledSkillsGetALocalisedLineAndAPersonsOwnSkillKeepsItsText() {
        assertTrue(AgyBundledSkills.BLENDER.description.startsWith("Make or change 3D"))
        assertTrue(AgyBundledSkills.GODOT.description.startsWith("Build or change an Android/Web game"))
        assertEquals(R.string.ag_skill_blender, agyBundledSkillDescription("blender", AgyBundledSkills.BLENDER.description))
        assertEquals(R.string.ag_skill_godot, agyBundledSkillDescription("godot", AgyBundledSkills.GODOT.description))
        assertNull(agyBundledSkillDescription("blender", "My own Blender helper"))
        assertNull(agyBundledSkillDescription("godot", AgyBundledSkills.BLENDER.description))
    }
}
