package com.jarves.mh.ui.poste

import com.jarves.mh.mission.FailKind
import com.jarves.mh.mission.VerifiedState
import com.jarves.mh.ui.ChatAge
import com.jarves.mh.ui.ScreenshotBase
import com.jarves.mh.ui.approval.FakeApprovalPort
import com.jarves.mh.ui.approval.TeDemandeSamples
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * Lane N: Poste's states as drawn (0.5-design/poste_*): normal, empty_first, empty_project, offline, upgrade,
 * blocked, search, parked. Review shots (build/outputs/roborazzi) until the critic signs them off as goldens.
 */
abstract class PosteShots(private val prefix: String, private val dark: Boolean) : ScreenshotBase() {
    private val boutique = ProjectChip("p1", "boutique-abidjan", 4)
    private val projects = listOf(boutique, ProjectChip("p2", "api-paiement", 2))

    private fun row(id: String, title: String, status: RowStatus, tone: RowTone, age: ChatAge? = ChatAge.TODAY, preview: String = "") =
        PosteRow(missionId = id, projectId = "p1", title = title, status = status, tone = tone, age = age, projectName = "boutique-abidjan", preview = preview)

    private val running = row("m1", "Page panier en FCFA", RowStatus.Running("Lancer les tests", 3, 5), RowTone.Running, age = null)
        .copy(elapsedMs = 72_000L)
    private val queued = listOf(row("m2", "Bouton Payer avec Wave", RowStatus.Queued(1, null, false), RowTone.Queued, age = null))
    private val recent = listOf(
        row("m3", "Corriger le build Gradle", RowStatus.Done(VerifiedState.Verified, "Build vert, 42 tests passent"), RowTone.Success),
        row("m4", "Ajouter la recherche produits", RowStatus.Done(null, "Recherche par nom et catégorie"), RowTone.Neutral, ChatAge.YESTERDAY),
        row("m5", "Migrer vers Next 16", RowStatus.Failed(FailKind.Interrupted), RowTone.Error, ChatAge.WEEK),
    )
    private val normal = PosteUiState(projects = projects, project = boutique, running = running, queued = queued, recent = recent)

    @Test fun normal() = shot("${prefix}_poste_normal", dark) { PosteScreen(normal, PosteActions(), composer = { PosteComposer("boutique-abidjan", { true }) }) }

    @Test fun emptyFirst() = shot("${prefix}_poste_empty_first", dark) {
        PosteScreen(PosteUiState(firstRun = true), PosteActions(), composer = { PosteComposer(null, { true }) })
    }

    @Test fun emptyProject() = shot("${prefix}_poste_empty_project", dark) {
        PosteScreen(PosteUiState(projects = projects, project = boutique), PosteActions(), composer = { PosteComposer("boutique-abidjan", { true }) })
    }

    @Test fun offline() = shot("${prefix}_poste_offline", dark, online = false) {
        PosteScreen(
            normal.copy(offline = true, waitingForNetwork = 2, running = null, queued = queued.map { it.copy(status = RowStatus.Queued(1, null, true)) }),
            PosteActions(),
            composer = { PosteComposer("boutique-abidjan", { true }) },
        )
    }

    @Test fun blocked() = shot("${prefix}_poste_blocked", dark) {
        PosteScreen(normal.copy(running = null, blocked = BlockedRow("m1", "p1", "Page panier en FCFA")), PosteActions())
    }

    @Test fun search() = shot("${prefix}_poste_search", dark) {
        PosteScreen(normal.copy(search = PosteSearch("panier", listOf(recent[0], running.copy(status = RowStatus.Done(null, ""), tone = RowTone.Neutral)))), PosteActions())
    }

    @Test fun parked() {
        val port = FakeApprovalPort(listOf(TeDemandeSamples.shell))
        val asks = port.asks.value
        shot("${prefix}_poste_parked", dark) { ParkedScreen(port, asks) }
    }

    @androidx.compose.runtime.Composable
    private fun ParkedScreen(port: FakeApprovalPort, asks: List<com.jarves.mh.ui.approval.TeDemandeUiState>) {
        PosteScreen(
            normal.copy(
                running = null,
                asks = listOf(PosteAsk("a1", "m1", "p1", "Page panier en FCFA", "", "")),
                queued = queued.map { it.copy(status = RowStatus.Queued(1, "Page panier en FCFA", false)) },
            ),
            PosteActions(),
            asks = asks,
            askActions = port,
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class PosteShotsFrLight : PosteShots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class PosteShotsFrDark : PosteShots("fr_dark", true)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi", fontScale = 1.5f)
class PosteShotsFrLightLargeFont : PosteShots("fr_light_font150", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi", fontScale = 1.5f)
class PosteShotsFrDarkLargeFont : PosteShots("fr_dark_font150", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-xhdpi")
class PosteShotsArLight : PosteShots("ar_light", false)
