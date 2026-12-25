package com.jarves.mh.hooks

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.data.AppPreferences
import com.jarves.mh.data.ProjectSettingsRepository
import com.jarves.mh.harness.AgyMode
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * A2: ProjectSettingsRepository.approvalMode is the ONE approvals source, the same answer for every engine. A new
 * project is « Demander »; Auto is only ever the person's explicit choice. Base-API only, so it runs on 6daccba too
 * (where agy's answer for a new or 0.4 project was Auto).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ApprovalStoreSingleSourceTest {
    private val prefs = AppPreferences(ApplicationProvider.getApplicationContext())
    private val repo = ProjectSettingsRepository(prefs)
    private val engines = ModeMigration.Engine.entries

    private fun all(id: String) = engines.associateWith { repo.approvalMode(id, it) }

    @Test fun aNewProjectIsDemanderForEveryEngine() {
        assertEquals(engines.associateWith { ProjectApprovalMode.DEMANDER }, all("a2-new"))
    }

    @Test fun anUnchosen04AutoIsNeverAutoForAnyEngine() {
        prefs.saveProjectAgentSettings("a2-legacy", """{"mode":"auto","actMode":"auto","model":"m"}""")
        assertEquals(engines.associateWith { ProjectApprovalMode.DEMANDER }, all("a2-legacy"))
    }

    @Test fun anExplicitPickIsTheSameAnswerEverywhere() {
        for (m in ProjectApprovalMode.entries) {
            repo.setApprovalMode("a2-pick", m, 1_000L)
            assertEquals(m.name, engines.associateWith { m }, all("a2-pick"))
        }
    }

    @Test fun anOverrideNeverWidensToAuto() {
        repo.setApprovalMode("a2-plan", ProjectApprovalMode.PLAN, 1_000L)
        for (e in engines) assertEquals(e.name, ProjectApprovalMode.DEMANDER, repo.approvalMode("a2-plan", e, AgyMode.AUTO))
    }
}
