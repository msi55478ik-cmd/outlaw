package com.jarves.mh.ui.theme

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** 0.2.5 item 6 (Guest: Hermes palettes A Indigo / B Violet as optional in Réglages; C « Bleu NASA » stays the default). */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V025AccentPickTest {
    @Test fun pickedSavedAndReadBack() {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        AccentPick.load(ctx)
        assertSame("the default", SpatialAccents.C, Spatial.current)
        AccentPick.set(ctx, SpatialAccents.A)
        assertSame(SpatialAccents.A, Spatial.current)
        Spatial.current = SpatialAccents.C
        AccentPick.load(ctx)
        assertSame("read back after a restart", SpatialAccents.A, Spatial.current)
        AccentPick.set(ctx, SpatialAccents.B)
        assertEquals(SpatialAccents.B.darkAction, GraphiteDark.primary)
        assertSame(SpatialAccents.C, AccentPick.of("zz"))
        AccentPick.set(ctx, SpatialAccents.C)
    }
}
