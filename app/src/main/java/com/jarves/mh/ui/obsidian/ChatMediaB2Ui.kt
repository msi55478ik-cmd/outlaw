package com.jarves.mh.ui.obsidian

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.jarves.mh.model.ChatAttachment
import com.jarves.mh.model.ChatMessage
import java.io.File
import kotlinx.coroutines.withContext

const val ATTACHMENT_THUMB_TAG = "attachment_thumb"
const val TURN_FILES_TAG = "turn_files_strip"

/**
 * v2f: the leading tile of an attachment chip — the photo itself, or a frame of the video (with a play glyph), decoded
 * off the main thread from the copy in the project; [fallback] (the type icon) for everything else or while it loads.
 */
@Composable
fun AttachmentThumb(attachment: ChatAttachment, fallback: @Composable () -> Unit) {
    val mime = attachment.mimeType.lowercase()
    val visual = mime.startsWith("image/") || mime.startsWith("video/")
    if (!visual) { fallback(); return }
    val root = LocalProjectHostDir.current ?: com.jarves.mh.ui.LocalMarkdownImageRoot.current
    val io = com.jarves.mh.ui.LocalThumbnailDecodeContext.current
    val thumb by produceState<ImageBitmap?>(null, attachment.relativePath, root) {
        value = withContext(io) {
            val f = ProotBridge.resolveRelative(root, attachment.relativePath) ?: return@withContext null
            if (mime.startsWith("image/")) com.jarves.mh.ui.decodeThumbnail(f, 128) else videoFrame(f)
        }
    }
    val t = thumb
    if (t == null) { fallback(); return }
    Box(Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).testTag(ATTACHMENT_THUMB_TAG), contentAlignment = Alignment.Center) {
        Image(t, null, Modifier.size(36.dp), contentScale = ContentScale.Crop)
        if (mime.startsWith("video/")) Box(Modifier.size(16.dp)) { VideoPlayBadge() }
    }
}

@Composable
private fun VideoPlayBadge() {
    androidx.compose.material3.Icon(
        androidx.compose.material.icons.Icons.Filled.PlayArrow,
        null,
        Modifier.size(16.dp),
        tint = androidx.compose.ui.graphics.Color.White,
    )
}

/** A poster frame of [file] (≤ 128 px), or null when the platform cannot read it. Off the main thread only. */
private fun videoFrame(file: File): ImageBitmap? {
    val r = MediaMetadataRetriever()
    return try {
        r.setDataSource(file.absolutePath)
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val frame: Bitmap = r.getFrameAtTime(MediaFormat.posterTimeUs(duration), MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
        MediaFormat.scaleDown(frame, 128).asImageBitmap()
    } catch (_: Exception) {
        null
    } finally {
        runCatching { r.release() }
    }
}

/**
 * v2f: under a turn's diff card, the images, videos and documents that turn created or changed (the workspace diff,
 * so a file a shell command made counts too). v22-dupimg: [files] is the registry's plan for the card
 * ([TurnMediaRegistry.MessageMedia.cardFiles]): not the person's attachments, nothing the turn already drew (by content).
 */
@Composable
fun TurnFilesStrip(files: List<String>) {
    if (files.isEmpty()) return
    androidx.compose.foundation.layout.Column(
        Modifier.testTag(TURN_FILES_TAG),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        files.forEach { MediaCard(it, asFile = true) }
    }
}

/** v22-dupimg (critic R1 S3): the media the live, still streaming answer names; the live steps do not preview them again. */
val LocalLiveAnswerMedia = compositionLocalOf<List<String>> { emptyList() }

/** v22-dupimg: the open chat's one media plan ([TurnMediaRegistry]); null on screens with no chat timeline. */
val LocalTurnMediaPlan = compositionLocalOf<TurnMediaRegistry.Plan?> { null }

/**
 * v22-dupimg: the timeline's media plan, keyed by content. The full plan reads and hashes off the main thread; until it
 * lands, the first frame plans with the keys of the last full plan only ([TurnMediaRegistry.quickKeys]: no disk access on
 * the main thread, critic R1 S4) — a new inline image stays drawn, a new copy waits. Plans are compared by value, so an
 * unchanged decision does not recompose the chat (S5).
 */
/** The last full plan's content keys, for the next first frame ([TurnMediaRegistry.quickKeys]); written off the main thread. */
private class KnownKeys {
    @Volatile var keys: Map<String, String?> = emptyMap()
}

@Composable
fun rememberTurnMediaPlan(messages: List<ChatMessage>): TurnMediaRegistry.Plan {
    val bridge = LocalGuestBridge.current
    val root = LocalProjectHostDir.current ?: com.jarves.mh.ui.LocalMarkdownImageRoot.current
    val inputs = LocalChatInputMedia.current
    val io = com.jarves.mh.ui.LocalThumbnailDecodeContext.current
    // critic R2 S-C: the last full plan's keys are a plain holder, not state and not a remember key — the full plan landing
    // does not plan the timeline again on the main thread; one quick plan per commit, one full plan off it. Scoped to the
    // project folder (a chat in another project never reuses keys of the same relative name).
    val known = remember(root) { KnownKeys() }
    val quick = remember(messages, inputs, known) { TurnMediaRegistry.plan(messages, inputs, TurnMediaRegistry.quickKeys(known.keys)) }
    val full by produceState<Pair<List<ChatMessage>, TurnMediaRegistry.Plan>?>(null, messages, inputs, bridge, root) {
        val plan = withContext(io) { TurnMediaRegistry.plan(messages, inputs, TurnMediaRegistry.fileKeys(bridge, root)) }
        known.keys = plan.keys
        value = messages to plan
    }
    return full?.takeIf { it.first === messages }?.second ?: quick
}
