package com.jarves.mh.ui

import com.jarves.mh.ui.obsidian.DrawerActions
import com.jarves.mh.ui.obsidian.DrawerPrivate
import com.jarves.mh.ui.obsidian.DrawerRoom
import com.jarves.mh.ui.obsidian.DrawerUi
import com.jarves.mh.ui.obsidian.ObsidianDrawerContent
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.RecentGroup
import com.jarves.mh.ui.poste.RowStatus
import com.jarves.mh.ui.poste.RowTone
import org.junit.Test
import org.robolectric.annotation.Config

/**
 * 0.2.5 review shots (Light + Dark + Arabic RTL): the reworked drawer (Guest 11:16 « Retravaille aussi », his 0.2.4
 * drawer at x-refs/guest-bugs-025/retravaille-1116.jpg; refs inspi/v025g/drawer-refs/). Sheet: inspi/v025g/tiroir.jpg.
 */
abstract class V025Shots(private val variant: String, private val dark: Boolean, private val tag: String = "") : ScreenshotBase() {
    private fun n(s: String) = "${variant}_v025_$tag$s"
    private fun row(id: String, title: String, age: ChatAge?, preview: String = "", tone: RowTone = RowTone.Neutral, pinned: Boolean = false) =
        PosteRow(missionId = id, projectId = "p1", title = title, status = RowStatus.Done(null, preview), tone = tone, age = age, preview = preview, pinned = pinned)

    @Test fun drawer() = shot(n("drawer"), dark, checkContrast = false) {
        ObsidianDrawerContent(
            DrawerUi(
                groups = listOf(
                    RecentGroup(null, listOf(row("m0", "Moteur physique du jeu", null, pinned = true))),
                    RecentGroup(ChatAge.TODAY, listOf(
                        row("m1", "Nouvelle conversation", ChatAge.TODAY, preview = "Salut"),
                        row("m2", "Pas de temps fixe à 60 Hz", ChatAge.TODAY, tone = RowTone.Running),
                        row("m6", "Nouvelle conversation", ChatAge.TODAY),
                    )),
                    RecentGroup(ChatAge.YESTERDAY, listOf(row("m3", "Logo de l’app en indigo", ChatAge.YESTERDAY))),
                    RecentGroup(ChatAge.WEEK, listOf(row("m4", "Tests hors ligne du panier", ChatAge.WEEK))),
                    RecentGroup(ChatAge.EARLIER, listOf(row("m5", "Résumé de la réunion produit", ChatAge.EARLIER))),
                ),
                rooms = listOf(DrawerRoom("g1", "Équipe physique", 3, unread = true), DrawerRoom("g2", "Design", 2)),
                privates = listOf(DrawerPrivate("a1", "Jules", running = true), DrawerPrivate("a2", "Astra")),
                linuxReady = true, agentCount = 5,
            ),
            DrawerActions(),
        )
    }
}

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-xhdpi")
class V025ShotsFrLight : V025Shots("fr_light", false)

@Config(sdk = [35], qualifiers = "fr-w360dp-h806dp-night-xhdpi")
class V025ShotsFrDark : V025Shots("fr_dark", true)

@Config(sdk = [35], qualifiers = "ar-ldrtl-w360dp-h806dp-night-xhdpi")
class V025ShotsArDark : V025Shots("fr_dark", true, "ar_")
