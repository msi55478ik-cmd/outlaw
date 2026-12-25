package com.jarves.mh.ui.firstrun

import com.jarves.mh.model.ProviderKind
import com.jarves.mh.ui.AppUiState
import com.jarves.mh.ui.StartupStage

/**
 * Onboarding V3 (Guest 2026-10-26 11:27Z « Fait un bon écran de démarrage outlaw, il est confus »): before the first
 * chat a new person sees at most three screens — Bienvenue, how the AI runs, Ubuntu — and one more (the account sign-in)
 * only on the account path, because that sign-in runs inside Ubuntu. The project sheet, the 9-engine list and the three
 * background-permission screens left the first run (MY/ONBOARDING_AUDIT.md). The step is DERIVED from persisted facts
 * (preferences, the runtime stage, the AI path in [FirstRunStore]), never held only in memory, so a process death
 * anywhere in the flow reopens on the same step.
 */
enum class FirstRunStep {
    WELCOME,
    AI,
    RUNTIME,
    /** Account path only: Linux is ready and the chosen engine still has no account. */
    CONNECT,
    /** Nothing left to ask: the host ends the first run on its own (no screen of its own; the launch view shows). */
    FINISHING,
    DONE,
}

/** How the person chose to run the AI on the « IA » screen. */
enum class AiPath { KEY, ACCOUNT, LATER }

data class FirstRunFacts(
    val languageChosen: Boolean,
    val engineChosen: Boolean,
    val stage: StartupStage,
    val onboardingComplete: Boolean,
    val detailedSetupProgress: Boolean,
    val aiPath: AiPath? = null,
    val engineConnected: Boolean = false,
)

object FirstRunFlow {
    fun step(f: FirstRunFacts): FirstRunStep = when {
        f.stage == StartupStage.CHECKING -> FirstRunStep.DONE
        !f.languageChosen && (f.stage == StartupStage.SETUP_REQUIRED || !f.onboardingComplete) -> FirstRunStep.WELCOME
        f.stage == StartupStage.SETUP_REQUIRED && !f.engineChosen -> FirstRunStep.AI
        f.stage == StartupStage.SETUP_REQUIRED -> FirstRunStep.RUNTIME
        f.stage == StartupStage.INSTALLING && (f.detailedSetupProgress || !f.onboardingComplete) -> FirstRunStep.RUNTIME
        f.stage == StartupStage.ERROR && !f.onboardingComplete -> FirstRunStep.RUNTIME
        f.stage == StartupStage.MODEL_SETUP && f.aiPath == AiPath.ACCOUNT && !f.engineConnected -> FirstRunStep.CONNECT
        f.stage == StartupStage.MODEL_SETUP -> FirstRunStep.FINISHING
        else -> FirstRunStep.DONE
    }

    /**
     * Back goes to the previous screen while nothing is running: « IA » -> Bienvenue, Ubuntu (not started or stopped on an
     * error) -> « IA ». A running download is never undone by back (Android sends Outlaw to the background instead).
     */
    fun canGoBack(step: FirstRunStep, stage: StartupStage): Boolean = when (step) {
        FirstRunStep.AI -> true
        FirstRunStep.RUNTIME -> stage == StartupStage.SETUP_REQUIRED || stage == StartupStage.ERROR
        else -> false
    }
}

/**
 * The keys the « IA » screen accepts for the built-in Outlaw engine, by their documented prefix: Anthropic (sk-ant-…)
 * and OpenRouter (sk-or-…). Anything else is « not recognised » (a bare sk-… could be OpenAI or DeepSeek, which the
 * Outlaw engine does not take under one profile), so nothing ambiguous is filed in the Coffre.
 */
object FirstRunKeys {
    fun kindFor(pasted: String): ProviderKind? {
        val text = pasted.trim()
        val found = com.jarves.mh.outlaw.connect.KeyDetector.find(text).singleOrNull() ?: return null
        if (found.value != text) return null
        return when (found.kind.id) {
            "anthropic" -> ProviderKind.ANTHROPIC
            "openrouter" -> ProviderKind.LLM_ROUTER
            else -> null
        }
    }

    /** The provider's name as the person knows it (« Anthropic », « OpenRouter »), never translated. */
    fun brand(kind: ProviderKind): String = when (kind) {
        ProviderKind.ANTHROPIC -> "Anthropic"
        ProviderKind.LLM_ROUTER -> "OpenRouter"
        else -> kind.title
    }
}

internal fun firstRunFacts(s: AppUiState, aiPath: AiPath? = null, engineConnected: Boolean = false): FirstRunFacts = FirstRunFacts(
    languageChosen = s.initialLanguageSelected,
    engineChosen = s.firstRunEngineChosen,
    stage = s.startupStage,
    onboardingComplete = s.onboardingComplete,
    detailedSetupProgress = s.showDetailedSetupProgress,
    aiPath = aiPath,
    engineConnected = engineConnected,
)

internal fun firstRunStepOf(s: AppUiState, aiPath: AiPath? = null, engineConnected: Boolean = false): FirstRunStep =
    FirstRunFlow.step(firstRunFacts(s, aiPath, engineConnected))
