package com.jarves.mh.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.ScreenshotFrame
import com.jarves.mh.ui.theme.OutlawTheme
import com.jarves.mh.ui.theme.OutlawType
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane T component states (WORK_BREAKDOWN §3 T): comp_{buttons,chips,rows,pills,inputs,cards,badges}
 * × dark/light × 1.0/1.5×. Goldens under src/test/screenshots/ (verified with -Proborazzi.test.verify=true),
 * each through the legibility probe.
 */
abstract class ComponentShots(private val dark: Boolean) : ScreenshotBase() {
    private val theme = if (dark) "dark" else "light"

    private fun comp(name: String, scale: Float, content: @Composable () -> Unit) {
        val file = "comp_${name}_${theme}${if (scale > 1f) "_150" else ""}"
        compose.setContent {
            ScreenshotFrame(dark) {
                val d = LocalDensity.current
                CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) { content() }
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("src/test/screenshots/$file.png")
        val problems = legibilityProblems(file)
        assertTrue("$file: illegible text: $problems", problems.isEmpty())
    }

    @Composable private fun Label(text: String) =
        Text(text, style = OutlawType.labelSmall, color = OutlawTheme.colors.textSecondary)

    @Composable private fun Buttons() {
        val s = OutlawComponentSamples
        Label("BOUTONS")
        OutlawButtonPair(primary = s.approve, secondary = s.refuse)
        OutlawButton(ButtonSpec("Télécharger Linux\u00a0·\u00a0109\u00a0Mo", {}, icon = OutlawIcons.ArrowUp), Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlawButton(s.danger)
            OutlawButton(s.quiet)
        }
        OutlawButton(s.disabled, Modifier.fillMaxWidth())
        Label("ICÔNES")
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlawIconButton(OutlawIcons.Plus, "Ajouter", {}, style = IconButtonStyle.Inner)
            OutlawIconButton(OutlawIcons.Search, "Rechercher", {})
            OutlawIconButton(OutlawIcons.Terminal, "Terminal", {}, active = true)
            OutlawIconButton(OutlawIcons.ArrowUp, "Envoyer", {}, style = IconButtonStyle.Filled)
            OutlawIconButton(OutlawIcons.ArrowUp, "Envoyer", {}, style = IconButtonStyle.Filled, enabled = false)
        }
    }

    @Composable private fun Chips() {
        Label("PUCES")
        OutlawComponentSamples.chips.forEach { (label, selected) ->
            OutlawChip(label, onClick = {}, selected = selected, trailingIcon = if (selected) null else OutlawIcons.ChevronDown)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlawChip("main", onClick = {}, leadingIcon = OutlawIcons.GitBranch)
            OutlawChip("Hors ligne", enabled = false)
        }
    }

    @Composable private fun Rows() {
        val s = OutlawComponentSamples
        Label("LIGNES")
        OutlawCard(contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
            OutlawRow("Projets", leadingIcon = OutlawIcons.Folder, trailing = RowTrailing.Chevron, onClick = {})
            OutlawRow("Thème", trailing = RowTrailing.Value("Système"), onClick = {})
            // beta-4 F3 (r2 comp_rows): a row value is a short state since the copy cut (≤ 4 words, one line, CopyRulesTest);
            // the gallery fed it a sentence, drawn cut with « … ».
            OutlawRow("Valider chaque commande", value = "Prudent", trailing = s.toggleOn)
            OutlawRow("Notifications", trailing = s.toggleOff)
            OutlawRow("Effacer la clé", leadingIcon = OutlawIcons.Close, danger = true, onClick = {})
            // No « Bientôt » anywhere (7e7aebd2, nothing fake ships): a disabled row shows a real state.
            OutlawRow("Mode avancé", value = "Hors ligne", enabled = false)
        }
    }

    @Composable private fun Pills() {
        Label("PASTILLES")
        OutlawComponentSamples.pills.forEach { OutlawPill(it) }
        OutlawPill(PillState.Neutral("main", OutlawIcons.GitBranch), onClick = {})
    }

    @Composable private fun Inputs() {
        Label("CHAMPS")
        OutlawTextField("", {}, label = "Nom du projet", placeholder = "boutique")
        OutlawTextField("boutique-en-ligne", {}, label = "Dossier", supportingText = "Dans ~/projets")
        OutlawTextField("AIzaSy…", {}, label = "Clé API Gemini", isError = true, supportingText = "Cette clé est refusée par Google.", mono = true)
        OutlawTextField("", {}, label = "Branche", placeholder = "main", enabled = false)
    }

    @Composable private fun Cards() {
        val s = OutlawComponentSamples
        Label("CARTES")
        OutlawCard {
            Text("boutique", style = OutlawType.titleMedium, color = OutlawTheme.colors.textPrimary)
            Text("Dernière mission il y a 3\u00a0h", style = OutlawType.bodySmall, color = OutlawTheme.colors.textSecondary)
        }
        OutlawCard(tone = CardTone.Raised) {
            OutlawPill(PillState.Done("Terminé"))
            Text("3 fichiers modifiés, tests verts.", style = OutlawType.bodyMedium, color = OutlawTheme.colors.textPrimary)
        }
        OutlawCard(tone = CardTone.Pending) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                NeedsYouDot()
                Text("Outlaw te demande", style = OutlawType.labelMedium, color = OutlawTheme.colors.textSecondary)
            }
            Text("Lancer npm test\u00a0?", style = OutlawType.titleMedium, color = OutlawTheme.colors.textPrimary)
            Text("npm test --watch=false", style = OutlawType.code, color = OutlawTheme.colors.textPrimary)
            OutlawButtonPair(primary = s.approve, secondary = s.refuse)
        }
    }

    @Composable private fun Badges() {
        Label("BADGES")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            OutlawBadge("Recommandé")
            OutlawBadge("Bêta", tone = BadgeTone.Strong)
            OutlawBadge("3", tone = BadgeTone.Strong)
            OutlawBadge("+12", tone = BadgeTone.Success)
            OutlawBadge("\u22123", tone = BadgeTone.Danger)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            NeedsYouDot()
            Text("Attend ta validation", style = OutlawType.labelMedium, color = OutlawTheme.colors.textPrimary)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            BusyCursor()
            Text("Réfléchit", style = OutlawType.labelMedium, color = OutlawTheme.colors.textPrimary)
        }
    }

    @Test fun buttons() = comp("buttons", 1f) { Buttons() }
    @Test fun buttons150() = comp("buttons", 1.5f) { Buttons() }
    @Test fun chips() = comp("chips", 1f) { Chips() }
    @Test fun chips150() = comp("chips", 1.5f) { Chips() }
    @Test fun rows() = comp("rows", 1f) { Rows() }
    @Test fun rows150() = comp("rows", 1.5f) { Rows() }
    @Test fun pills() = comp("pills", 1f) { Pills() }
    @Test fun pills150() = comp("pills", 1.5f) { Pills() }
    @Test fun inputs() = comp("inputs", 1f) { Inputs() }
    @Test fun inputs150() = comp("inputs", 1.5f) { Inputs() }
    @Test fun cards() = comp("cards", 1f) { Cards() }
    @Test fun cards150() = comp("cards", 1.5f) { Cards() }
    @Test fun badges() = comp("badges", 1f) { Badges() }
    @Test fun badges150() = comp("badges", 1.5f) { Badges() }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class ComponentShotsLight : ComponentShots(dark = false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class ComponentShotsDark : ComponentShots(dark = true)
