package com.jarves.mh.ui.engines

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.AppUiState
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** DRFIX2 (DR-UXA MUST 7): the real trailing rule of an engine row, on rows built by the real catalog. */
@RunWith(AndroidJUnit4::class)
class UxAEngineStatusLabelTest {
    private val row = buildEngineRows(EngineInputs(AppUiState())).first { it.id.agent != null }

    @Test fun updateWinsWhenInstalled() =
        assertEquals(EngineTrailing.UPDATE, engineTrailing(row.copy(installed = true, updateTo = "2.0.1", active = true)))

    @Test fun activeOtherwise() =
        assertEquals(EngineTrailing.ACTIVE, engineTrailing(row.copy(updateTo = null, active = true)))

    @Test fun nothingElse() {
        assertEquals(EngineTrailing.NONE, engineTrailing(row.copy(updateTo = null, active = false)))
        assertEquals(EngineTrailing.NONE, engineTrailing(row.copy(installed = false, updateTo = "2.0.1", active = false)))
    }

    @Test fun smallDot() = assertEquals(6f, STATUS_DOT.value)
}
