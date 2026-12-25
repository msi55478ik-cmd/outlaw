package com.jarves.mh.ui

import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts

/**
 * OUTLAW 0.2.2 D. « + » → Photos is the system photo picker (ActivityResultContracts.PickMultipleVisualMedia): the
 * half-sheet ChatGPT, Claude and Gemini open, no storage permission, up to [MAX] photos; a device without it falls back to
 * the documents picker. (The in-app EmbeddedPhotoPicker of Android 15+ needs the androidx.photopicker library — see the
 * hand-off note.)
 */
object PhotoPick {
    const val MAX = 10

    fun isPhotos(types: Array<String>): Boolean = types.isNotEmpty() && types.all { it == "image/*" || it.startsWith("image/") }

    fun request(): PickVisualMediaRequest = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
}
