package com.jarves.mh.ui.picker

import com.jarves.mh.outlaw.agent.OutlawKeySource
import com.jarves.mh.outlaw.provider.KeyStatus
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.outlaw.provider.ProviderKey
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * F4 (audit C #13, P0, and the steer on it): the Outlaw picker no longer claims a fast model for small tasks and the
 * strongest for big ones, and carries no sentence about how the model is chosen: a title and the live value, the key a
 * run takes first and the model it resolved. Red on 7e937c75 (the claim was there).
 */
class OutlawPickerHonestTest {
    private val res = listOf(File("src/main/res"), File("app/src/main/res")).first { it.isDirectory }
    private val src = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }

    private fun key(alias: String, p: ProviderId, s: KeyStatus) = ProviderKey(alias, p, "", "1234", "", s)

    /**
     * v23-int (root decision 3a): against F8's picker. The Outlaw body's one model control is « Niveau »
     * (OutlawTierSection, the model each level really takes); F4's « Modèle » row and its « Auto · … » value are gone,
     * and the key a run takes first is still the one [OutlawKeySource.ordered] puts first.
     */
    @Test fun niveauIsTheOutlawBodysOnlyModelControl() {
        val keys = listOf(key("g", ProviderId.GEMINI, KeyStatus.UNREACHABLE), key("d", ProviderId.DEEPSEEK, KeyStatus.OK))
        assertEquals("d", OutlawKeySource.ordered(keys, now = 0L).first().alias)
        val sheet = File(src, "com/jarves/mh/ui/picker/ModelPickerSheet.kt").readText()
        val outlaw = sheet.substringAfter("is PickerBody.Outlaw ->").substringBefore("is PickerBody.Managed")
        assertTrue("OutlawTierSection(" in outlaw)
        assertFalse("no « Modèle » row in the Outlaw body", "SummaryRow(" in outlaw || "picker_outlaw_model" in outlaw)
        assertFalse("outlawModelValue" in sheet)
    }

    /** Critic F4 R2 S-4 and F8 NIT-6: the picker knows whether Antigravity's Gemini key exists; « Niveau » counts it only then. */
    @Test fun theSharedGeminiKeyCountsOnlyWhileItExists() {
        val catalog = File(src, "com/jarves/mh/ui/picker/PickerCatalog.kt").readText()
        assertTrue("the picker is told about the shared key", "sharedGemini = inputs.outlawSharedGemini" in catalog)
        val sheet = File(src, "com/jarves/mh/ui/picker/ModelPickerSheet.kt").readText()
        assertTrue("OutlawTierSection(body.keys, sharedGemini = body.sharedGemini)" in sheet)
        val tier = File(src, "com/jarves/mh/ui/picker/OutlawTierSection.kt").readText()
        assertTrue("SHARED_GEMINI_ALIAS.takeIf { sharedGemini }" in tier)
    }

    @Test fun noSentenceAboutHowTheModelIsChosenRemains() {
        val claims = listOf("petites tâches", "small tasks", "le plus fort", "strongest", "première clé", "first key")
        for (dir in listOf("values", "values-fr", "values-es", "values-ar", "values-hi", "values-ru", "values-zh")) {
            val xml = File(res, "$dir/strings_picker.xml").readText()
            assertFalse("$dir still has picker_outlaw_auto", "name=\"picker_outlaw_auto\"" in xml)
            claims.forEach { c -> assertFalse("$dir: $c", xml.contains(c, ignoreCase = true)) }
        }
        val sheet = File(src, "com/jarves/mh/ui/picker/ModelPickerSheet.kt").readText()
        val outlaw = sheet.substringAfter("is PickerBody.Outlaw ->").substringBefore("is PickerBody.Managed")
        assertFalse("no PickerNote in the Outlaw body", "PickerNote(" in outlaw)
    }

    @Test fun theEngineReallyUsesTheDefaultTierAndNoRouter() {
        val factory = File(src, "com/jarves/mh/outlaw/agent/OutlawNativeRunFactory.kt").readText()
        assertTrue("ModelTier.DEFAULT" in factory)
        val callers = src.walkTopDown().filter { it.isFile && it.extension == "kt" && !it.path.endsWith("provider/ModelRouter.kt") }
            .count { "ModelRouter(" in it.readText() }
        assertEquals("a task router wired later must show its choice in the picker", 0, callers)
    }

    /** Critic F4 R3 NS-1: the shared-key presence is read in the view model off the main thread, never per recomposition. */
    @Test fun theSharedKeyIsNotDecryptedOnTheMainThread() {
        val app = File(src, "com/jarves/mh/ui/PocketDevApp.kt").readText()
        assertTrue("no Keystore read from a composable", "keyActions.sharedGemini" !in app)
        assertTrue("viewModel.outlaw.sharedGemini.collectAsStateWithLifecycle()" in app)
        val wiring = File(src, "com/jarves/mh/ui/OutlawEngineWiring.kt").readText()
        assertTrue(Regex("""val sharedGemini: StateFlow<Boolean> =[^\n]*\n[^\n]*\n\s*\.map \{ kotlinx\.coroutines\.withContext\(Dispatchers\.IO\)""").containsMatchIn(wiring))
        assertTrue("sharedGemini = sharedGemini.value," in wiring)
        assertTrue("keyActions reads no vault itself", "sharedGemini = sharedGeminiKey()" !in wiring)
    }
}
