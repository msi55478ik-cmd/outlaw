package com.jarves.mh.ui

import com.jarves.mh.ui.engines.*

import com.jarves.mh.model.ActivityItem
import com.jarves.mh.model.ActivityKind
import com.jarves.mh.model.AgentKind
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.Project
import com.jarves.mh.model.ProjectChat
import com.jarves.mh.model.StopReason
import com.jarves.mh.runtime.AntigravityAuthState
import com.jarves.mh.runtime.AntigravityAuthStatus
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import org.junit.Test
import org.robolectric.annotation.Config

// Relative times are rendered minutes after class load in a long run: keep every sample mid-hour or mid-day
// ("Il y a 2 h", not "Il y a 5 min") so goldens do not flip with the clock.
private val now = System.currentTimeMillis()

/**
 * D8: the fixture language. en and ar shots get content in their own language (ar: Arabic prose, Latin code);
 * the French text stays byte-identical so the fr goldens do not move. Read per call: Robolectric may reuse one
 * class loader across the locale classes, so a top-level val would freeze the first locale.
 */
internal fun fixtureLang(): String =
    androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().resources.configuration.locales[0].language

internal fun tr(fr: String, en: String, ar: String): String = when (fixtureLang()) {
    "en" -> en
    "ar" -> ar
    else -> fr
}

internal val sampleProjects get() = listOf(
    Project(id = "p1", name = "boutique-abidjan", description = tr("Site e-commerce Next.js", "Next.js e-commerce site", "متجر إلكتروني بـ Next.js"), language = "TypeScript", updatedAtMillis = now - 2 * 3_600_000 - 10 * 60_000),
    Project(id = "p2", name = "api-paiement", description = tr("API Mobile Money (Orange, MTN, Wave)", "Mobile Money API (Orange, MTN, Wave)", "واجهة Mobile Money (Orange وMTN وWave)"), language = "Python", updatedAtMillis = now - 3 * 3_600_000),
    Project(id = "p3", name = "app-livraison", description = tr("Application Android de livraison", "Android delivery app", "تطبيق Android للتوصيل"), language = "Kotlin", updatedAtMillis = now - 2 * 86_400_000),
)

internal val sampleMessages get() = listOf(
    ChatMessage(fromUser = true, text = tr(
        "Ajoute une page panier avec le total en FCFA et un bouton Payer avec Wave.",
        "Add a cart page with the total in FCFA and a Pay with Wave button.",
        "أضف صفحة سلة تعرض المجموع بالفرنك الإفريقي FCFA مع زر الدفع عبر Wave.",
    )),
    ChatMessage(
        fromUser = false,
        text = tr(
            "J'ai créé la page panier.\n\n**Changements :**\n- `app/panier/page.tsx` : liste des articles et total\n- `lib/format.ts` : format FCFA\n\n```ts\nexport const fcfa = (n: number) =>\n  new Intl.NumberFormat('fr-CI').format(n) + ' FCFA';\n```\n\nLe bouton **Payer avec Wave** ouvre le lien de paiement.",
            "I created the cart page.\n\n**Changes:**\n- `app/panier/page.tsx`: item list and total\n- `lib/format.ts`: FCFA format\n\n```ts\nexport const fcfa = (n: number) =>\n  new Intl.NumberFormat('fr-CI').format(n) + ' FCFA';\n```\n\nThe **Pay with Wave** button opens the payment link.",
            "أنشأتُ صفحة السلة.\n\n**التغييرات:**\n- `app/panier/page.tsx`: قائمة المنتجات والمجموع\n- `lib/format.ts`: تنسيق FCFA\n\n```ts\nexport const fcfa = (n: number) =>\n  new Intl.NumberFormat('fr-CI').format(n) + ' FCFA';\n```\n\nزر **الدفع عبر Wave** يفتح رابط الدفع.",
        ),
        workItems = listOf(
            ActivityItem("Read completed", "app/page.tsx"),
            ActivityItem("Edit completed", "app/panier/page.tsx"),
            ActivityItem("Bash completed", "npm run build", isCommand = true),
        ),
        workedMillis = 48_000,
    ),
)

internal fun readyState(dark: Boolean = false) = AppUiState(
    startupStage = StartupStage.READY,
    onboardingComplete = true,
    backgroundSetupComplete = true,
    initialLanguageSelected = true,
    agentKind = AgentKind.ANTIGRAVITY,
    primaryAgentKind = AgentKind.ANTIGRAVITY,
    projects = sampleProjects,
    antigravityAuth = AntigravityAuthState(status = AntigravityAuthStatus.SIGNED_IN, accountEmail = "dev@exemple.ci"),
    antigravityModel = "gemini-3.8-flash-high", // m11: the model the sheet lists first
    antigravityModels = listOf("gemini-3.8-flash-high", "gemini-3.6-flash-high", "gemini-3.1-pro-high", "claude-sonnet-4-6"),
    installedAgentVersions = mapOf(AgentKind.ANTIGRAVITY to "1.3.4"),
    openCodeInstalled = true,
    openCodeVersion = "1.19.0",
    // Minor 14: the Settings fixture shows the theme the shot is rendered in.
    themeMode = if (dark) com.jarves.mh.ui.theme.AppThemeMode.DARK else com.jarves.mh.ui.theme.AppThemeMode.LIGHT,
)

internal fun workspaceState() = readyState().copy(
    activeProject = sampleProjects.first(),
    workspaceVisible = true,
    projectChats = listOf(ProjectChat(id = "c1", title = tr("Page panier", "Cart page", "صفحة السلة"))),
    activeChatId = "c1",
).withChat { copy(messages = sampleMessages) }

abstract class ScreenShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    // CHAIN127: fixtures sit a part-day before the wall clock; pin day groups/labels to midday (see MiddayTimeZone).
    @get:org.junit.Rule val middayClock = MiddayTimeZone()
    @Test fun projects() = shot("${prefix}_screen_projects", dark) { ProjectsScreen(state = readyState(dark)) }
    @Test fun projectsEmpty() = shot("${prefix}_screen_projects_empty", dark) { ProjectsScreen(state = readyState(dark).copy(projects = emptyList())) }
    /** DR-DSPOLISH MUST-2: the Projets root inside the REAL OutlawTopLevelShell (OBSIDIAN: no tab bar, the drawer shell). */
    @Test fun shell() = shot("${prefix}_screen_shell", dark) { RealShell(dark, startOnHermes = false) }
    /** DR-DSPOLISH MUST-2: the Hermes tab root (no project yet) inside the real shell: large title « Hermes » + tab bar. */
    @Test fun hermesTab() = shot("${prefix}_screen_hermes", dark) { RealShell(dark, startOnHermes = true) }
    @Test fun workspaceChat() = shot("${prefix}_screen_chat", dark) { WorkspaceScreen(state = workspaceState()) }
    @Test fun settings() = shot("${prefix}_screen_settings", dark) {
        SettingsScreen(
            state = readyState(dark),
            onSaveProvider = { _, _ -> },
            onDiscoverModels = { _, _ -> error("unused") },
            onValidateProvider = { _, _, _ -> error("unused") },
            onSetThemeMode = {},
            onPing = {},
            onClearTerminal = {},
            getSavedApiKey = { "" },
            getSavedApiKeys = { emptyList() },
            onAddApiKey = { _, _, _ -> emptyList() },
            onActivateApiKey = { _, _ -> emptyList() },
            onRemoveApiKey = { _, _ -> emptyList() },
        )
    }
    @Test fun agent() = shot("${prefix}_screen_agent", dark) {
        EnginesScreen(
            // Minor 14: the same model and list as the model sheet shot (3 effort steps for 3.8 Flash).
            state = readyState(dark).copy(
                antigravityModel = "gemini-3.8-flash-high",
                antigravityModels = listOf("gemini-3.8-flash-low", "gemini-3.8-flash-medium", "gemini-3.8-flash-high", "gemini-3.1-pro-low", "gemini-3.1-pro-high", "claude-sonnet-5-5", "claude-opus-5-5-thinking"),
            ),
            onSaveProvider = { _, _ -> },
            onDiscoverModels = { _, _ -> error("unused") },
            onValidateProvider = { _, _, _ -> error("unused") },
            onPing = {},
            getSavedApiKey = { "" },
            getSavedApiKeys = { emptyList() },
            onAddApiKey = { _, _, _ -> emptyList() },
            onActivateApiKey = { _, _ -> emptyList() },
            onRemoveApiKey = { _, _ -> emptyList() },
        )
    }
    @Test fun chatEmpty() = shot("${prefix}_chat_empty", dark) {
        // m11: a new chat carries the app's own "new chat" title, in the shot's language.
        val title = androidx.compose.ui.res.stringResource(com.jarves.mh.R.string.vm_new_chat)
        WorkspaceScreen(state = workspaceState().copy(projectChats = listOf(ProjectChat(id = "c1", title = title))).withChat { copy(messages = listOf(ChatMessage(fromUser = false, text = WELCOME_MESSAGE))) })
    }
    @Test fun chatRunning() = shot("${prefix}_chat_running", dark) {
        // F2 R3: the live timers read a pinned clock, so every locale's scene says 12 s however loaded the machine is.
        val now = androidx.compose.runtime.remember { System.currentTimeMillis() }
        androidx.compose.runtime.CompositionLocalProvider(LocalWallClock provides { now }) { WorkspaceScreen(
            state = workspaceState().withChat { copy(messages = sampleMessages + ChatMessage(fromUser = true, text = tr("Ajoute aussi Orange Money.", "Add Orange Money too.", "أضف Orange Money أيضًا.")), isRunning = true, liveThinking = true, liveThinkingText = tr("Le paiement Wave est déjà branché. Pour Orange Money, il faut l'API Web Payment et un webhook de confirmation…", "Wave payment is already wired. Orange Money needs the Web Payment API and a confirmation webhook…", "الدفع عبر Wave يعمل. أما Orange Money فيحتاج إلى Web Payment API وwebhook للتأكيد…"), liveProcess = listOf(ActivityItem("Read completed", "lib/paiement.ts"), ActivityItem("Running Search", "Wave", false)), taskStartedAtMillis = now - 12_000) },
        ) }
    }
    @Test fun chatPlan() = shot("${prefix}_chat_plan", dark) {
        WorkspaceScreen(
            state = workspaceState().copy(
                antigravityMode = com.jarves.mh.harness.AgyMode.PLAN,
            ).withChat { copy(messages = listOf(
                    ChatMessage(fromUser = true, text = tr("Passe le site en mode sombre.", "Switch the site to dark mode.", "حوّل الموقع إلى الوضع الداكن.")),
                    ChatMessage(
                        fromUser = false,
                        planMode = true,
                        thinking = tr("Le projet utilise Tailwind ; le plus simple est la stratégie class.", "The project uses Tailwind; the simplest is the class strategy.", "المشروع يستخدم Tailwind؛ الأبسط هو استراتيجية class."),
                        text = tr(
                            "**Plan**\n1. Activer `darkMode: 'class'` dans `tailwind.config.ts`\n2. Ajouter un bouton thème dans l'en-tête\n3. Mémoriser le choix dans `localStorage`",
                            "**Plan**\n1. Enable `darkMode: 'class'` in `tailwind.config.ts`\n2. Add a theme button to the header\n3. Remember the choice in `localStorage`",
                            "**الخطة**\n1. تفعيل `darkMode: 'class'` في `tailwind.config.ts`\n2. إضافة زر للمظهر في الترويسة\n3. حفظ الاختيار في `localStorage`",
                        ),
                    ),
                )) },
        )
    }
    @Test fun chatOffline() = shot("${prefix}_chat_offline", dark, online = false) { WorkspaceScreen(state = workspaceState()) }
    @Test fun chatError() = shot("${prefix}_chat_error", dark) {
        WorkspaceScreen(
            state = workspaceState().withChat { copy(messages = listOf(
                    ChatMessage(fromUser = true, text = tr("Lance les tests.", "Run the tests.", "شغّل الاختبارات.")),
                    ChatMessage(
                        fromUser = false,
                        text = "",
                        workItems = listOf(ActivityItem("Bash completed", "npm test", isCommand = true), ActivityItem("", "", kind = ActivityKind.STOPPED, stopReason = StopReason.TIMEOUT, raw = "Error: request timed out after 90s (stream idle)")),
                        workedMillis = 95_000,
                    ),
                )) },
        )
    }
    @Test fun chatVerify() = shot("${prefix}_chat_verify", dark) {
        WorkspaceScreen(
            state = workspaceState().withChat { copy(messages = sampleMessages + listOf(
                    ChatMessage(fromUser = false, text = "", verify = com.jarves.mh.model.VerifyResult("npm test --silent", 1, "FAIL src/panier.test.ts\n  ✕ total en FCFA (4 ms)\n    Expected: \"12 500 FCFA\"\n    Received: \"12500 FCFA\"", 9_000, 1)),
                    ChatMessage(fromUser = true, auto = true, text = "Automatic verification failed (attempt 1 of 2).", autoKind = com.jarves.mh.model.AutoKind.VERIFY_FIX, autoAttempt = 1, autoMax = 2),
                    ChatMessage(fromUser = false, text = tr("Le séparateur de milliers manquait : `Intl.NumberFormat('fr-CI')` est maintenant utilisé.", "The thousands separator was missing: `Intl.NumberFormat('fr-CI')` is used now.", "كان فاصل الآلاف ناقصًا: صار `Intl.NumberFormat('fr-CI')` مستخدمًا الآن."), workItems = listOf(ActivityItem("Edit completed", "lib/format.ts")), workedMillis = 14_000),
                    ChatMessage(fromUser = false, text = "", verify = com.jarves.mh.model.VerifyResult("npm test --silent", 0, "Tests: 12 passed", 8_000, 2)),
                )) },
        )
    }
    @Test fun modelSheetVerify() = shot("${prefix}_model_sheet_verify", dark) {
        // v2i: the agy content as it ships, inside « Moteur et modèle ».
        AgyPickerShot {
            ModelSheetContent(
                ModelSheetState(listOf("gemini-3.8-flash-high"), "gemini-3.8-flash-high", "high", com.jarves.mh.harness.AgyMode.AUTO, false, null, verifyEnabled = true, detectedVerifyCommand = "npm test --silent"),
                {}, {}, {}, {},
            )
        }
    }
    @Test fun chatInterrupted() = shot("${prefix}_chat_interrupted", dark) {
        WorkspaceScreen(state = workspaceState().withChat { copy(messages = sampleMessages + ChatMessage(fromUser = true, text = tr("Ajoute la page commande.", "Add the order page.", "أضف صفحة الطلب."))) })
    }
    @Test fun projectMemory() = shot("${prefix}_project_memory", dark) {
        ProjectMemoryContent("boutique-abidjan", "# boutique-abidjan\n- Next.js 15 + Tailwind\n- Prix en FCFA (fr-CI)\n- Lancer npm test avant de finir", {}, {})
    }
    // Lane N: chatDrawer removed with the drawer (Poste lists missions; DESIGN_DOC §6).
    @Test fun modelSheetLoading() = shot("${prefix}_model_sheet_loading", dark) {
        // v2i: the agy content as it ships, inside « Moteur et modèle ».
        AgyPickerShot {
            ModelSheetContent(ModelSheetState(emptyList(), "", "high", com.jarves.mh.harness.AgyMode.AUTO, loading = true, error = null), {}, {}, {}, {})
        }
    }
    @Test fun modelSheetSignedOut() = shot("${prefix}_model_sheet_signed_out", dark) {
        // v2i: the agy content as it ships, inside « Moteur et modèle ».
        AgyPickerShot {
            ModelSheetContent(ModelSheetState(emptyList(), "", "high", com.jarves.mh.harness.AgyMode.AUTO, loading = false, error = null, signedIn = false), {}, {}, {}, {}, onStartSignIn = {})
        }
    }
    // Lane S3: « web » opens the OpenCode sheet OVER the Fil; the Fil's text is deliberately covered by the scrim, so the
    // pixel probe (which reads every text node, covered or not) would flag it. The sheet's own text is contrast-checked
    // in S3SheetsShots (all 5 configs) and the Fil's in workspaceChat.
    @Test fun workspaceWeb() = shot("${prefix}_screen_web", dark, checkContrast = false) {
        WorkspaceScreen(state = workspaceState(), initialTab = "web")
    }
    @Test fun brand() = shot("${prefix}_brand", dark) { BrandSheet() }
    @Test fun modelSheet() = shot("${prefix}_model_sheet", dark) {
        // v2i: the agy content as it ships, inside « Moteur et modèle ».
        AgyPickerShot {
            ModelSheetContent(
                ModelSheetState(
                    models = listOf("gemini-3.8-flash-low", "gemini-3.8-flash-medium", "gemini-3.8-flash-high", "gemini-3.1-pro-low", "gemini-3.1-pro-high", "claude-sonnet-5-5", "claude-opus-5-5-thinking"),
                    selected = "gemini-3.8-flash-high",
                    effort = "high",
                    mode = com.jarves.mh.harness.AgyMode.AUTO,
                    loading = false,
                    error = null,
                ),
                {}, {}, {}, {},
            )
        }
    }
}

// Matrix: FR/EN x light/dark, 150 % text in both themes, one Arabic RTL pass.
@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ScreenShotsFrLight : ScreenShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ScreenShotsFrDark : ScreenShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class ScreenShotsEnLight : ScreenShots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class ScreenShotsEnDark : ScreenShots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class ScreenShotsFrLightLargeFont : ScreenShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class ScreenShotsFrDarkLargeFont : ScreenShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class ScreenShotsArDark : ScreenShots("ar_dark", true)

/** Brand review sheet: launcher icon (circle + squircle masks), themed monochrome icon, splash, in-app lockup. */
@androidx.compose.runtime.Composable
internal fun BrandSheet() {
    val black = androidx.compose.ui.graphics.Color(0xFF0B0B0C)
    androidx.compose.foundation.layout.Column(
        androidx.compose.ui.Modifier.padding(24.dp),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(20.dp),
    ) {
        com.jarves.mh.ui.design.OutlawLockup(markSize = 32.dp)
        androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
            listOf(androidx.compose.foundation.shape.CircleShape, androidx.compose.foundation.shape.RoundedCornerShape(28.dp)).forEach { shape ->
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(com.jarves.mh.R.drawable.ic_launcher_foreground),
                    null,
                    androidx.compose.ui.Modifier.size(96.dp).clip(shape).background(black),
                )
            }
            androidx.compose.foundation.Image(
                androidx.compose.ui.res.painterResource(com.jarves.mh.R.drawable.ic_launcher_monochrome),
                null,
                androidx.compose.ui.Modifier.size(96.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(androidx.compose.ui.graphics.Color(0xFFDCE3F5)),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color(0xFF1F3A73)),
            )
        }
        androidx.compose.foundation.layout.Row(
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            // Splash (Android 12+): brand black, the foreground centred in its 160 dp circle.
            androidx.compose.foundation.layout.Box(
                androidx.compose.ui.Modifier.size(width = 150.dp, height = 300.dp).background(black),
                contentAlignment = androidx.compose.ui.Alignment.Center,
            ) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(com.jarves.mh.R.drawable.ic_launcher_foreground),
                    null,
                    androidx.compose.ui.Modifier.size(110.dp),
                )
            }
            androidx.compose.foundation.layout.Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)) {
                com.jarves.mh.ui.design.OutlawLogo(size = 20.dp)
                com.jarves.mh.ui.design.OutlawLogo(size = 32.dp)
                com.jarves.mh.ui.design.OutlawLogo(size = 64.dp)
            }
        }
    }
}


/** The app's real top-level shell + nav host, with the real Projets and Hermes tab roots (DR-DSPOLISH MUST-2). */
@androidx.compose.runtime.Composable
internal fun RealShell(dark: Boolean, startOnHermes: Boolean) {
    val nav = androidx.navigation.compose.rememberNavController()
    val drawer = androidx.compose.runtime.remember { com.jarves.mh.ui.obsidian.ObsidianDrawerState() }
    com.jarves.mh.ui.nav.OutlawTopLevelShell(drawer, drawerContent = {}) {
        com.jarves.mh.ui.nav.OutlawNavHost(
            navController = nav,
            poste = { ProjectsScreen(state = readyState(dark)) },
            mission = {},
            agent = {},
            settings = {},
            hermes = { com.jarves.mh.ui.hermes.HermesTabEmpty(onPickProject = {}) },
        )
    }
    if (startOnHermes) {
        androidx.compose.runtime.LaunchedEffect(Unit) { nav.navigate(com.jarves.mh.ui.nav.HermesTab) } // UXV1: a page of the Agents tab
    }
}
