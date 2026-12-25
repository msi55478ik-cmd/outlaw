package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * v22-ag (steer 12:53Z: « ship agy skills for Blender and Godot »): two skills Outlaw puts in agy's GLOBAL skill folder
 * inside its Ubuntu (`/root/.gemini/antigravity-cli/skills/<name>/SKILL.md`, docs/skills « CLI skill locations »), so
 * every Antigravity chat can type « /blender … » or « /godot … » and agy also picks them by itself when a request
 * matches the description. They drive the headless engines the Blender lane (v22-bl, BlenderEngine) and the Godot lane
 * (21fcff92) install on demand in the same Ubuntu — agy runs there too, so a plain shell command reaches them.
 *
 * Written before each agy launch ([ensure]); a file the person edited (no [MARK] line) is never overwritten.
 * NOT verified on a phone: agy loading them (no account here) and the engines' real paths once those lanes merge.
 */
object AgyBundledSkills {
    const val MARK = "<!-- outlaw-managed: edits here are replaced; remove this line to keep your own version -->"
    const val GLOBAL_DIR = ".gemini/antigravity-cli/skills"

    data class Bundled(val folder: String, val text: String) {
        /** The SKILL.md `description:` line, as agy lists it (English: it is read by the agent). */
        val description: String = text.lineSequence().map { it.trim() }.firstOrNull { it.startsWith("description:") }
            ?.removePrefix("description:")?.trim().orEmpty()
    }

    val BLENDER = Bundled(
        "blender",
        """
        ---
        name: blender
        description: Make or change 3D with the headless Blender in this Ubuntu on the person's phone (bpy scripts, small Cycles renders, .glb export for Godot). Use for 3D models, scenes, materials, renders and game assets.
        ---
        $MARK
        # Blender in Outlaw (headless, on the phone)

        Blender runs WITHOUT a screen inside Outlaw's Ubuntu (PRoot, arm64) on the person's Android phone. There is no GPU
        and little memory: keep everything small.

        1. Check it is installed: `command -v blender`. If it is missing, do NOT install it yourself (about 230 MB to download, 1.2 GB of free space needed):
           tell the person to install Blender from Outlaw (one tap, with a progress bar), then stop.
        2. Files of the project: the scene is `blender/scene.blend`; renders go to `blender/renders/`; models for Godot
           go to `asset_handoff/` as `.glb`.
        3. One Python script per run, saved under `blender/scripts/`, then:
           `timeout 600 blender -b blender/scene.blend --python-exit-code 1 --python blender/scripts/<name>.py`
           (first time, when there is no scene yet: `blender -b --factory-startup --python …` and save with
           `bpy.ops.wm.save_as_mainfile(filepath="blender/scene.blend")`). Read the output; fix and rerun on an error.
        4. Renders: Cycles on the CPU only (EEVEE and Workbench need a GPU and fail here). 480 px wide, 16 to 32
           samples, denoise on: `timeout 900 blender -b blender/scene.blend -E CYCLES -o //renders/preview_ -F PNG -f 1`.
           Then say the PNG's path so Outlaw shows it.
        5. For a phone game: low poly (decimate to under 20k triangles per model), textures at most 1024 px, apply
           modifiers before export: `bpy.ops.export_scene.gltf(filepath="asset_handoff/<name>.glb", export_format="GLB", export_apply=True)`.
        6. If Outlaw's own Blender is running for this project (a `blender … --outlaw-server` process), it holds
           `scene.blend`: work on a copy (`blender/scene_agent.blend`) and say so.
        """.trimIndent() + "\n",
    )

    val GODOT = Bundled(
        "godot",
        """
        ---
        name: godot
        description: Build or change an Android/Web game with the headless Godot 4 in this Ubuntu on the person's phone (scenes, GDScript, import .glb from Blender, export). Use for games, levels, gameplay scripts and game exports.
        ---
        $MARK
        # Godot in Outlaw (headless, on the phone)

        Godot runs WITHOUT a screen inside Outlaw's Ubuntu (PRoot, arm64) on the person's Android phone.

        1. Check it is installed: `command -v godot || command -v godot4`. If it is missing, do NOT download it yourself:
           tell the person to install Godot from Outlaw (one tap, with a progress bar), then stop.
        2. The game lives in `game/` (a `project.godot` there; create it if missing). Scenes are `.tscn`, scripts `.gd`,
           everything inside the project folder (`res://`). Models from Blender arrive in `asset_handoff/*.glb`: copy
           them into `game/assets/` and import.
        3. Import and check after every change: `timeout 300 godot --headless --path game --import` then
           `timeout 300 godot --headless --path game --quit-after 120` (runs the main scene for 120 frames; read errors).
        4. Scripted edits: write a `extends SceneTree` tool script in `game/tools/` and run
           `timeout 300 godot --headless --path game -s tools/<name>.gd`.
        5. Exports: Web is the quickest check: `godot --headless --path game --export-release "Web" ../build/web/index.html`.
           Android needs the export templates, a JDK and the Android SDK in this Ubuntu plus a keystore: check them
           first and say exactly what is missing instead of guessing.
        6. Headless Godot cannot render a screenshot here: describe the scene, or use a Web export to preview it.
        """.trimIndent() + "\n",
    )

    val ALL = listOf(BLENDER, GODOT)

    /**
     * Writes the bundled skills under [guestHome] (the guest's /root). Returns the folders written or refreshed. A file
     * without [MARK] is the person's own: left alone. Never throws for one skill (the next one is still tried).
     */
    fun ensure(guestHome: File, skills: List<Bundled> = ALL): List<String> {
        val written = ArrayList<String>()
        for (s in skills) {
            runCatching {
                val file = File(guestHome, "$GLOBAL_DIR/${s.folder}/SKILL.md")
                // The guest's Linux could plant a symlink here: never follow one (it could point at a file of the app).
                // Every level from /root down is checked (a link at .gemini or .gemini/antigravity-cli is caught too).
                if (linkOnTheWay(guestHome, file)) return@runCatching
                if (file.isFile) {
                    val current = file.readText()
                    if (MARK !in current || current == s.text) return@runCatching
                }
                file.parentFile?.mkdirs()
                val tmp = File(file.parentFile, "SKILL.md.tmp").toPath()
                Files.deleteIfExists(tmp)
                Files.write(tmp, s.text.toByteArray(), StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
                Files.move(tmp, file.toPath(), StandardCopyOption.REPLACE_EXISTING)
                written += s.folder
            }
        }
        return written
    }

    /** True when [file] or any folder between [root] (excluded) and it is a symbolic link. */
    internal fun linkOnTheWay(root: File, file: File): Boolean {
        var f: File? = file
        val stop = root.absoluteFile
        while (f != null && f.absoluteFile != stop) {
            if (Files.isSymbolicLink(f.toPath())) return true
            f = f.parentFile
        }
        return false
    }
}
