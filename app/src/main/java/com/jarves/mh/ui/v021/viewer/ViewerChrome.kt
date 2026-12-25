package com.jarves.mh.ui.v021.viewer

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

// OUTLAW 0.2.1 lane V: the chrome shared by the full-screen viewers (reply, PDF, browser, chart, comment).

/** A 48 dp round icon button of the viewers (label read by TalkBack; dimmed and inert when [enabled] is false). */
@Composable
internal fun ViewerIconButton(icon: ImageVector, label: String, onClick: () -> Unit, enabled: Boolean = true, onDark: Boolean = false) {
    val c = OutlawTheme.colors
    val tint = when {
        onDark -> if (enabled) Color.White else Color.White.copy(alpha = 0.38f)
        enabled -> c.textPrimary
        else -> c.textDisabled
    }
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(21.dp), tint = tint) }
}

/** The viewers' top bar: close at the start, the title (a heading) and its [subtitle], then [actions]. */
@Composable
internal fun ViewerTopBar(
    title: String,
    onClose: () -> Unit,
    onDark: Boolean = false,
    subtitle: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val c = OutlawTheme.colors
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(start = 4.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ViewerIconButton(OutlawIcons.Close, stringResource(R.string.v021v_close), onClose, onDark = onDark)
        Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
            Text(
                title,
                style = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.W600),
                color = if (onDark) Color.White else c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.semantics { heading() },
            )
            subtitle?.invoke()
        }
        actions()
    }
}

