package com.jarves.mh.ui

import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import com.jarves.mh.ui.design.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawLogo
import com.jarves.mh.ui.design.Radius
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.bottomFadeCue

/**
 * FD4 (critique R4-M6): the ONE step model of the first run, in the order PocketDevApp shows the screens:
 * language, background work, Linux (choice of tools, download, install, errors), then the account (Google
 * sign-in for Antigravity, or the provider and its key for the other agents). Every first-run screen takes
 * its number and the total from here, so the counter can't disagree with the flow again.
 */
internal enum class OnboardingStep {
    LANGUAGE, BACKGROUND, LINUX, ACCOUNT;

    /** 1-based, as shown: "Étape 3 sur 4". */
    val number: Int get() = ordinal + 1

    companion object {
        val TOTAL: Int = entries.size
    }
}

/**
 * 0.4 D5: the frame every first-run screen shares — mark or back arrow, language, theme, optional skip,
 * progress dots ("Étape 3 sur 4", from [OnboardingStep]), a scrolling body and a pinned bottom action area. Presentation only:
 * every action is a callback the existing screens already had.
 */
@Composable
internal fun OnboardingFrame(
    step: OnboardingStep?,
    themeMode: AppThemeMode,
    onToggleTheme: () -> Unit,
    modifier: Modifier = Modifier,
    currentLanguageCode: String? = null,
    onSetLanguage: ((String) -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onSkip: (() -> Unit)? = null,
    skipLabel: String? = null,
    showMark: Boolean = true,
    bottomBar: (@Composable ColumnScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = OutlawTheme.colors
    Surface(modifier.fillMaxSize(), color = c.background, contentColor = c.textPrimary) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = Space.s1),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    // DRFIX8 (DR-DRFIX6 M2): the one back link (a linear flow: the parent is the previous step, « ‹ Retour »).
                    com.jarves.mh.ui.engines.IosBackLink(stringResource(R.string.action_back), onBack = onBack)
                } else if (showMark) {
                    Spacer(Modifier.width(Space.s3))
                    OutlawLogo(size = 26.dp, contentDescription = stringResource(R.string.app_name))
                }
                Spacer(Modifier.weight(1f))
                if (currentLanguageCode != null && onSetLanguage != null) LanguagePickerAction(currentLanguageCode, onSetLanguage)
                IconButton(onClick = onToggleTheme) {
                    Icon(
                        if (themeMode == AppThemeMode.DARK) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                        contentDescription = stringResource(R.string.theme_toggle),
                        tint = c.textSecondary,
                    )
                }
                if (onSkip != null) {
                    TextButton(onClick = onSkip, modifier = Modifier.heightIn(min = Space.touchTarget)) {
                        Text(skipLabel ?: stringResource(R.string.d04_onb_skip), color = c.textSecondary, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (step != null) OnboardingProgress(step, Modifier.padding(horizontal = Space.s5))
            // FD4 R4-M7: at 150 % the body runs under the pinned action bar ("Copie le code…" on sign-in); the
            // bottom fade says it scrolls, so no step looks like the last one when it isn't.
            val bodyScroll = rememberScrollState()
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .bottomFadeCue(bodyScroll, c.background, 28.dp, maxAlpha = 0.8f)
                    .verticalScroll(bodyScroll)
                    .padding(horizontal = Space.s5),
            ) {
                Spacer(Modifier.height(Space.s5))
                content()
                Spacer(Modifier.height(Space.s5))
            }
            if (bottomBar != null) {
                HorizontalDivider(thickness = 1.dp, color = c.border)
                Column(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = Space.s5, vertical = Space.s4),
                    verticalArrangement = Arrangement.spacedBy(Space.s2),
                    content = bottomBar,
                )
            }
        }
    }
}

/** One segment per [OnboardingStep] (done = accent, current = accent and longer, next = border) plus "Étape 3 sur 4". */
@Composable
internal fun OnboardingProgress(current: OnboardingStep, modifier: Modifier = Modifier) {
    val c = OutlawTheme.colors
    val step = current.number
    val label = stringResource(R.string.d04_onb_step, step, OnboardingStep.TOTAL)
    Row(
        modifier.fillMaxWidth().padding(top = Space.s1).semantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (i in 1..OnboardingStep.TOTAL) {
            Box(
                Modifier
                    .height(4.dp)
                    .width(if (i == step) 28.dp else 12.dp)
                    .background(if (i <= step) c.accent else c.border, Radius.shapeS),
            )
        }
        Spacer(Modifier.width(Space.s2))
        Text(label, style = MaterialTheme.typography.labelMedium, color = c.textTertiary)
    }
}

/** Big title + one supporting paragraph: the top of every onboarding step. */
@Composable
internal fun OnboardingHeading(title: String, body: String? = null) {
    val c = OutlawTheme.colors
    Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = c.textPrimary, modifier = Modifier.semantics { heading() })
    if (body != null) {
        Spacer(Modifier.height(Space.s3))
        Text(body, style = MaterialTheme.typography.bodyLarge, color = c.textSecondary)
    }
}

/** A line icon, a bold line and a short explanation: the three promises of the welcome step. */
@Composable
internal fun OnboardingPoint(icon: ImageVector, title: String, body: String) {
    val c = OutlawTheme.colors
    Row(Modifier.fillMaxWidth().padding(vertical = Space.s3), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 2.dp).size(22.dp), tint = c.textPrimary)
        Spacer(Modifier.width(Space.s4))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = c.textPrimary)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
}

/** A quiet, bordered note (Wi-Fi advice, what happens next). [tone] colours the icon only. */
@Composable
internal fun OnboardingNote(icon: ImageVector, text: String, modifier: Modifier = Modifier, tone: Color = OutlawTheme.colors.textSecondary) {
    val c = OutlawTheme.colors
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = Radius.shapeM,
        color = c.surface,
        contentColor = c.textPrimary,
        border = BorderStroke(1.dp, c.border),
    ) {
        Row(Modifier.padding(Space.s4), verticalAlignment = Alignment.Top) {
            Icon(icon, null, Modifier.size(20.dp), tint = tone)
            Spacer(Modifier.width(Space.s3))
            Text(text, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
        }
    }
}
