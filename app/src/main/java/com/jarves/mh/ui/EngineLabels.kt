package com.jarves.mh.ui

import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import com.jarves.mh.ui.design.TypeScale
import com.jarves.mh.ui.design.Radius
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jarves.mh.R
import com.jarves.mh.ui.design.DisplayTextStyle
import com.jarves.mh.ui.design.Space
import com.jarves.mh.ui.theme.OutlawTheme
import androidx.compose.foundation.layout.statusBarsPadding
import com.jarves.mh.data.ApiKeyInfo
import com.jarves.mh.model.AgentKind
import com.jarves.mh.runtime.acp.isAcp
import com.jarves.mh.model.ProviderKind
import com.jarves.mh.model.ProviderProfile
import com.jarves.mh.model.defaultDshApiForProvider
import com.jarves.mh.model.inferredDshApiForUrl
import com.jarves.mh.network.ConnectionValidation
import com.jarves.mh.network.DiscoveredModel
import com.jarves.mh.network.ModelDiscoveryResult
import com.jarves.mh.runtime.AntigravityAuthStatus
import com.jarves.mh.ui.theme.PocketOrange
import kotlinx.coroutines.launch
import com.jarves.mh.ui.design.byteSizeLabel


// Moved from the removed AgentScreen.kt (lane S1): labels shared by the Moteurs screen, the chat and Settings.
internal data class KeyConnectionStatus(
    val message: String,
    val successful: Boolean? = null,
    val providerMessage: String? = null,
    val label: String = if (successful == true) "Verified" else "Failed",
)

@Composable
internal fun localizeAgentInstallMessage(message: String): String {
    val trimmed = message.trim().removePrefix("• ").removePrefix("- ").trim()
    return if (trimmed.startsWith("Downloading ") && trimmed.endsWith(" bundle")) {
        stringResource(
            R.string.runtime_msg_downloading_bundle,
            trimmed.removePrefix("Downloading ").removeSuffix(" bundle"),
        )
    } else {
        message
    }
}

/** Formats Antigravity model identifiers into clean, human-friendly names. */
/** "Gemini 3.6 Flash · Élevé": the model's label with the effort in the UI language (M13: no raw "(High)"). */
@Composable
internal fun localizedModelName(id: String): String {
    val name = ModelNames.parse(id)
    val effort = name.effort?.takeIf { it in com.jarves.mh.runtime.ANTIGRAVITY_EFFORTS || it == "minimal" }
    val effortRes = agyEffortLabelRes(effort) ?: return name.label
    return name.label + com.jarves.mh.ui.design.joinSeparator() + stringResource(effortRes)
}

internal fun formatAntigravityModelName(id: String): String = ModelNames.parse(id).let { name ->
    if (name.effort == null) name.label
    else name.label + " (" + name.effort.replaceFirstChar { it.titlecase(java.util.Locale.ROOT) } + ")"
}

/** Returns tier classification badges for Antigravity models. */
@Composable
internal fun formatAntigravityModelTier(id: String): String = when {
    id.contains("3.8") -> stringResource(R.string.agent_recommended)
    id.contains("3.6") -> stringResource(R.string.st_tier_stable)
    id.contains("3.1-pro") -> stringResource(R.string.st_tier_pro_reasoning)
    id.contains("claude") -> "Anthropic"
    id.contains("gpt") -> stringResource(R.string.st_tier_open_source)
    else -> ""
}
