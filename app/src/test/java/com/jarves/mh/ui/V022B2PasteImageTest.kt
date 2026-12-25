package com.jarves.mh.ui

import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** OUTLAW 0.2.2 B2 item 8: an image pasted from the keyboard becomes an attachment; a text clip stays text. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V022B2PasteImageTest {
    @Test fun anImageClipGivesItsUris() {
        val a = Uri.parse("content://com.example.keyboard/gif/1")
        val b = Uri.parse("content://com.example.keyboard/png/2")
        val clip = ClipData(ClipDescription("image", arrayOf("image/png", "image/gif")), ClipData.Item(a))
        clip.addItem(ClipData.Item(b))
        assertEquals(listOf(a, b), ComposerPaste.imageUris(clip))
    }

    @Test fun aTextClipGivesNone() {
        assertTrue(ComposerPaste.imageUris(ClipData.newPlainText("t", "bonjour")).isEmpty())
        assertTrue(ComposerPaste.imageUris(null).isEmpty())
    }
}
