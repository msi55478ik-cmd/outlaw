@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.jarves.mh.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.OutlawIcons

/** One quiet row of the « + » sheet's list (Vidéo, Audio…). */
internal data class PlusRow(val label: String, val icon: ImageVector, val tag: String, val onClick: () -> Unit)

/**
 * OUTLAW 0.2.2 B2 item 11 (Gemini / Claude « Ajouter à la session », ChatGPT's « + »; Guest's videos 3:06–3:08 PM): the
 * composer's « + » opens a Material 3 bottom sheet — three large tiles first (Appareil photo, Photos → the system photo
 * picker, Fichiers), then a plain list of the other ways in. No dead row: a row exists only when its action does.
 */
@Composable
internal fun ComposerPlusSheet(
    onDismiss: () -> Unit,
    onCamera: () -> Unit,
    onPhotos: () -> Unit,
    onFiles: () -> Unit,
    rows: List<PlusRow>,
) {
    val c = OutlawTheme.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // The page colour under raised tiles, so the tiles read in light and dark alike (Gemini's sheet).
        containerColor = c.background,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        tonalElevation = 0.dp,
    ) {
        ComposerPlusSheetContent(
            onCamera = { onDismiss(); onCamera() },
            onPhotos = { onDismiss(); onPhotos() },
            onFiles = { onDismiss(); onFiles() },
            rows = rows.map { r -> r.copy(onClick = { onDismiss(); r.onClick() }) },
        )
    }
}

/** The sheet's body (drawn alone in the goldens: a modal sheet is its own window). */
@Composable
internal fun ComposerPlusSheetContent(onCamera: () -> Unit, onPhotos: () -> Unit, onFiles: () -> Unit, rows: List<PlusRow>) {
    val c = OutlawTheme.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp).navigationBarsPadding().testTag(PLUS_SHEET_TAG)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PlusTile(stringResource(R.string.v022b2_plus_camera), OutlawIcons.Camera, PLUS_TILE_CAMERA_TAG, onCamera, Modifier.weight(1f))
            PlusTile(stringResource(R.string.v022b2_plus_photos), Icons.Outlined.Image, PLUS_TILE_PHOTOS_TAG, onPhotos, Modifier.weight(1f))
            PlusTile(stringResource(R.string.v022b2_plus_files), OutlawIcons.Paperclip, PLUS_TILE_FILES_TAG, onFiles, Modifier.weight(1f))
        }
        if (rows.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.surfaceRaised)) {
                rows.forEach { r ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = r.onClick).padding(horizontal = 16.dp).testTag(r.tag),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(r.icon, null, Modifier.size(22.dp), tint = c.textSecondary)
                        Spacer(Modifier.width(14.dp))
                        Text(r.label, style = OutlawTheme.type.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun PlusTile(label: String, icon: ImageVector, tag: String, onClick: () -> Unit, modifier: Modifier) {
    val c = OutlawTheme.colors
    Column(
        modifier
            .heightIn(min = 92.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(c.surfaceRaised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 14.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(26.dp), tint = c.textPrimary)
        Spacer(Modifier.height(8.dp))
        Text(label, style = OutlawTheme.type.bodySmall, color = c.textPrimary, textAlign = TextAlign.Center, maxLines = 2)
    }
}

internal const val PLUS_SHEET_TAG = "v022b2-plus-sheet"
internal const val PLUS_TILE_CAMERA_TAG = "v022b2-plus-camera"
internal const val PLUS_TILE_PHOTOS_TAG = "v022b2-plus-photos"
internal const val PLUS_TILE_FILES_TAG = "v022b2-plus-files"
