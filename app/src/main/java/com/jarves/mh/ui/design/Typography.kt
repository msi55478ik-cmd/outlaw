package com.jarves.mh.ui.design

import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.jarves.mh.ui.theme.OutlawFonts
import com.jarves.mh.ui.theme.OutlawType

// 0.5 (lane T, ADR 0001): the 0.4 type names are kept as aliases onto OutlawType so screens owned by other
// lanes follow the new scale without edits. New code reads OutlawType / MaterialTheme.typography.

/** Inter (variable), the UI family. */
val Inter: FontFamily = OutlawFonts.Sans

/** JetBrains Mono (variable): code, paths, commands only. */
val JetBrainsMono: FontFamily = OutlawFonts.Mono

/** 0.4 size names mapped onto the 0.5 scale (tokens.json typography.scale). */
object TypeScale {
    val display = OutlawType.display.fontSize
    val titleLarge = OutlawType.titleLarge.fontSize
    val titleMedium = OutlawType.titleMedium.fontSize
    val bodyLarge = OutlawType.body.fontSize
    val bodyMedium = OutlawType.bodyMedium.fontSize
    val labelLarge = OutlawType.labelLarge.fontSize
    val labelMedium = OutlawType.labelMedium.fontSize
    val caption = OutlawType.labelSmall.fontSize
    val code = OutlawType.code.fontSize
}

/** The Material3 typography (LTR); PocketTheme picks the RTL variant itself. */
val OutlawTypography: Typography get() = OutlawType.typography

/**
 * Message text (bubbles, Markdown answers, composer): the paragraph direction follows its own first
 * strong character, not the UI. Latin text in the Arabic UI stays LTR (punctuation in place), Arabic
 * in a French UI reads RTL. UI chrome keeps the layout direction.
 */
fun TextStyle.forMessage(): TextStyle = copy(textDirection = TextDirection.Content)

/**
 * 0.2.5 ROOT STEER 3: [s] (what a person or an agent wrote) isolated inside a line of the app's own words (FSI … PDI), so a
 * French comment in an Arabic line keeps its order and does not drag the punctuation around it.
 */
fun bidiIsolate(s: String): String = "\u2068" + s + "\u2069"

/** Code: what you see must equal what you copy, so JetBrains Mono's ligatures (=> as ⇒) are off. */
val CodeTextStyle: TextStyle = OutlawType.code.copy(fontFeatureSettings = "liga 0, calt 0")

private val DisplayBase: TextStyle = OutlawType.display.copy(fontWeight = FontWeight.W600)

/** Display titles (screen heroes only). No tracking in RTL: any letter spacing breaks Arabic letter joining. */
val DisplayTextStyle: TextStyle
    @Composable @ReadOnlyComposable get() =
        if (LocalLayoutDirection.current == LayoutDirection.Rtl) DisplayBase.copy(letterSpacing = 0.sp) else DisplayBase
