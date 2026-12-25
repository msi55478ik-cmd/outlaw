package com.jarves.mh.ui.design

import com.jarves.mh.ui.design.ios.BOTTOM_EDGE_FADE_ALPHA
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Outlaw 0.1.1 (Guest's Stitch review: « aux preuves » read under « Une tâche pour Stitch », the Réglages theme previews cut
 * by « Rechercher dans les réglages »): nothing shows under a floating bottom bar — the page is opaque behind it — and a
 * page's last row ends above the bar as measured, with 24 dp to spare. RED on fee097c7 (72 % fade, a fixed 96 dp).
 */
class Outlaw011NothingUnderBarsTest {
    @Test fun opaqueBehindTheBar_andTheListEndsAboveIt() {
        assertEquals(1f, BOTTOM_EDGE_FADE_ALPHA)
        val nav = listOf(File("src/main/java/com/jarves/mh/ui/design/ios/Navigation.kt"), File("app/src/main/java/com/jarves/mh/ui/design/ios/Navigation.kt")).first { it.exists() }.readText()
        assertTrue(nav.contains("maxOf(bottom + IosMetrics.tabBarClearance, bottomBarHeight + 24.dp)"))
        assertTrue(nav.contains(".onSizeChanged { bottomBarHeight = "))
        val chat = listOf(File("src/main/java/com/jarves/mh/ui/ChatScreen.kt"), File("app/src/main/java/com/jarves/mh/ui/ChatScreen.kt")).first { it.exists() }.readText()
        assertTrue("the chat's composer container is opaque", chat.contains(".fillMaxWidth().background(OutlawTheme.colors.background).testTag(CHAT_FOOTER_TAG)"))
    }
}
