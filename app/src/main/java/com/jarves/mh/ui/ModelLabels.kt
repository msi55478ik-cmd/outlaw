package com.jarves.mh.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.jarves.mh.R
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.DevStack
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.ProviderKind

/*
 * Display-only labels for model enums. The English fields on the enums stay as-is
 * because they are also used for logs, persistence and text sent to agents; UI code
 * should go through these helpers instead.
 */

@StringRes
fun ProviderKind.titleRes(): Int = when (this) {
    ProviderKind.CLAUDE -> R.string.provider_title_claude
    ProviderKind.ANTHROPIC -> R.string.provider_title_anthropic
    ProviderKind.LLM_ROUTER -> R.string.provider_title_openrouter
    ProviderKind.DEEPSEEK -> R.string.provider_title_deepseek
    ProviderKind.KIMI -> R.string.provider_title_kimi
    ProviderKind.OPENCODE_ZEN -> R.string.provider_title_opencode
    ProviderKind.NVIDIA_NIM -> R.string.provider_title_nvidia
    ProviderKind.CUSTOM -> R.string.provider_title_custom
}

@StringRes
fun AgentKind.titleRes(): Int = when (this) {
    AgentKind.CLAUDE_CODE -> R.string.agent_title_claude
    AgentKind.DEEPSEEK_HARNESS -> R.string.agent_title_deepseek
    AgentKind.ANTIGRAVITY -> R.string.agent_title_antigravity
    AgentKind.CURSOR -> R.string.agent_title_cursor
    AgentKind.COPILOT -> R.string.agent_title_copilot
    AgentKind.OUTLAW -> R.string.agent_title_outlaw
    AgentKind.HERMES_AGENT -> R.string.agent_title_hermes_agent
    AgentKind.OPENCLAW -> R.string.agent_title_openclaw
    AgentKind.GEMINI_CLI -> R.string.agent_title_gemini_cli
    AgentKind.CODEX -> R.string.agent_title_codex
}

@StringRes
fun DevStack.labelRes(): Int = when (this) {
    DevStack.WEB -> R.string.md_stack_web_label
    DevStack.PYTHON -> R.string.md_stack_python_label
    DevStack.ANDROID -> R.string.md_stack_android_label
    DevStack.CPP -> R.string.md_stack_cpp_label
    DevStack.PHP -> R.string.md_stack_php_label
}

// Composable variants (LocalContext is already localized).
@Composable fun ProviderKind.localizedTitle(): String = stringResource(titleRes())
@Composable fun AgentKind.localizedTitle(): String = stringResource(titleRes())
@Composable fun DevStack.localizedLabel(): String = stringResource(labelRes())

// Context variants for non-Compose code; resolved in the language chosen inside the app.
fun ProviderKind.localizedTitle(context: Context): String = AppStrings.get(context, titleRes())
fun AgentKind.localizedTitle(context: Context): String = AppStrings.get(context, titleRes())
fun DevStack.localizedLabel(context: Context): String = AppStrings.get(context, labelRes())

/** Localized relative form of [Project.updatedAtMillis] (mirrors [Project.formattedUpdatedAt]). */
@Composable
fun Project.localizedUpdatedAt(): String {
    val diff = System.currentTimeMillis() - updatedAtMillis
    val minutes = diff / 60_000L
    val hours = minutes / 60
    val days = hours / 24
    return when {
        diff < 60_000L -> stringResource(R.string.md_time_just_now)
        minutes < 60 -> stringResource(R.string.md_time_minutes_ago, minutes)
        hours < 24 -> stringResource(R.string.md_time_hours_ago, hours)
        days == 1L -> stringResource(R.string.md_time_yesterday)
        days < 7 -> stringResource(R.string.md_time_days_ago, days)
        else -> formattedUpdatedAt
    }
}

/** Project descriptions created in English by older versions, shown localized. */
@Composable
fun Project.localizedDescription(): String = when (description) {
    "Starter web project" -> stringResource(R.string.vm_starter_web_project)
    else -> description
}

/** Default chat titles saved in English (model default, older versions) shown localized. */
@Composable
fun ProjectChat.localizedTitle(): String = when (title) {
    "New chat" -> stringResource(R.string.vm_new_chat)
    "Main chat" -> stringResource(R.string.vm_main_chat)
    else -> title
}
