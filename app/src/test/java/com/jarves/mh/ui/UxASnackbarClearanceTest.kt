package com.jarves.mh.ui

import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.design.ios.IosMetrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UXA DS-E #4: the undo snackbar clears the floating tab bar (bar height + its 8 dp margins + 12 dp of air).
 * Red-first exemption (written): on 3f049946 the 72 dp was a literal inside the composable with no handle to test.
 */
class UxASnackbarClearanceTest {
    @Test
    fun snackbarSitsAboveTheTabBar() {
        assertEquals(90.dp, SnackbarAboveTabBar)
        assertTrue(SnackbarAboveTabBar >= IosMetrics.tabBarHeight + 8.dp + 8.dp + 12.dp)
    }
}
