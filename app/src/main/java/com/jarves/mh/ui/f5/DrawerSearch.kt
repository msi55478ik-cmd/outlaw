package com.jarves.mh.ui.f5

import com.jarves.mh.ui.obsidian.DrawerFilter
import com.jarves.mh.ui.poste.PosteRow
import com.jarves.mh.ui.poste.PosteUiState

/**
 * F5 (AUDIT A P1 #33): what the drawer's search lists. [full] = the drawer's own search over every mission (running,
 * queued, older than Récent's 50; accents ignored; message bodies), null while it is not computed yet; the rows on screen
 * (running, queued, Récent) by title, preview or project name come first so the list never blinks empty while typing.
 */
object DrawerSearch {
    fun results(query: String, poste: PosteUiState, full: List<PosteRow>?): List<PosteRow> {
        val shown = listOfNotNull(poste.running) + poste.queued + poste.recent
        val quick = DrawerFilter.filter(shown, poste.projects, query)
        return (quick + full.orEmpty()).distinctBy { it.missionId }
    }
}
