package com.jarves.mh.ui.webapp

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.net.Uri
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import java.io.File

/**
 * Outlaw 0.2 item 4 (« Sur l'écran d'accueil »): a pinned home-screen shortcut that opens a web app full screen in
 * Outlaw's own view ([WebAppActivity]) — straight from its files, so it works with no server running and offline.
 */
object WebAppShortcut {
    private val ID = Regex("[A-Za-z0-9-]{1,64}")

    /** The app folder for [projectId], only when it is one of Outlaw's own and holds a page; else null. */
    fun workspaceFor(context: Context, projectId: String): File? {
        if (!ID.matches(projectId)) return null
        val root = File(context.filesDir, "workspaces").canonicalFile
        val dir = File(root, projectId).canonicalFile
        if (dir.parentFile != root) return null
        return dir.takeIf { File(it, "index.html").isFile }
    }

    fun shortcutFor(context: Context, projectId: String, name: String): ShortcutInfoCompat? {
        if (workspaceFor(context, projectId) == null) return null
        val label = name.replace(Regex("\\s+"), " ").trim().ifEmpty { "App" }
        val intent = Intent(context, WebAppActivity::class.java)
            .setAction(Intent.ACTION_VIEW)
            .setData(Uri.parse("outlaw-app://$projectId"))
            .putExtra(WebAppActivity.EXTRA_PROJECT, projectId)
            .putExtra(WebAppActivity.EXTRA_TITLE, label)
        return ShortcutInfoCompat.Builder(context, "webapp-$projectId")
            .setShortLabel(label.take(25))
            .setLongLabel(label.take(60))
            .setIcon(IconCompat.createWithAdaptiveBitmap(icon(label)))
            .setIntent(intent)
            .build()
    }

    /** Asks the launcher to pin it (Android shows its own confirmation). False when the launcher cannot. */
    fun pin(context: Context, projectId: String, name: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val shortcut = shortcutFor(context, projectId, name) ?: return false
        return runCatching { ShortcutManagerCompat.requestPinShortcut(context, shortcut, null) }.getOrDefault(false)
    }

    /** An adaptive icon: the app's first letter, white on emerald (108 dp canvas, the letter inside the safe zone). */
    private fun icon(label: String): Bitmap {
        val size = 432
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(com.jarves.mh.ui.theme.Spatial.current.lightAction.toArgb())
        val letter = label.trim().firstOrNull()?.uppercase() ?: "A"
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt()
            textSize = size * 0.30f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, size / 2f, y, paint)
        return bitmap
    }
}
