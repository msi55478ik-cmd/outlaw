package com.jarves.mh.ui.connect

import androidx.compose.runtime.Composable

/**
 * v22-mcp hook (root decision 4): Blender and Godot are one row each on Connecteurs — icon, name, « Installer » /
 * « Installé », no switch. Their code lives on lanes v22-bl and v22-gd; at merge each lane adds its [Entry] to
 * [entries] (its install state and its page). A branch without them lists neither row: no button without a backend.
 *
 * F2 (audit B #10): the two registrations were never done at the beta-3 merge, so the section was empty and Godot and
 * Blender could be installed from nowhere. They are registered here, each page being its section of the old « Outils »
 * page ([com.jarves.mh.ui.tools.LocalToolPage]: install card, tools switch, the Blender app's pairing), plus the built-in
 * tools (web search provider and key), which had no reachable page either. [builtin] is the only row with no install state.
 */
object LocalApps {
    class Entry(
        val id: String,
        val title: String,
        /** Read off the main thread; null while the engine's state is still being checked (F2 fix round, critic S4). */
        val installed: (android.content.Context) -> Boolean?,
        /** The app's own page (install, then its target and settings); [onBack] returns to Connecteurs. */
        val page: @Composable (onBack: () -> Unit) -> Unit,
        /** F2 fix round (critic S4): settles a state still « checking » (off the main thread; cheap when already known). */
        val refresh: suspend (android.content.Context) -> Unit = {},
    )

    /** The built-in tools' row (always there: nothing to install, so no « Installer » / « Installé »). */
    const val BUILTIN = "builtin"

    private fun installed(engine: com.jarves.mh.outlaw.engine.LocalEngine): Boolean? = when (engine.install.value) {
        com.jarves.mh.outlaw.engine.LocalEngineInstall.Checking -> null
        is com.jarves.mh.outlaw.engine.LocalEngineInstall.Installed -> true
        else -> false
    }

    /** Only a state nobody read yet is refreshed (the Blender check runs `blender --version` in PRoot: S9's guard). */
    private suspend fun settle(engine: com.jarves.mh.outlaw.engine.LocalEngine) {
        if (engine.install.value is com.jarves.mh.outlaw.engine.LocalEngineInstall.Checking) {
            try { engine.refresh() } catch (c: kotlinx.coroutines.CancellationException) { throw c } catch (_: Exception) { }
        }
    }

    @Volatile var entries: List<Entry> = listOf(
        Entry(
            "blender", "Blender",
            installed = { installed(com.jarves.mh.outlaw.tool.builtin.BlenderEngine.forApp(it)) },
            page = { back -> com.jarves.mh.ui.tools.LocalToolPage(com.jarves.mh.ui.tools.McpSection.BLENDER, back) },
            refresh = { settle(com.jarves.mh.outlaw.tool.builtin.BlenderEngine.forApp(it)) },
        ),
        Entry(
            "godot", "Godot",
            installed = { installed(com.jarves.mh.outlaw.godot.GodotEngine.forApp(it)) },
            page = { back -> com.jarves.mh.ui.tools.LocalToolPage(com.jarves.mh.ui.tools.McpSection.GODOT, back) },
            refresh = { settle(com.jarves.mh.outlaw.godot.GodotEngine.forApp(it)) },
        ),
        Entry(BUILTIN, "", installed = { true }, page = { back ->
            com.jarves.mh.ui.tools.LocalToolPage(com.jarves.mh.ui.tools.McpSection.BUILTIN, back)
        }),
    )
}
