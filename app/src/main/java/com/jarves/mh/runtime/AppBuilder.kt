package com.jarves.mh.runtime

import com.jarves.mh.model.PromptWrap

/**
 * Outlaw 0.2 item 3: the engine-only words around « Décris ton appli ». The chat shows, titles and searches only what the
 * person typed (PromptWrap); the engine also learns to build from the starter (AGENTS.md) and to start the preview.
 */
object AppBuilder {
    private val BEFORE = """
        |[Outlaw app builder] Build the app described below as a small web app in this folder, starting from the files
        |already here (index.html, style.css, app.js). Follow AGENTS.md: no packages, no CDN, everything offline, data in
        |localStorage, phone first. When the first version works, start the preview server in the background, once:
        |`${WebStarterTemplate.SERVE_COMMAND}`. Then answer in the person's language in two or three short sentences.
        |
        |The app:
        |""".trimMargin() + " "

    fun wrap(): PromptWrap = PromptWrap(BEFORE)
}
