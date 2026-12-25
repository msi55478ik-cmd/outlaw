package com.jarves.mh.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.ui.theme.OutlawTheme
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane D chunk 2: code-heavy answers (M4 renderer, minors 1 and 3). Review shots (no golden):
 * a chat with a long code answer, code blocks alone (long line with the right-edge fade, Bash with
 * Run, inline code inside prose) and a code block still streaming (no closing fence yet).
 */
abstract class MarkdownCodeShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val lang get() = when {
        prefix.startsWith("ar") -> "ar"
        prefix.startsWith("en") -> "en"
        else -> "fr"
    }

    private fun prose(fr: String, en: String, ar: String) = when (lang) { "ar" -> ar; "en" -> en; else -> fr }

    private val answer get() = prose(
        fr = "Voici le ViewModel du panier. Lance `./gradlew testDebugUnitTest --tests '*Panier*'` pour vérifier.\n\n",
        en = "Here is the cart ViewModel. Run `./gradlew testDebugUnitTest --tests '*Panier*'` to check it.\n\n",
        ar = "هذا هو ViewModel الخاص بالسلة. شغّل `./gradlew testDebugUnitTest --tests '*Panier*'` للتحقق، ثم `git push --force` إذا لزم.\n\n",
    ) + "```kotlin\n" + MarkdownSamples.KOTLIN.lines().drop(8).take(16).joinToString("\n") + "\n```\n\n" + prose(
        fr = "Puis construis et pousse :",
        en = "Then build and push:",
        ar = "ثم ابنِ وادفع:",
    ) + "\n\n```bash\n" + MarkdownSamples.BASH.lines().drop(4).joinToString("\n") + "\n```"

    @Test fun codeChat() = shot("${prefix}_code_chat", dark) {
        WorkspaceScreen(
            state = workspaceState().withChat { copy(messages = listOf(
                    ChatMessage(fromUser = true, text = prose("Écris le ViewModel du panier.", "Write the cart ViewModel.", "اكتب ViewModel السلة.")),
                    ChatMessage(fromUser = false, text = answer, workedMillis = 21_000),
                )) },
        )
    }

    @Test fun codeBlocks() = shot("${prefix}_code_blocks", dark) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MarkdownText(
                markdown = "```ts\n" + MarkdownSamples.TYPESCRIPT.lines().drop(6).take(8).joinToString("\n") + "\n```\n\n" +
                    prose(
                        fr = "Le format `fcfa(12500)` donne **12 500 FCFA** ; garde `--prefer-offline` sur la 4G.",
                        en = "The format `fcfa(12500)` gives **12,500 FCFA**; keep `--prefer-offline` on 4G.",
                        ar = "الدالة `fcfa(12500)` تعطي **12 500 FCFA**؛ احتفظ بـ `--prefer-offline` على شبكة 4G.",
                    ) + "\n\n```sh\nnpm ci --no-audit --prefer-offline && npm run build\n```\n\n```elixir\nIO.puts(\"ok\")\n```",
                color = OutlawTheme.colors.textPrimary,
                onRunCode = {},
            )
        }
    }

    @Test fun codeStreaming() = shot("${prefix}_code_streaming", dark) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            MarkdownText(
                markdown = prose("Je modifie le fichier :", "Editing the file:", "أعدّل الملف:") + "\n\n```kotlin\n" +
                    MarkdownSamples.KOTLIN.lines().drop(12).take(7).joinToString("\n") + "\n        actuelles += Ligne(article.id, art",
                color = OutlawTheme.colors.textPrimary,
            )
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class MarkdownCodeShotsFrLight : MarkdownCodeShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class MarkdownCodeShotsFrDark : MarkdownCodeShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-xhdpi")
class MarkdownCodeShotsEnLight : MarkdownCodeShots("en_light", false)

@Config(sdk = [35], qualifiers = "en-w360dp-h806dp-night-xhdpi")
class MarkdownCodeShotsEnDark : MarkdownCodeShots("en_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class MarkdownCodeShotsFrLightLargeFont : MarkdownCodeShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class MarkdownCodeShotsArDark : MarkdownCodeShots("ar_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class MarkdownCodeShotsArLight : MarkdownCodeShots("ar_light", false)
