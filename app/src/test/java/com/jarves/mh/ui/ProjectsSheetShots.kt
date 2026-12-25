package com.jarves.mh.ui

import com.jarves.mh.model.AndroidTemplate
import com.jarves.mh.ui.projects.ProjectDraft
import com.jarves.mh.ui.projects.ProjectSheet
import com.jarves.mh.ui.projects.ProjectSource
import org.junit.Test
import org.robolectric.annotation.Config

/** S2b goldens: the project sheet as the Projets screen opens it (no step chrome, « Annuler », Android templates). */
abstract class ProjectsSheetShots(private val prefix: String, private val variant: String, private val dark: Boolean) : ScreenshotBase() {
    private fun name(id: String) = "${prefix}_s2b_$variant$id"

    @Test fun projetsNew() = shot(name("projets_sheet_new"), dark) {
        ProjectSheet(ProjectDraft(name = "Mon appli", androidTemplate = AndroidTemplate.COMPOSE), emptySet(), false, null, {}, {}, {}, {}, {}, inFirstRun = false)
    }
    @Test fun projetsZip() = shot(name("projets_sheet_zip"), dark) {
        ProjectSheet(ProjectDraft(source = ProjectSource.ZIP, pickedUri = "content://x/site.zip", pickedLabel = "site.zip"), emptySet(), false, null, {}, {}, {}, {}, {}, inFirstRun = false)
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ProjectsSheetShotsFrLight : ProjectsSheetShots("fr_light", "", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ProjectsSheetShotsFrDark : ProjectsSheetShots("fr_dark", "", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ProjectsSheetShotsFrLightLargeFont : ProjectsSheetShots("fr_light", "font150_", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ProjectsSheetShotsFrDarkLargeFont : ProjectsSheetShots("fr_dark", "font150_", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ProjectsSheetShotsArDark : ProjectsSheetShots("fr_dark", "ar_", true)
