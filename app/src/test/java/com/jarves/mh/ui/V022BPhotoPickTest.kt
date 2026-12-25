package com.jarves.mh.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** OUTLAW 0.2.2 D: « + » → Photos opens the system photo picker, not the documents picker. */
class V022BPhotoPickTest {
    @Test fun photosGoToThePhotoPicker() {
        assertTrue(PhotoPick.isPhotos(arrayOf("image/*")))
        assertFalse(PhotoPick.isPhotos(arrayOf("*/*")))
        assertFalse(PhotoPick.isPhotos(arrayOf("image/*", "application/pdf")))
        val src = java.io.File("src/main/java/com/jarves/mh/ui/WorkspaceScreen.kt").readText()
        assertTrue("PickMultipleVisualMedia(PhotoPick.MAX)" in src && "photoLauncher.launch(PhotoPick.request())" in src)
    }
}
