package com.jarves.mh.brand

import com.jarves.mh.BuildConfig
import com.jarves.mh.runtime.RuntimeBundleUrls
import java.io.File
import java.util.Properties
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Lane B: 1.0 is a NEW app, not an update of 0.4.x. It has its own id, version line, update channel and release key,
 * and nothing in its manifest can collide with an installed 0.4.3 (ci.outlaw.app).
 */
class AppIdentityTest {
    private val module: File = listOf(File("src/main"), File("app/src/main")).first { it.isDirectory }.absoluteFile
    private val root: File = module.up(3)

    private fun File.up(levels: Int): File {
        var dir = this
        repeat(levels) { dir = checkNotNull(dir.parentFile) { "no parent above $dir" } }
        return dir
    }

    @Test
    fun newApplicationIdAndVersionLine() {
        assertEquals("ci.outlaw.harness", BuildConfig.APPLICATION_ID)
        // REL220B3: 2.2.0-beta3 is versionCode 32 so it updates over 2.2.0-beta2 (31). REL220B2: 2.2.0-beta2 is versionCode 31 so it updates over 2.2.0-beta1 (30). REL220B1: 2.2.0-beta1 is versionCode 30 so it updates over 2.1.1 (29). REL211: 2.1.1 is versionCode 29 so it updates over 2.1.0 (28). REL210: 2.1.0 is versionCode 28 so it updates over 2.0.0-beta2.1 (27). REL200B21: 2.0.0-beta2.1 (hotfix) is versionCode 27 so it updates over 2.0.0-beta2 (26). REL200B2: 2.0.0-beta2 is versionCode 26 so it updates over 2.0.0-beta1 (25). REL200B1: 2.0.0-beta1 is versionCode 25 so it updates over 1.5.0-beta3 (24). REL150B3: 1.5.0-beta3 is versionCode 24 so it updates over 1.5.0-beta2 (23). REL150B2: 1.5.0-beta2 is versionCode 23 so it updates over 1.5.0-beta1 (22). REL150B1: 1.5.0-beta1 is versionCode 22 so it updates over the published 1.4.2 (21). REL142: 1.4.2 was versionCode 21 so it updated over the published 1.4.1 (20), 1.4.0 (19), 1.3.1 (18), 1.3.0 (17), 1.2.9 (16), 1.2.8 (15), 1.2.7 (14), 1.2.6 (13), 1.2.5 (12), 1.2.4 (11), 1.2.3 (10), 1.2.2 (9), 1.2.1 (8), 1.2.0 (7), 1.1.1 (6), 1.1.0 (5), 1.0.0 (4) and RC1–RC3 (1–3); pinned exactly.
        // beta 4.4 (Interface intelligente, group engines, 7-day grants, shares, MausBot re-pair): versionCode 39, 2.2.0-beta4.4, over beta 4.3.1 (38).
        // beta 4.5 (S1 « Salons »): versionCode 40, 2.2.0-beta4.5, over beta 4.4 (39).
        // beta 4.6 (Salons and the Bureau removed again): versionCode 41, 2.2.0-beta4.6, over beta 4.5 (40).
        // 0.2.0 (lots F fil plus doux, E carte d’approbation, D page de l’agent, carte sécurisée/connecteur façon Muse, animations des mascottes): versionCode 50, "0.2.0", over 0.1.4 (49).
        // 0.1.4 (Guest 2026-11-01 « refais les mascottes selon les références »: a new family of mascots): versionCode 49, "0.1.4", over 0.1.3 (48).
        // 0.1.3 (Guest 2026-11-01: chat header like Puck/Espresso — mascot centred, name under it, no pill): versionCode 48, "0.1.3", over 0.1.2 (47).
        // 0.1.2 (Guest 2026-11-01: his bubble takes the agent's own colour): versionCode 47, "0.1.2", over 0.1.1 final (46).
        // 0.1.1 final (WhatsApp-style chat, removals): versionCode 46, still "0.1.1", installs over the 0.1.1 test build (45).
        // 0.1.1 (Guest's phone-test fixes, 2026-10-31): versionCode 45, "0.1.1", over 0.1 (44).
        // 0.1 (the public launch name, Guest 2026-10-31): versionCode 44, "0.1", over beta 4.7 (43) so installed betas update.
        // beta 4.7 (the best of Codex and TokenEconomizer in the loop): versionCode 43, 2.2.0-beta4.7, over beta 4.6.1 (42).
        // beta 4.6.1 (the approval card's header shows the current ring logo): versionCode 42, 2.2.0-beta4.6.1, over beta 4.6 (41).
        // 0.2.2 (cartes sécurisées et de recherche, liste des agents façon Grok Bot): versionCode 52, "0.2.2", over 0.2.1 (51).
        // 0.2.4 (salons de groupe façon Buzz, bouton « Activer », équipe Clawboo, Postman): versionCode 54, "0.2.4", over 0.2.3 (53).
        // 0.2.5 (salons Buzz, Hermes, boucle des agents, Herdr, Équipe Paperclip, Omarchy): versionCode 55, "0.2.5".
        // 0.2.5.1 (Guest 7 nov. 16:04, itel P55+: the update over 0.2.4 closed after its splash): versionCode 56, "0.2.5.1".
        // 0.2.5.2 (Guest 8 nov. 6:15, itel P55+: Équipe's regex used a flag Android's ICU rejects): versionCode 57, "0.2.5.2".
        // 0.2.6 (release asked by Guest, Nov 8 2026): versionCode 58, "0.2.6".
        // 0.2.7 (Guest « Oui », Nov 10 2026, 5:00 AM PT): versionCode 59, "0.2.7".
        assertEquals(59, BuildConfig.VERSION_CODE)
        assertEquals("0.2.7", BuildConfig.VERSION_NAME)
        val brand = Properties().apply { root.resolve("brand.properties").inputStream().use(::load) }
        assertEquals("ci.outlaw.harness", brand.getProperty("applicationId"))
        assertEquals("Outlaw", brand.getProperty("name"))
    }

    @Test
    fun ownUpdateChannelNeverTheOldOne() {
        assertEquals("https://outlaw.sites.tab.bot/app/update.json", BuildConfig.APP_UPDATE_MANIFEST_URL)
        assertTrue(BuildConfig.PRIVACY_POLICY_URL.startsWith("https://outlaw.sites.tab.bot/"))
    }

    @Test
    fun releaseKeyIsReadFromItsOwnPropertiesOnly() {
        val gradle = module.up(2).resolve("build.gradle.kts").readText()
        assertTrue(gradle.contains("environmentVariable(\"OUTLAW_KEYSTORE_PROPERTIES\")"))
        assertFalse("the 0.4.x key must never sign 1.0", gradle.contains("environmentVariable(\"HCI_KEYSTORE_PROPERTIES\")"))
        assertFalse(root.walkTopDown().onEnter { it.name !in setOf("build", ".gradle", ".git") }
            .any { it.isFile && (it.extension == "jks" || it.extension == "keystore") })
    }

    @Test
    fun manifestCannotClashWithAnInstalled043() {
        val manifest = module.resolve("AndroidManifest.xml").readText()
        assertFalse("no custom <permission>: a duplicate permission blocks installing beside 0.4.3", manifest.contains("<permission "))
        Regex("android:authorities=\"([^\"]+)\"").findAll(manifest).forEach {
            assertTrue("authority ${it.groupValues[1]} must derive from the app id", it.groupValues[1].startsWith("\${applicationId}"))
        }
        val sources = module.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "xml") }
        val oldId = sources.filter { it.readText().contains("ci.outlaw.app") }.map { it.name }.toList()
        assertEquals("hard-coded 0.4.x app id in: $oldId", emptyList<String>(), oldId)
    }

    @Test
    fun runtimeBundlesTryOutlawsMirrorFirst() = runBlocking {
        assertTrue(BuildConfig.RUNTIME_MIRROR_BASE_URL.startsWith("https://outlaw.sites.tab.bot/"))
        val asked = mutableListOf<String>()
        val mirrored = RuntimeBundleUrls.runtimeBundleUrl("b.tar.zst", { asked += it; true }, "https://m.example/r", "https://u.example/r")
        assertEquals("https://m.example/r/b.tar.zst", mirrored)
        assertEquals(listOf("https://m.example/r/b.tar.zst"), asked)
        val fallback = RuntimeBundleUrls.runtimeBundleUrl("b.tar.zst", { false }, "https://m.example/r", "https://u.example/r")
        assertEquals("https://u.example/r/b.tar.zst", fallback)
        val noMirror = RuntimeBundleUrls.runtimeBundleUrl("b.tar.zst", { error("never asked") }, "", "https://u.example/r")
        assertEquals("https://u.example/r/b.tar.zst", noMirror)
    }
}
