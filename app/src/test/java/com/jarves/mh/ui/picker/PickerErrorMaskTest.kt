package com.jarves.mh.ui.picker

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.ui.ERROR_MAX_CHARS
import com.jarves.mh.ui.MainViewModel
import com.jarves.mh.ui.displayError
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * v2i round 3 (code critic S1): an engine's or a provider's error text is untrusted and is shown in « Moteur et
 * modèle ». The exact provider key that was sent is masked at the source (an all-lowercase hex key matches no secret
 * shape), every secret shape is masked again at display, and the text is capped.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class PickerErrorMaskTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val hexKey = "0123456789abcdef0123456789abcdef"

    @Test
    fun theProviderKeyEchoedInAnErrorIsMasked() {
        val vm = MainViewModel(app)
        val shown = vm.maskProviderKey("401 invalid api key: $hexKey", hexKey)
        assertFalse(shown, hexKey in shown)
        assertTrue(shown, shown.startsWith("401 invalid api key: "))
    }

    @Test
    fun secretShapesAreMaskedAndTheTextIsCappedAtDisplay() {
        val shown = displayError("refused AIzaSyA1b2C3d4E5f6G7h8I9j0KlMnOpQrStUv " + "x".repeat(400))
        assertFalse(shown, "AIzaSyA1b2C3d4E5f6G7h8I9j0KlMnOpQrStUv" in shown)
        assertTrue("capped: ${shown.length}", shown.length <= ERROR_MAX_CHARS + 1)
    }
}
