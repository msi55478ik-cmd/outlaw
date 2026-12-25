package com.jarves.mh.ui.myagents

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.2 B2 item 5: an emoji avatar — the emoji in full colour exactly as the system font draws it (no tint, no
 * colour filter, no alpha), centred on a soft neutral round tile; the green dot while the agent works.
 */
@Composable
fun EmojiAvatar(emoji: String, size: Dp, modifier: Modifier = Modifier, running: Boolean = false, contentDescription: String? = null) {
    val c = OutlawTheme.colors
    val fontSize = with(LocalDensity.current) { (size * 0.56f).toSp() }
    Box(modifier.size(size).testTag(EMOJI_AVATAR_TAG)) {
        Box(
            Modifier.size(size).clip(CircleShape).background(c.surfaceRaised)
                .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            // An emoji glyph ignores the text colour; no colour is given so nothing can tint it.
            Text(emoji, style = TextStyle(fontSize = fontSize, lineHeight = fontSize, textAlign = TextAlign.Center))
        }
        if (running) {
            val dot = size * 0.26f
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 1.dp, y = 1.dp).size(dot).clip(CircleShape)
                    .background(com.jarves.mh.ui.design.ios.IosColors.groupedCell(c)).padding(2.dp).clip(CircleShape)
                    .background(com.jarves.mh.ui.theme.Spatial.accent(c.isDark)),
            )
        }
    }
}

const val EMOJI_AVATAR_TAG = "v022b2-emoji-avatar"
