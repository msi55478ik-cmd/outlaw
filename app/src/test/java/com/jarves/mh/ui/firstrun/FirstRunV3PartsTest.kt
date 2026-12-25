package com.jarves.mh.ui.firstrun

import com.jarves.mh.model.ProviderKind
import com.jarves.mh.ui.StartupStage
import com.jarves.mh.ui.theme.AppThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Onboarding V3 (Guest 2026-10-26 11:27Z): the pure parts behind the « IA » key field, the Ubuntu space line and the one splash. */
class FirstRunV3PartsTest {
    private val anthropic = "sk-ant-api03-" + "a".repeat(40)
    private val openrouter = "sk-or-v1-" + "b".repeat(40)

    @Test fun onlyAnthropicAndOpenRouterKeysAreFiledAndNamed() {
        assertEquals(ProviderKind.ANTHROPIC, FirstRunKeys.kindFor(anthropic))
        assertEquals(ProviderKind.LLM_ROUTER, FirstRunKeys.kindFor("  $openrouter\n"))
        assertEquals("Anthropic", FirstRunKeys.brand(ProviderKind.ANTHROPIC))
        assertEquals("OpenRouter", FirstRunKeys.brand(ProviderKind.LLM_ROUTER))
        // A bare sk- key could be OpenAI or DeepSeek: never filed under a guess.
        assertNull(FirstRunKeys.kindFor("sk-proj-" + "c".repeat(40)))
        assertNull(FirstRunKeys.kindFor("AIza" + "d".repeat(35)))
        // Text around the key, or two keys, is not « a key ».
        assertNull(FirstRunKeys.kindFor("ma clé $anthropic"))
        assertNull(FirstRunKeys.kindFor("$anthropic $openrouter"))
        assertNull(FirstRunKeys.kindFor(""))
        assertNull(FirstRunKeys.kindFor("sk-ant-short"))
    }

    @Test fun lowSpaceWarningOnlyWhenBelowFourTimesTheDownload() {
        val mb = 1_048_576L
        assertTrue(Onb3Space(freeBytes = 600 * mb, downloadBytes = 212 * mb).isLow())
        assertFalse(Onb3Space(freeBytes = 3_000 * mb, downloadBytes = 212 * mb).isLow())
        assertFalse(Onb3Space(freeBytes = null, downloadBytes = 212 * mb).isLow())
        assertFalse(Onb3Space(freeBytes = 10 * mb, downloadBytes = null).isLow())
    }

    @Test fun systemSplashIsHeldOnlyWhileCheckingAndNeverPastTheCap() {
        assertTrue(LaunchSplash.keepSystemSplash(StartupStage.CHECKING, 0L))
        assertTrue(LaunchSplash.keepSystemSplash(StartupStage.CHECKING, LaunchSplash.HOLD_MAX_MS - 1))
        assertFalse(LaunchSplash.keepSystemSplash(StartupStage.CHECKING, LaunchSplash.HOLD_MAX_MS))
        assertFalse(LaunchSplash.keepSystemSplash(StartupStage.READY, 0L))
        assertFalse(LaunchSplash.keepSystemSplash(StartupStage.SETUP_REQUIRED, 0L))
    }

    @Test fun splashFollowsOutlawsOwnThemeSetting() {
        assertTrue(LaunchSplash.splashTheme(AppThemeMode.DARK) != 0)
        assertTrue(LaunchSplash.splashTheme(AppThemeMode.LIGHT) != 0)
        assertTrue(LaunchSplash.splashTheme(AppThemeMode.DARK) != LaunchSplash.splashTheme(AppThemeMode.LIGHT))
        assertEquals(0, LaunchSplash.splashTheme(AppThemeMode.SYSTEM))
    }
}
