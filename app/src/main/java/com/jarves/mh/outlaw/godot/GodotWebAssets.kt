package com.jarves.mh.outlaw.godot

import java.io.File

/**
 * « Jouer »: a Godot Web export opened in Outlaw's WebView. Godot's loader fetches index.wasm and index.pck, which a
 * file:// page cannot do, so the WebView asks for https://[HOST]/… and Outlaw answers from the export folder itself —
 * nothing is served on a port, nothing leaves the phone, only files of that one folder (no subfolders, no dot files).
 */
object GodotWebAssets {
    const val HOST = "game.outlaw.invalid"
    const val START = "https://$HOST/index.html"

    /** Where the bridge writes the Web export inside an Outlaw project (critic r1 SHOULD-2: only this folder). */
    const val EXPORT_DIR = "godot/.outlaw/export/web"

    /** True for the index.html of a Godot Web export in its fixed folder (with the engine and the game pack). */
    fun isGodotExport(file: File): Boolean {
        if (file.name != "index.html") return false
        val d = file.parentFile ?: return false
        if (!d.invariantSeparatorsPath.endsWith("/$EXPORT_DIR")) return false
        return File(d, "index.pck").isFile && File(d, "index.wasm").isFile && File(d, "index.js").isFile
    }

    /** The file an intercepted URL maps to, or null (other host, folders, `..`, dot files, missing file). */
    fun resolve(dir: File, url: String): File? {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        if (u.scheme != "https" || u.host != HOST) return null
        val name = (u.rawPath ?: return null).removePrefix("/").ifEmpty { "index.html" }
        if (name.isEmpty() || '/' in name || '\\' in name || '%' in name || name.startsWith(".") || name.length > 120) return null
        val f = File(dir, name)
        if (!f.isFile || java.nio.file.Files.isSymbolicLink(f.toPath())) return null
        // R2 NIT N1: the export folders themselves (web, export, .outlaw) must not be links either.
        var d: File? = dir
        repeat(3) {
            val cur = d ?: return null
            if (java.nio.file.Files.isSymbolicLink(cur.toPath())) return null
            d = cur.parentFile
        }
        // The file itself must resolve inside the folder (a symlink to app files elsewhere is refused: critic r1 MUST-5).
        val real = runCatching { f.canonicalFile }.getOrNull() ?: return null
        val root = runCatching { dir.canonicalFile }.getOrNull() ?: return null
        return f.takeIf { real.parentFile == root && real.name == name }
    }

    fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html" -> "text/html"
        "js" -> "application/javascript"
        "wasm" -> "application/wasm"
        "pck" -> "application/octet-stream"
        "png" -> "image/png"
        "json" -> "application/json"
        "css" -> "text/css"
        else -> "application/octet-stream"
    }
}
