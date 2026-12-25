package com.jarves.mh.ui

import android.content.ClipData
import android.content.ClipDescription
import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.content.MediaType
import androidx.compose.foundation.content.consume
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.content.hasMediaType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier

/**
 * OUTLAW 0.2.2 B2 (ChatGPT / Gemini / Claude mobile): an image pasted into the composer — from the keyboard's image or GIF
 * row, or « Coller » after copying a screenshot — becomes an attachment shown above the field, exactly like a picked
 * photo. Text keeps flowing into the field as before; nothing is sent until the person taps Envoyer.
 */
object ComposerPaste {
    /** The image URIs of a clip (the items whose description says image), in order; text-only clips give none. */
    fun imageUris(clip: ClipData?, description: ClipDescription? = clip?.description): List<Uri> {
        if (clip == null) return emptyList()
        val desc = description
        val anyImage = desc != null && (0 until desc.mimeTypeCount).any { desc.getMimeType(it).startsWith("image/") }
        if (!anyImage) return emptyList()
        return (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri }.distinct().take(PhotoPick.MAX)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    fun receiver(onImages: (List<Uri>) -> Unit): Modifier {
        val current = rememberUpdatedState(onImages)
        return Modifier.contentReceiver { content ->
            if (!content.hasMediaType(MediaType.Image)) return@contentReceiver content
            val uris = imageUris(content.clipEntry.clipData, content.clipMetadata.clipDescription)
            if (uris.isEmpty()) return@contentReceiver content
            current.value(uris)
            // The images are taken; anything else in the clip (its text) still goes to the field.
            content.consume { it.uri != null }
        }
    }
}
