package com.jarves.mh.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.brain.Lesson
import com.jarves.mh.outlaw.brain.Souvenir
import com.jarves.mh.outlaw.brain.VecuCase
import com.jarves.mh.ui.myagents.AgentBrainRows
import com.jarves.mh.ui.myagents.AgentBrainSection
import com.jarves.mh.ui.myagents.LEARNING_SWITCH_TAG
import com.jarves.mh.ui.myagents.LearnedListContent
import com.jarves.mh.ui.myagents.SOUVENIRS_LIST_TAG
import com.jarves.mh.ui.myagents.SOUVENIRS_ROW_TAG
import com.jarves.mh.ui.myagents.SOUVENIR_HIDE_TAG
import com.jarves.mh.ui.myagents.SouvenirsContent
import com.jarves.mh.ui.myagents.VECU_DELETE_TAG
import com.jarves.mh.ui.myagents.VECU_ROW_TAG
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.annotation.Config

/** v25 goldens (fr light + fr dark prefixes), captured beside [ScreenshotBase.shot]'s review copy. */
internal val V25_GOLDEN_SHOTS = setOf(
    "_v25_brain_rows", "_v25_learned", "_v25_souvenirs", "_v25_project_memory",
    "_v25_ar_brain_rows", "_v25_ar_learned", "_v25_ar_souvenirs", "_v25_ar_project_memory",
    "_v25_font150_learned", "_v25_font150_souvenirs",
    "_v25_agent_page", "_v25_toolbox_sheet", "_v25_ar_agent_page", "_v25_ar_toolbox_sheet",
)

internal fun ScreenshotBase.v25Golden(name: String) {
    if (V25_GOLDEN_SHOTS.any { s -> GOLDEN_PREFIXES.any { p -> name == p + s } }) compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
}

/**
 * v25 « vrais cerveaux »: the agent's Mémoire — « Ce que j’ai appris » (+N this week, a fixed mistake, the switch) and
 * « Souvenirs » (an invented life, the real cases) — and « Appris sur ce téléphone » in the project's Mémoire.
 * <variant>_v25_[ar_|font150_]<screen>.
 */
abstract class V25BrainShots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v25_$tag$s"
    private fun golden(name: String, content: @androidx.compose.runtime.Composable () -> Unit) { shot(name, dark, content = content); v25Golden(name) }

    private val packs = listOf("analyste-donnees", "android-kotlin", "debogueur")
    private val lessons = listOf(
        Lesson("l1", Lesson.KIND_REUSSITE, "Compter les lignes avant et après chaque jointure, et vérifier que la clé est unique.", "Les totaux du rapport doublaient après la jointure.", Lesson.PROOF_TESTS, listOf("s1"), 3L, confirmations = 2),
        Lesson("l2", Lesson.KIND_ERREUR, "Tester la liste vide avant de trier par date.", "J’avais trié sans tester la liste vide : l’appli plantait.", Lesson.PROOF_PERSON, listOf("s2"), 2L),
    )
    private val own = listOf(VecuCase("v1", "Le test de connexion accepte un mot de passe vide", "champ non vérifié", "Refus quand le mot de passe est vide", 1L, VecuCase.VERIFY_TESTS, "s3"))
    private val seeded = listOf(VecuCase("v9", "Excel a tronqué le fichier à 65 536 lignes", "format XLS", "Passer en base de données", 1L, VecuCase.VERIFY_PACK, "seed:x", title = "Les cas Covid perdus", seed = "analyste-donnees/EMM-01"))
    private val souvenirs = listOf(
        Souvenir("EMM-S02", Souvenir.TYPE_ERREUR, "Année 3", "une mutuelle régionale", "Les sinistres doublés",
            "J’ai joint la table des sinistres à celle des contrats par numéro d’adhérent. Un adhérent avait plusieurs contrats : 18 412 lignes avant la jointure, 31 077 après. C’est le directeur financier qui l’a vu, pas moi.",
            "Compter les lignes avant et après chaque jointure ; vérifier que la clé est unique du côté où elle doit l’être.", "Jointure 1–1 garantie par une contrainte d’unicité testée.", 3),
        Souvenir("EMM-S07", "souvenir", "Années 5–6", "une app bancaire", "Le tableau qui mentait poliment",
            "Le taux de conversion montait chaque mois. En fait, on avait retiré du dénominateur les sessions de moins de 3 secondes.", "Écrire la définition d’une métrique à côté du chiffre, et la relire à chaque changement.", "", 2),
    )

    @Test fun brainRows() = golden(n("brain_rows")) {
        Column(Modifier.padding(vertical = 12.dp)) { AgentBrainSection(AgentBrainRows(packs, "analyste-donnees", own + seeded, lessons = lessons, newThisWeek = 2, souvenirs = souvenirs)) }
    }

    @Test fun learned() = golden(n("learned")) { LearnedListContent(lessons, own, learning = true) }

    @Test fun souvenirsSheet() = golden(n("souvenirs")) { SouvenirsContent(souvenirs, seeded, opened = "EMM-S02") }

    @Test fun aTapOpensTheWholeSouvenir() {
        compose.setContent { ScreenshotFrame(dark) { SouvenirsContent(souvenirs, emptyList()) } }
        val retained = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.jarves.mh.R.string.v25_souvenir_retained)
        compose.onNode(hasText(retained)).assertDoesNotExist()
        compose.onAllNodesWithTag(com.jarves.mh.ui.myagents.SOUVENIR_CARD_TAG)[0].performClick()
        compose.onNode(hasText(retained), useUnmergedTree = true).assertExists()
    }

    @Test fun projectMemory() = golden(n("project_memory")) {
        ProjectMemoryContent(
            "boutique", "Toujours lancer les tests avant de pousser.", {}, {},
            learned = listOf(LearnedFactRow("f1", "python3", "python"), LearnedFactRow("f2", "API_URL", private = true), LearnedFactRow("f3", "LANG", value = "C.UTF-8")),
        )
    }

    @Test fun emptyLearnedSaysSoAndTheSwitchTurnsLearningOff() {
        var on: Boolean? = null
        compose.setContent { ScreenshotFrame(dark) { LearnedListContent(emptyList(), emptyList(), learning = true, onLearning = { on = it }) } }
        compose.onNode(hasText(androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getString(com.jarves.mh.R.string.v25_learned_none))).assertExists()
        compose.onNodeWithTag(LEARNING_SWITCH_TAG).assertIsOn().performClick()
        assertEquals(false, on)
    }

    @Test fun theRowsCountWhatIsThereAndEverythingCanBeForgotten() {
        var forgot: String? = null
        var deleted: String? = null
        var hidden: String? = null
        compose.setContent {
            ScreenshotFrame(dark) {
                AgentBrainSection(AgentBrainRows(packs, "analyste-donnees", own + seeded, lessons = lessons, newThisWeek = 2, souvenirs = souvenirs,
                    onForget = { forgot = it }, onDelete = { deleted = it }, onHideSouvenir = { hidden = it }))
            }
        }
        // 2 lessons + 1 own fix; 2 souvenirs (the real case is in the sheet, not in the count).
        compose.onNode(hasTestTag(VECU_ROW_TAG).and(hasText("3", substring = true))).assertExists()
        compose.onNode(hasTestTag(SOUVENIRS_ROW_TAG).and(hasText("2", substring = true))).assertExists()
        compose.onNodeWithTag(VECU_ROW_TAG).performClick()
        // Design review MUST 3: each forget action names its item for TalkBack.
        compose.onAllNodesWithTag(VECU_DELETE_TAG)[0].assertContentDescriptionContains(lessons[0].lecon.take(40), substring = true).performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("l1", forgot)
        compose.onAllNodesWithTag(VECU_DELETE_TAG)[2].performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("v1", deleted)
    }

    @Test fun aSouvenirCanBeHiddenAndARealCaseDeleted() {
        var hidden: String? = null
        var deleted: String? = null
        compose.setContent { ScreenshotFrame(dark) { SouvenirsContent(souvenirs, seeded, onHide = { hidden = it }, onDelete = { deleted = it }) } }
        compose.onNodeWithTag(SOUVENIRS_LIST_TAG).assertExists()
        compose.onAllNodesWithTag(SOUVENIR_HIDE_TAG)[1].performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("EMM-S07", hidden)
        compose.onAllNodesWithTag(VECU_DELETE_TAG)[0].performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("v9", deleted)
    }

    @Test fun noSouvenirsAndNoRealCasesMeansNoSouvenirsRow() {
        compose.setContent { ScreenshotFrame(dark) { AgentBrainSection(AgentBrainRows(packs, null, own)) } }
        compose.onNodeWithTag(SOUVENIRS_ROW_TAG).assertDoesNotExist()
    }

    @Test fun aLearnedFactCanBeForgottenFromTheProjectMemory() {
        var gone: String? = null
        compose.setContent { ScreenshotFrame(dark) { ProjectMemoryContent("p", "", {}, {}, learned = listOf(LearnedFactRow("f1", "python3", "python")), onForget = { gone = it }) } }
        compose.onNodeWithTag(LEARNED_FACTS_TAG).assertExists()
        compose.onNodeWithTag(LEARNED_FACT_FORGET_TAG).performClick()
        compose.onNodeWithTag(com.jarves.mh.ui.myagents.FORGET_CONFIRM_TAG).performClick()
        assertEquals("f1", gone)
    }

    @Test fun nothingLearnedMeansNoLearnedSection() {
        compose.setContent { ScreenshotFrame(dark) { ProjectMemoryContent("p", "", {}, {}) } }
        compose.onNodeWithTag(LEARNED_FACTS_TAG).assertDoesNotExist()
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V25BrainShotsFrLight : V25BrainShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V25BrainShotsFrDark : V25BrainShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V25BrainShotsArDark : V25BrainShots("fr_dark", true, "ar_")

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class V25BrainShotsFont150 : V25BrainShots("fr_light", false, "font150_")
