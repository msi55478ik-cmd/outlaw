package com.jarves.mh.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme
import java.io.File

/** OUTLAW 0.2.0 P3: the order of the attachments about to be sent (long press › move), as a pure list move. */
object AttachmentOrder {
    /** [list] with the item [id] moved by [delta] places (clamped); [delta] = Int.MIN_VALUE puts it first. */
    fun move(list: List<ChatAttachment>, id: String, delta: Int): List<ChatAttachment> {
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return list
        val to = if (delta == Int.MIN_VALUE) 0 else (from + delta).coerceIn(0, list.lastIndex)
        if (to == from) return list
        val out = list.toMutableList()
        out.add(to, out.removeAt(from))
        return out
    }
}

/** 0.2.0 P3: moves a pending attachment (id, places); null where nothing can be reordered. */
val LocalMoveAttachment = staticCompositionLocalOf<((String, Int) -> Unit)?> { null }

/** 0.2.0 P3: an iPhone photo (HEIC / HEIF) is turned into a JPEG before it is attached, so every model can read it. */
object HeicConvert {
    fun isHeic(name: String, mime: String): Boolean =
        mime.lowercase() in setOf("image/heic", "image/heif", "image/heic-sequence", "image/heif-sequence") ||
            name.substringAfterLast('.', "").lowercase() in setOf("heic", "heif")

    fun jpegName(name: String): String = name.substringBeforeLast('.', name) + ".jpg"

    /** The JPEG next to [file] (the HEIC is removed), or null when it cannot be decoded (the original is kept). */
    fun toJpeg(file: File, maxSide: Int = 4096): File? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
        val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val out = File(file.parentFile, jpegName(file.name))
        return try {
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            file.delete()
            out
        } catch (_: Exception) {
            out.delete(); null
        } finally {
            bmp.recycle()
        }
    }
}

const val SAVE_ALL_TAG = "v020-save-all"

/** 0.2.0 P3: under a message with several files, « Tout enregistrer (3) » saves each one (photos to the gallery). */
@Composable
internal fun SaveAllButton(files: List<File>, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val c = OutlawTheme.colors
    TextButton(onClick = { com.jarves.mh.ui.obsidian.MediaShare.saveAll(context, files) }, modifier = modifier.heightIn(min = 40.dp).testTag(SAVE_ALL_TAG)) {
        Icon(OutlawIcons.Download, null, Modifier.size(14.dp), tint = c.textSecondary)
        Spacer(Modifier.width(6.dp))
        Text(pluralStringResource(R.plurals.v020_save_all, files.size, files.size), style = MaterialTheme.typography.labelMedium, color = c.textSecondary)
    }
}
