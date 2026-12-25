package com.jarves.mh.ui.obsidian

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * The idle canvas. 2.1 « finesse » (Guest 2026-10-25 15:47Z, ChatGPT's Android home as the reference): a calm, empty
 * canvas — the small Outlaw mark (no halo) and « Que construit-on ? » in Medium, floating in the middle.
 * beta-4 (Guest 2026-10-27 01:37, « Enlève »): no status line under the title and no quick actions; the project is
 * picked from the drawer. With a bounded height the title floats in the middle; under live sections it stacks.
 */
/** Below this canvas height (× the font scale) the home stacks instead of floating the title. */
private val HOME_ROOMY_HEIGHT = 340.dp

@Composable
fun ObsidianIdleHero(
    modifier: Modifier = Modifier,
    /** beta2: an agent is thinking / editing / building (the header's live state): the logo turns. */
    busy: Boolean = false,
    /** 0.2 item 3: « Créer une appli » under the title (null = none, as before). */
    onCreateApp: (() -> Unit)? = null,
) {
    BoxWithConstraints(modifier.fillMaxWidth().testTag(IDLE_TAG)) {
        val bounded = constraints.hasBoundedHeight
        // Short on height (landscape, the keyboard up, 150 % text): the pieces scroll inside the canvas (critic R1 S2).
        val roomy = bounded && maxHeight >= HOME_ROOMY_HEIGHT * LocalDensity.current.fontScale.coerceAtLeast(1f)
        Column(
            when {
                roomy -> Modifier.fillMaxWidth().height(maxHeight)
                bounded -> Modifier.fillMaxWidth().height(maxHeight).verticalScroll(rememberScrollState())
                else -> Modifier.fillMaxWidth()
            },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = if (roomy) Arrangement.Center else Arrangement.Top,
        ) {
            IdleTitle(busy)
            Spacer(Modifier.height(4.dp))
            if (onCreateApp != null) {
                Spacer(Modifier.height(16.dp))
                CreateAppEntry(onClick = onCreateApp)
            }
        }
    }
}

@Composable
private fun ColumnScope.IdleTitle(busy: Boolean) {
    val c = OutlawTheme.colors
    // beta2 (Guest 2026-10-24): the Outlaw mark (ring + satellite dot), drawn live; 2.1: small, flat, no halo, no glass.
    OutlawLogoMark(ObsidianFinesse.idleLogo, busy = busy, label = "Outlaw")
    Spacer(Modifier.height(14.dp))
    Text(
        stringResource(R.string.obs_idle_title),
        // Design loop r3 (judge r1, Claude / ChatGPT): the one line of the empty home in 24 sp semi-bold, not a faint 20 sp.
        style = ObsidianType.calmTitle.copy(fontSize = 24.sp, lineHeight = 30.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold),
        color = c.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 12.dp).semantics { heading() },
    )
}

const val IDLE_TAG = "obsidian-idle"
