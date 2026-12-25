package com.jarves.mh.ui

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * UxA FA-1 (FEATURE_AUDIT #27 and #41), red-first on 3f049946: the two error drops a person would want to know about
 * are written down. Source guard (written exemption from a real-code test: AndroidBuildController needs a whole
 * MainViewModel and the Antigravity sign-in a guest Linux tree): the runCatching that resets an unreadable Android
 * build history and the one around the /etc/hosts repair each carry an onFailure that logs the error class.
 */
class UxADroppedErrorsLoggedRedTest {
    private fun window(path: String, anchor: String, before: Int, after: Int): String {
        val lines = File(path).also { assertTrue("run from the app module: ${it.absolutePath}", it.isFile) }.readLines()
        val i = lines.indexOfFirst { anchor in it }
        assertTrue("anchor « $anchor » in $path", i >= 0)
        return lines.subList(maxOf(0, i - before), minOf(lines.size, i + after + 1)).joinToString("\n")
    }

    @Test fun unreadableAndroidBuildHistoryIsLogged() {
        val w = window("src/main/java/com/jarves/mh/ui/AndroidBuildController.kt", "getOrDefault(AndroidBuildRecord())", 4, 0)
        assertTrue(w, "onFailure" in w && "Log.w(" in w && "simpleName" in w)
    }

    @Test fun failedGuestHostsRepairIsLogged() {
        val w = window("src/main/java/com/jarves/mh/runtime/AntigravityAuthController.kt", "GuestHosts.ensure(runtime.rootfs)", 0, 2)
        assertTrue(w, "onFailure" in w && "diag(" in w && "simpleName" in w)
    }
}
