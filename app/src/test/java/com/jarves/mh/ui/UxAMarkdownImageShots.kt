package com.jarves.mh.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.annotation.Config
import java.io.File

/**
 * UxA A3 goldens: image lines in an answer (before A3 they were raw « ![…](…) » text). No project: web + missing tiles.
 * DR-UXA MUST 6: `_uxa_images_local` shows the happy path — a real project image as a thumbnail beside an inert
 * missing tile, then a web tile with its site.
 */
abstract class UxAMarkdownImageShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun images() = shot("${prefix}_uxa_images", dark) {
        MarkdownText(
            markdown = "Voici les deux écrans :\n\n" +
                "![Écran d’accueil](https://outlaw.sites.tab.bot/shots/home.png) ![Réglages](captures/reglages.png)\n\n" +
                "Le premier est sur le web : touche-le pour l’ouvrir.",
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        )
    }

    @Test fun imagesLocal() {
        val root = tmp.newFolder("projet")
        val image = File(root, "captures/reglages.png").apply { parentFile?.mkdirs() }
        requireNotNull(javaClass.getResourceAsStream("/uxa/reglages.png")).use { input -> image.outputStream().use { input.copyTo(it) } }
        shot("${prefix}_uxa_images_local", dark) {
            CompositionLocalProvider(LocalMarkdownImageRoot provides root, LocalThumbnailDecodeContext provides Dispatchers.Unconfined) {
                MarkdownText(
                    markdown = "Voici les captures du projet :\n\n" +
                        "![Réglages](captures/reglages.png) ![Ancien écran](captures/ancien.png)\n\n" +
                        "La deuxième n’existe plus. La maquette est en ligne :\n\n" +
                        "![Maquette](https://www.outlaw.sites.tab.bot/shots/maquette.png)",
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
            }
        }
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class UxAMarkdownImageShotsFrLight : UxAMarkdownImageShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class UxAMarkdownImageShotsFrDark : UxAMarkdownImageShots("fr_dark", true)
