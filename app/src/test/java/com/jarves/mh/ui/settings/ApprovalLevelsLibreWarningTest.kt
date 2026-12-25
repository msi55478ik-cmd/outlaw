package com.jarves.mh.ui.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.R
import com.jarves.mh.hooks.ApprovalChoice
import com.jarves.mh.hooks.ApprovalLevel
import com.jarves.mh.ui.theme.PocketTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * beta-4 F1 (critic F1 M3): the guarantee the A2 tests held (« the most permissive choice asks first; Annuler writes
 * nothing ») on the page that exists now — the levels page's Libre warning, for a project and for « Par défaut ».
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp")
class ApprovalLevelsLibreWarningTest {
    @Suppress("DEPRECATION")
    @get:Rule val compose = createComposeRule()

    private val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
    private fun s(id: Int) = ctx.getString(id)

    private val choices = mutableListOf<Pair<String, ApprovalChoice>>()
    private val globals = mutableListOf<ApprovalLevel>()
    private var warned = 0

    private fun open(libreWarned: Boolean) {
        val lv = ApprovalLevelsUi(
            libreWarned = libreWarned,
            onSetGlobal = { globals += it },
            onSetChoice = { id, c, _ -> choices += id to c },
            onLibreWarned = { warned++ },
        )
        compose.setContent { PocketTheme { ProjectsApprovalsScreen(ProjectsApprovalsUi(sampleApprovals, levels = lv), onBack = {}) } }
    }

    @Test fun projectLibreAsksFirstAndCancelWritesNothing() {
        open(libreWarned = false)
        compose.onNodeWithTag("approval-row-p1").performClick()
        compose.onNodeWithTag("approval-choice-LIBRE").performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_title)).assertExists()
        assertEquals(emptyList<Any>(), choices)
        compose.onNodeWithText(s(R.string.action_cancel)).performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_title)).assertDoesNotExist()
        assertEquals(emptyList<Any>(), choices)
        assertEquals(0, warned)
        compose.onNodeWithTag("approval-choice-LIBRE").performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_ok)).performClick()
        assertEquals(listOf("p1" to ApprovalChoice.LIBRE), choices)
        assertEquals(1, warned)
    }

    @Test fun projectLibreOnceWarnedAndTheSaferLevelsWriteAtOnce() {
        open(libreWarned = true)
        compose.onNodeWithTag("approval-row-p1").performClick()
        compose.onNodeWithTag("approval-choice-LIBRE").performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_title)).assertDoesNotExist()
        compose.onNodeWithTag("approval-choice-PRUDENT").performClick()
        compose.onNodeWithTag("approval-choice-AUTO").performClick()
        assertEquals(listOf("p1" to ApprovalChoice.LIBRE, "p1" to ApprovalChoice.PRUDENT, "p1" to ApprovalChoice.AUTO), choices)
        assertEquals(0, warned)
    }

    @Test fun defaultLibreAsksFirstAndCancelWritesNothing() {
        open(libreWarned = false)
        compose.onNodeWithTag("approval-global").performClick()
        compose.onNodeWithTag("approval-choice-AUTO").performClick()
        assertEquals(listOf(ApprovalLevel.AUTO), globals)
        compose.onNodeWithTag("approval-choice-LIBRE").performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_title)).assertExists()
        compose.onNodeWithText(s(R.string.action_cancel)).performClick()
        assertEquals(listOf(ApprovalLevel.AUTO), globals)
        compose.onNodeWithTag("approval-choice-LIBRE").performClick()
        compose.onNodeWithText(s(R.string.appr_libre_warn_ok)).performClick()
        assertEquals(listOf(ApprovalLevel.AUTO, ApprovalLevel.LIBRE), globals)
        assertEquals(1, warned)
        assertEquals(emptyList<Any>(), choices)
    }
}
