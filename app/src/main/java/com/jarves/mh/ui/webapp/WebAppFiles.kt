package com.jarves.mh.ui.webapp

import java.io.File

/**
 * Outlaw 0.2 item 4: the files a home-screen app may read — only inside its own folder (canonical paths, so neither
 * « .. » nor a link leads out of it); a folder answers with its index.html.
 */
object WebAppFiles {
    fun resolve(root: File, urlPath: String): File? {
        val base = runCatching { root.canonicalFile }.getOrNull() ?: return null
        val relative = urlPath.substringBefore('?').substringBefore('#').trimStart('/')
        var file = runCatching { File(base, relative).canonicalFile }.getOrNull() ?: return null
        if (file != base && !file.path.startsWith(base.path + File.separator)) return null
        if (file.isDirectory) file = File(file, "index.html")
        return file.takeIf { it.isFile }
    }

    fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "html", "htm" -> "text/html"
        "css" -> "text/css"
        "js", "mjs" -> "text/javascript"
        "json" -> "application/json"
        "svg" -> "image/svg+xml"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "ico" -> "image/x-icon"
        "txt" -> "text/plain"
        "woff2" -> "font/woff2"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "mp4" -> "video/mp4"
        else -> "application/octet-stream"
    }
}
