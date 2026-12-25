package com.jarves.mh.ui

import com.jarves.mh.ui.design.OutlawIcons
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import com.jarves.mh.ui.design.ListRow
import com.jarves.mh.ui.design.RowGroup
import com.jarves.mh.ui.design.RowDivider
import com.jarves.mh.ui.design.RowValue
import com.jarves.mh.ui.design.SectionLabel
import com.jarves.mh.ui.design.PrimaryButton
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import android.app.ActivityManager
import android.os.Build
import java.util.Locale
import com.jarves.mh.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.LightMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack
import com.jarves.mh.runtime.supportsArm64Runtime
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.ui.theme.AppThemeMode
import com.jarves.mh.ui.design.byteSizeLabel

private data class DevStackVisuals(
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val tag: String,
)

private fun getDevStackVisuals(stack: DevStack): DevStackVisuals = when (stack) {
    DevStack.WEB -> DevStackVisuals(
        icon = OutlawIcons.Globe,
        tag = "HTML · CSS · JS · TS",
    )
    DevStack.PYTHON -> DevStackVisuals(
        icon = Icons.Outlined.Terminal,
        tag = "python3 + pip + venv",
    )
    DevStack.ANDROID -> DevStackVisuals(
        icon = Icons.Outlined.Android,
        tag = "OpenJDK build tools",
    )
    DevStack.CPP -> DevStackVisuals(
        icon = Icons.Outlined.Memory,
        tag = "gcc + g++ + cmake",
    )
    DevStack.PHP -> DevStackVisuals(
        icon = Icons.Outlined.Dns,
        tag = "php-cli + Composer",
    )
}


/**
 * FD4 (critique R4-M6): what the first run downloads, in bytes, as published: the Linux core is our Ubuntu
 * 24.04 bundle (runtime/RuntimeInstaller CORE_BUNDLE_NOBLE, 73,519,889 B = "74 Mo", the same number as the
 * Linux upgrade card), the agents and toolchains are their bundles' sizes, and Antigravity is the agy 1.3.4
 * arm64 tarball (59,186,788 B, read from its download server on 2026-10-14). Shown with [byteSizeLabel].
 */
internal object SetupDownloads {
    const val LINUX_CORE = 73_519_889L
    const val CLAUDE_CODE = 75_289_800L
    const val DEEPSEEK_HARNESS = 27_752_194L
    const val ANTIGRAVITY = 59_186_788L
    /** L6: the official linux-arm64 packages read on 2026-10-15 (cursor agent-cli-package, copilot-linux-arm64). */
    const val CURSOR = 181_758_368L
    const val COPILOT = 118_208_926L
    const val PYTHON = 55_419_626L
    const val ANDROID = 569_652_007L

    fun agent(agent: AgentKind): Long = when (agent) {
        AgentKind.CLAUDE_CODE -> CLAUDE_CODE
        AgentKind.DEEPSEEK_HARNESS -> DEEPSEEK_HARNESS
        AgentKind.ANTIGRAVITY -> ANTIGRAVITY
        AgentKind.CURSOR -> CURSOR
        AgentKind.COPILOT -> COPILOT
        // Built into the app: nothing to download beyond the Linux core.
        AgentKind.OUTLAW -> 0L
        // v2e: no pinned archive (the official installer / npm fetch their own parts); 0 = no size shown, the row says why.
        AgentKind.HERMES_AGENT, AgentKind.OPENCLAW, AgentKind.GEMINI_CLI, AgentKind.CODEX -> 0L
    }

    fun stack(stack: DevStack): Long? = when (stack) {
        DevStack.PYTHON -> PYTHON
        DevStack.ANDROID -> ANDROID
        else -> null
    }
}

/** Total first download in bytes for the chosen agent and toolchains; null when the APK bundles everything. */
internal fun setupDownloadBytes(selected: Set<DevStack>, agent: AgentKind): Long? {
    if (BuildConfig.OFFLINE_RUNTIME_BUNDLES) return null
    return SetupDownloads.LINUX_CORE + SetupDownloads.agent(agent) + selected.sumOf { SetupDownloads.stack(it) ?: 0L }
}

@Composable
private fun stackTitle(stack: DevStack): String = when (stack) {
    DevStack.WEB -> "Web"
    DevStack.PYTHON -> "Python"
    DevStack.ANDROID -> "Android"
    DevStack.CPP -> "C/C++"
    DevStack.PHP -> "PHP"
}

@Composable
internal fun setupTimeEstimate(selected: Set<DevStack>): String {
    var minimumMinutes = 3
    var maximumMinutes = 5
    if (DevStack.PYTHON in selected) {
        minimumMinutes += 1
        maximumMinutes += 2
    }
    if (DevStack.ANDROID in selected) {
        minimumMinutes += 7
        maximumMinutes += 10
    }
    if (DevStack.CPP in selected) {
        minimumMinutes += 3
        maximumMinutes += 5
    }
    if (DevStack.PHP in selected) {
        minimumMinutes += 2
        maximumMinutes += 4
    }
    return stringResource(R.string.setup_time_minutes, minimumMinutes, maximumMinutes)
}

@Composable
private fun stackDownloadLabel(stack: DevStack): String = when {
    stack == DevStack.WEB -> com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.ws_stack_included)
    BuildConfig.OFFLINE_RUNTIME_BUNDLES && stack in setOf(DevStack.PYTHON, DevStack.ANDROID) -> com.jarves.mh.ui.design.joinSeparator() + stringResource(R.string.ws_stack_included)
    !BuildConfig.OFFLINE_RUNTIME_BUNDLES && SetupDownloads.stack(stack) != null -> com.jarves.mh.ui.design.joinSeparator() + byteSizeLabel(SetupDownloads.stack(stack)!!)
    else -> ""
}

@Composable
private fun toolchainDownloadSummary(selected: Set<DevStack>, agent: AgentKind): String {
    if (BuildConfig.OFFLINE_RUNTIME_BUNDLES) return stringResource(R.string.ws_bundles_included_offline)
    val total = setupDownloadBytes(selected, agent) ?: 0L
    val laterPackages = selected.intersect(setOf(DevStack.CPP, DevStack.PHP))
    val downloadText = stringResource(R.string.fd4_download_total, byteSizeLabel(total), byteSizeLabel(SetupDownloads.LINUX_CORE))
    val laterText = stringResource(R.string.ws_download_c_php_later)
    val wifiText = stringResource(R.string.ws_download_wifi_recommended)
    return buildString {
        append(downloadText)
        if (laterPackages.isNotEmpty()) append(com.jarves.mh.ui.design.joinSeparator()).append(laterText)
        if (total >= 500) append(com.jarves.mh.ui.design.joinSeparator()).append(wifiText)
    }
}

@Composable
private fun DevStackChoiceRow(
    stack: DevStack,
    selected: Boolean,
    locked: Boolean,
    onClick: () -> Unit,
) {
    val c = OutlawTheme.colors
    val visuals = getDevStackVisuals(stack)
    ListRow(
        title = stackTitle(stack) + stackDownloadLabel(stack),
        icon = visuals.icon,
        value = visuals.tag,
        onClick = if (locked) null else onClick,
        trailing = {
            Checkbox(
                checked = selected,
                // D8 a11y: the row is the one target (it reads the stack name); the box only shows the state.
                onCheckedChange = null,
                enabled = !locked,
                colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary, disabledCheckedColor = c.textTertiary),
            )
        },
    )
}

@Composable
private fun AgentChoiceRow(
    agent: AgentKind,
    title: String,
    recommendedLabel: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = OutlawTheme.colors
    ListRow(
        title = title,
        value = byteSizeLabel(SetupDownloads.agent(agent)),
        onClick = onClick,
        leading = {
            RadioButton(
                selected = selected,
                onClick = null, // D8 a11y: the row selects; one labelled target.
                modifier = Modifier.size(24.dp),
                colors = RadioButtonDefaults.colors(selectedColor = c.textPrimary, unselectedColor = c.textTertiary),
            )
        },
        badge = if (agent == AgentKind.ANTIGRAVITY) {
            { Text(recommendedLabel, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = c.accentText) }
        } else null,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AgentSwitchSheet(
    selected: AgentKind,
    onSelect: (AgentKind) -> Unit,
    onDismiss: () -> Unit,
) {
    // Resolve text before entering ModalBottomSheet. Dialog windows can expose
    // the activity's base resources instead of our dynamically localized context.
    val localizedContext = LocalContext.current
    val sheetTitle = localizedContext.getString(R.string.agent_choose_title)
    val recommendedLabel = localizedContext.getString(R.string.agent_recommended)
    val agentLabels = AgentKind.firstRunChoices.associateWith { agent ->
        localizedContext.getString(agent.titleRes())
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Text(
                sheetTitle,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.semantics { heading() },
            )
            Spacer(Modifier.height(16.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = Radius.shapeM,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Column {
                    AgentKind.firstRunChoices.forEachIndexed { index, agent ->
                        val labels = agentLabels.getValue(agent)
                        AgentChoiceRow(
                            agent = agent,
                            title = labels,
                            recommendedLabel = recommendedLabel,
                            selected = agent == selected,
                            onClick = { onSelect(agent) },
                        )
                        if (index != AgentKind.firstRunChoices.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                            )
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SpecRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String,
    statusOk: Boolean,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (statusOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = label,
            fontSize = TypeScale.caption,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            fontSize = TypeScale.caption,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
internal fun localizeRuntimeMessage(message: String): String {
    val trimmed = message.trim().removePrefix("• ").removePrefix("- ").removePrefix("$ ").trim()
    return when {
        trimmed.startsWith("Downloading ") && trimmed.endsWith(" bundle") -> {
            val name = trimmed.removePrefix("Downloading ").removeSuffix(" bundle")
            stringResource(R.string.runtime_msg_downloading_bundle, name)
        }
        trimmed.startsWith("Loading ") && trimmed.endsWith(" bundle") -> {
            val name = trimmed.removePrefix("Loading ").removeSuffix(" bundle")
            stringResource(R.string.runtime_msg_loading_bundle, name)
        }
        trimmed.equals("Preparing the private development runtime", ignoreCase = true) ||
            trimmed.contains("Preparing the private development runtime", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_preparing_runtime)
        }
        trimmed.startsWith("Verifying and unpacking the ") -> {
            val name = trimmed.removePrefix("Verifying and unpacking the ").removeSuffix(" runtime")
            stringResource(R.string.runtime_msg_verifying_unpacking, name)
        }
        trimmed.endsWith(" tools installed") -> {
            val name = trimmed.removeSuffix(" tools installed")
            stringResource(R.string.runtime_msg_tools_installed, name)
        }
        trimmed.equals("Checking private runtime files", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_checking_files)
        }
        trimmed.equals("Preparing the Android runtime bridge", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_preparing_bridge)
        }
        trimmed.equals("Private runtime is ready", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_runtime_ready)
        }
        // Default RuntimeSetupSnapshot message, created before any localized progress arrives.
        trimmed.equals("Preparing your private coding workspace", ignoreCase = true) -> {
            stringResource(R.string.rt_setup_preparing_workspace)
        }
        trimmed.equals("Setup complete", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_setup_complete)
        }
        trimmed.contains("Resuming Mobile Harness setup", ignoreCase = true) -> {
            stringResource(R.string.runtime_msg_resuming_setup)
        }
        trimmed.startsWith("Downloading ") && !trimmed.startsWith("Downloading: ") -> {
            val rest = trimmed.removePrefix("Downloading ")
            stringResource(R.string.runtime_msg_downloading_generic, rest)
        }
        trimmed.startsWith("Installing ") -> {
            val rest = trimmed.removePrefix("Installing ")
            stringResource(R.string.runtime_msg_installing_generic, rest)
        }
        else -> message
    }
}
