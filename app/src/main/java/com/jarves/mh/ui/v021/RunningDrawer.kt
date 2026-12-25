package com.jarves.mh.ui.v021

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jarves.mh.R
import com.jarves.mh.ui.design.OutlawIcons
import com.jarves.mh.ui.theme.OutlawTheme

/**
 * OUTLAW 0.2.1 (Antigravity's « 2 tasks running ⌃ » above the composer): what runs beside the main reply — sub-agents,
 * the summary, the second read, a side question — each with its own Stop. The main turn keeps the composer's Stop.
 */
data class RunningItem(val id: String, val label: String, val onStop: (() -> Unit)?)

/** Extra running items other parts of the app contribute (sub-agents, background commands); empty by default. */
val LocalRunningItems = staticCompositionLocalOf<List<RunningItem>> { emptyList() }

const val RUNNING_DRAWER_TAG = "v021_running_drawer"

@Composable
fun RunningDrawer(items: List<RunningItem>, modifier: Modifier = Modifier) {
    if (items.isEmpty()) return
    val c = OutlawTheme.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val title = if (items.size == 1) stringResource(R.string.v021_running_one) else stringResource(R.string.v021_running_many, items.size)
    val reduceMotion = com.jarves.mh.ui.motion.LocalReducedMotion.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = c.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, c.border),
        modifier = modifier.fillMaxWidth().padding(bottom = 6.dp).testTag(RUNNING_DRAWER_TAG),
    ) {
        Column {
            val stateWord = stringResource(if (open) R.string.v021_expanded else R.string.v021_collapsed)
            Surface(
                onClick = { open = !open },
                color = androidx.compose.ui.graphics.Color.Transparent,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).semantics(mergeDescendants = true) {
                    role = Role.Button; stateDescription = stateWord
                },
            ) {
                Row(Modifier.padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    com.jarves.mh.ui.RunningSpinner(14.dp) // R1 design M3: still under « Réduire les animations »
                    Text(title, style = MaterialTheme.typography.bodyMedium, color = c.textPrimary, modifier = Modifier.weight(1f))
                    Icon(OutlawIcons.ChevronDown, contentDescription = null, tint = c.textSecondary, modifier = Modifier.size(18.dp).rotate(if (open) 180f else 0f))
                }
            }
            if (reduceMotion) {
                if (open) RunningList(items)
            } else {
                AnimatedVisibility(open) { RunningList(items) }
            }
        }
    }
}

@Composable
private fun RunningList(items: List<RunningItem>) {
    val c = OutlawTheme.colors
    Column(Modifier.padding(start = 14.dp, end = 6.dp, bottom = 6.dp)) {
        items.forEach { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(item.label, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                item.onStop?.let { stop ->
                    val a11y = stringResource(R.string.v021_stop_named, item.label)
                    TextButton(onClick = stop, modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = a11y }) {
                        Text(stringResource(R.string.v021_stop), color = c.accentText)
                    }
                }
            }
        }
    }
}
