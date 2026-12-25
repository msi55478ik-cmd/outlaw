package com.jarves.mh.outlaw.brain

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OUTLAW 0.2.0 audit A4 (Guest, 25 oct. 3:10, « pour les designers »): the design agent's brain knows the real-screen
 * libraries — a memory note and a skill naming Mobbin, Refero, Appshots, 60fps, UI Sources, Chamjo, Page Flows, AppLlama,
 * Asoinspo, Collect UI, Spotted in Prod and Pttrns — in the shipped asset and in its source.
 */
class DesignLibraries020Test {
    private val names = listOf("Mobbin", "Refero", "Appshots", "60fps", "UI Sources", "Chamjo", "Page Flows", "AppLlama", "Asoinspo", "Collect UI", "Spotted in Prod", "Pttrns")

    private fun designer(path: String): JSONObject {
        val f = listOf(File(path), File("../$path")).first { it.isFile }
        val packs = JSONObject(f.readText()).getJSONArray("packs")
        return (0 until packs.length()).map { packs.getJSONObject(it) }.single { it.getString("slug") == "designer-ui" }
    }

    @Test fun theShippedBrainNamesEveryLibrary() {
        val p = designer("app/src/main/assets/brain/packs.json").toString()
        names.forEach { assertTrue(it, p.contains(it)) }
        assertTrue(p.contains("https://mobbin.com/"))
    }

    @Test fun theSourceSaysTheSame() {
        val p = designer("files/outlaw_agents_refs/packs_v2/packs_v2.json").toString()
        names.forEach { assertTrue(it, p.contains(it)) }
    }
}
