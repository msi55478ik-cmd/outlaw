package com.jarves.mh.ui.hermes

import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.outlaw.hermes.MemoryTarget
import com.jarves.mh.outlaw.hermes.SkillCurator
import com.jarves.mh.ui.GOLDEN_PREFIXES
import com.jarves.mh.ui.ScreenshotBase
import org.junit.Test
import org.robolectric.annotation.Config

/** HM1b goldens (fr light/dark, Android 13 = sdk 33, the primary target): the screen and the curator confirmation sheet. */
abstract class HermesShots(private val prefix: String, private val dark: Boolean, private val variant: String = "") : ScreenshotBase() {
    protected open val state = hermesFixture(full = false)

    protected fun h(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        val full = "${prefix}_hm1_$variant$name"
        shot(full, dark) { content() }
        if (prefix in GOLDEN_PREFIXES) compose.onRoot().captureRoboImage("src/test/screenshots/$full.png")
    }

    @Test open fun screen() = h("memory_skills") { HermesScreen(state, onBack = {}) }

    @Test open fun confirmSheet() = h("curator_confirm") { HermesScreen(state, sheet = HermesSheet.Confirm(state.proposals!!.first()), onBack = {}) }

    /** HM1e (DR-HM1 MUST-1): the duplicate proposal's confirm (deletion and file named, reason from the production builder). */
    @Test open fun confirmMergeSheet() = h("curator_confirm_merge") {
        HermesScreen(state, sheet = HermesSheet.Confirm(hermesFixture(full = true).proposals!!.first { it.proposal is SkillCurator.Proposal.Merge }), onBack = {})
    }

    /** HM1d: the memory edit sheet (glass sheet, Outlaw text field, usage counter). */
    @Test open fun editSheet() = h("memory_edit") {
        HermesScreen(state, sheet = HermesSheet.Edit(MemoryTarget.USER, state.memory.first { it.target == MemoryTarget.USER }.text), onBack = {})
    }
}

/** HM1d: shared fixture; `full` adds a second skill-library entry and a merge proposal so the tall shot shows every group and row kind. */
internal fun hermesFixture(full: Boolean) = HermesUiState(
        memory = listOf(
            HermesMemoryUi(MemoryTarget.MEMORY, "Projet Kotlin, Gradle 8.\n§\nTests : ./gradlew test", 2, 1240, 2200),
            HermesMemoryUi(MemoryTarget.USER, "Guest code sur téléphone, 4G lente.", 1, 1300, 1375),
        ),
        skills = listOf(
            HermesSkillUi("release-apk", "Construire et signer l’APK de release", agentMade = true, uses = 7),
            HermesSkillUi("revue-pr", "Relire une PR avec la checklist sécurité", agentMade = false, uses = 2),
        ) + (if (full) listOf(HermesSkillUi("deploy-site", "Publier le site statique et vérifier le sha256", agentMade = true, uses = 3)) else emptyList()),
        proposals = listOf(
            HermesProposalUi(SkillCurator.Proposal.Prune("vieux-script", "jamais utilisée depuis 12 sessions"), "jamais utilisée depuis 12 sessions", "---\nname: vieux-script\n---\nLancer le vieux script."),
        ) + (if (full) listOf(
            HermesProposalUi(SkillCurator.Proposal.Merge("deploy-site", "release-apk", 72), "", "---\nname: deploy-site\n---\nPublier le site."),
        ) else emptyList()),
    )


@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-xhdpi")
class HermesShotsFrLight : HermesShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class HermesShotsFrDark : HermesShots("fr_dark", true)

/** HM1d tall goldens (design reviewers want every group in one image): the whole screen at h1800dp, Android 13. */
abstract class HermesTallShots(prefix: String, dark: Boolean) : HermesShots(prefix, dark) {
    override val state = hermesFixture(full = true)
    @Test override fun screen() = h("memory_skills_tall") { HermesScreen(state, onBack = {}) }
    @Test override fun confirmSheet() {}
    @Test override fun editSheet() {}
    @Test override fun confirmMergeSheet() {}
}

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-xhdpi")
class HermesTallShotsFrLight : HermesTallShots("fr_light", false)

@Config(sdk = [33], qualifiers = "fr-w360dp-h1800dp-night-xhdpi")
class HermesTallShotsFrDark : HermesTallShots("fr_dark", true)

/** DSP-C2 §8: the duplicate-delete (merge) confirmation sheet at font 1.5 — the sheet with the longest text. */
@Config(sdk = [33], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class HermesShotsFrDarkFont150 : HermesShots("fr_dark", true, "font150_") {
    @Test override fun screen() {}
    @Test override fun confirmSheet() {}
    @Test override fun editSheet() {}
}
