package com.jarves.mh.ui.v027

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R

/** 0.2.7 polish: a status reaction drawn as a bundled colour emoji image. */
const val V027_EMOJI_IMAGE_TAG = "v027-emoji-image"

/**
 * 0.2.7 polish (root review 20:10Z: in light mode 👀 rendered as « ·· », and « … » on the loop sheet). The agent's status
 * reactions 👀 💬 ✋ ✅ ❌ are drawn from bundled colour images — Noto Emoji (googlefonts/noto-emoji, 2D/png/72, Apache-2.0,
 * see NOTICE) — so they look the same on every phone, in light, dark and Arabic, whatever emoji font the phone carries.
 * Any other emoji (one an agent chose itself) is text, drawn by the phone's own emoji font.
 */
object EmojiGlyph {
    private val IMAGES = mapOf(
        "👀" to R.drawable.v027_emoji_eyes,
        "💬" to R.drawable.v027_emoji_speech,
        "✋" to R.drawable.v027_emoji_hand,
        "✅" to R.drawable.v027_emoji_check,
        "❌" to R.drawable.v027_emoji_cross,
    )

    /** The bundled image for [emoji] (a variation selector ignored), or null when the phone's font draws it. */
    fun image(emoji: String): Int? = IMAGES[emoji.replace("\uFE0F", "").trim()]

    /** One entry per emoji in [s] (« 👀✅ » → 👀, ✅), whole graphemes kept (skin tones, flags, joined families). */
    fun split(s: String): List<String> {
        val it = java.text.BreakIterator.getCharacterInstance()
        it.setText(s)
        val out = ArrayList<String>()
        var start = it.first()
        var end = it.next()
        while (end != java.text.BreakIterator.DONE) {
            s.substring(start, end).takeIf { g -> g.isNotBlank() }?.let(out::add)
            start = end; end = it.next()
        }
        return out
    }
}

/** One emoji at [size] (18–20 dp): the bundled image for the status set, else the phone's emoji font at the same size. */
@Composable
fun Emoji(emoji: String, modifier: Modifier = Modifier, size: Dp = 18.dp) {
    val res = EmojiGlyph.image(emoji)
    if (res != null) {
        Image(painterResource(res), contentDescription = null, modifier = modifier.size(size).testTag(V027_EMOJI_IMAGE_TAG))
    } else {
        Text(emoji, modifier, fontSize = (size.value * 0.9f).sp, maxLines = 1)
    }
}
