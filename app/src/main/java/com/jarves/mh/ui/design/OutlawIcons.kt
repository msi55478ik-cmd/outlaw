// Lucide (ISC licence) outline icons as ImageVectors: round caps and joins, stroke tuned for a 20 dp icon
// (1.5 dp optical → 1.8 units in the 24-unit viewBox, tokens.json icons.stroke). Tint comes from Icon().
package com.jarves.mh.ui.design

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp
import com.jarves.mh.ui.theme.OutlawSizes

object OutlawIcons {
    private fun lucide(name: String, vararg paths: String, sizeDp: Int = 20, mirror: Boolean = false): ImageVector {
        // DRFIX8 (RV-DRFIX6 M1): a directional glyph (row chevron) flips in right-to-left layouts.
        val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f, autoMirror = mirror)
        for (p in paths) {
            b.addPath(
                pathData = addPathNodes(p),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = OutlawSizes.iconStroke(sizeDp),
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return b.build()
    }

    val ChevronRight: ImageVector by lazy { lucide("chevron-right", "m9 18 6-6-6-6", mirror = true) }
    val ChevronLeft: ImageVector by lazy { lucide("chevron-left", "m15 18-6-6 6-6", mirror = true) }
    /** 2.0.0-beta2: the agent chat's call button (« Bientôt »). Lucide « phone » (ISC). */
    val Phone: ImageVector by lazy { lucide("phone", "M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6 19.79 19.79 0 0 1-3.07-8.67A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7A2 2 0 0 1 22 16.92z") }
    /** 2.2 « pro »: the drawer's Réglages glyph (critic R1 N4: was Material's gear). Lucide « settings » (ISC), via v21-chat's scripts/lucide2compose.py. */
    val Settings: ImageVector by lazy { lucide("settings", "M9.671 4.136a2.34 2.34 0 0 1 4.659 0 2.34 2.34 0 0 0 3.319 1.915 2.34 2.34 0 0 1 2.33 4.033 2.34 2.34 0 0 0 0 3.831 2.34 2.34 0 0 1-2.33 4.033 2.34 2.34 0 0 0-3.319 1.915 2.34 2.34 0 0 1-4.659 0 2.34 2.34 0 0 0-3.32-1.915 2.34 2.34 0 0 1-2.33-4.033 2.34 2.34 0 0 0 0-3.831A2.34 2.34 0 0 1 6.35 6.051a2.34 2.34 0 0 0 3.319-1.915", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0") }
    /** B4.3: the ready-made « Rétro-ingénierie » agent's glyph. Lucide « binary » (ISC); its two rects written as paths. */
    val Binary: ImageVector by lazy { lucide("binary", "M14 16a2 2 0 0 1 4 0v2a2 2 0 0 1-4 0z", "M6 6a2 2 0 0 1 4 0v2a2 2 0 0 1-4 0z", "M6 20h4", "M14 10h4", "M6 14h2v6", "M14 4h2v6") }
    val ChevronDown: ImageVector by lazy { lucide("chevron-down", "m6 9 6 6 6-6") }
    /** 2.2 « Blender sur ce téléphone »: the neutral note glyph (lucide « info »). */
    val InfoCircle: ImageVector by lazy { lucide("info", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 16v-4", "M12 8h.01") }
    val CheckCircle: ImageVector by lazy { lucide("circle-check", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "m9 12 2 2 4-4", sizeDp = 16) }
    val Check: ImageVector by lazy { lucide("check", "M20 6 9 17l-5-5") }
    /** 0.2.0 F4: the small « vu » mark on the person's bubble once the agent took the message. Lucide « thumbs-up » (ISC). */
    val ThumbsUp: ImageVector by lazy { lucide("thumbs-up", "M7 10v12", "M15 5.88 14 10h5.83a2 2 0 0 1 1.92 2.56l-2.33 8A2 2 0 0 1 17.5 22H4a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2h2.76a2 2 0 0 0 1.79-1.11L12 2a3.13 3.13 0 0 1 3 3.88Z", sizeDp = 12) }
    /** 0.2.0 connector card + « Stockage sécurisé » sheet (Muse refs). Lucide « shield-check » (ISC). */
    val ShieldCheck: ImageVector by lazy { lucide("shield-check", "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z", "m9 12 2 2 4-4") }
    /** Lucide shield-alert (ISC): a sensitive go-ahead (design loop r12). */
    val ShieldAlert: ImageVector by lazy { lucide("shield-alert", "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z", "M12 8v4", "M12 16h.01") }
    /** 0.2.0 D3: the round « Arrêter » of the running task on the agent page. Lucide « square » (ISC). */
    val StopSquare: ImageVector by lazy { lucide("square", "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", sizeDp = 16) }
    /** UxA P3 (DA E1): « Réflexions » = a speech bubble with three dots, drawn grey by the caller (replaces the sparkles icon). */
    val ThoughtBubble: ImageVector by lazy { lucide("message-circle-more", "M7.9 20A9 9 0 1 0 4 16.1L2 22Z", "M8 12h.01", "M12 12h.01", "M16 12h.01") }
    /** UxA P3: a plain conversation bubble (chat lists). */
    val Chat: ImageVector by lazy { lucide("message-circle", "M7.9 20A9 9 0 1 0 4 16.1L2 22Z") }
    /** 2.0.0-beta2 drawer swipe actions (lucide « pin », « trash-2 »). */
    val Pin: ImageVector by lazy { lucide("pin", "M12 17v5", "M9 10.76a2 2 0 0 1-1.11 1.79l-1.78.9A2 2 0 0 0 5 15.24V16a1 1 0 0 0 1 1h12a1 1 0 0 0 1-1v-.76a2 2 0 0 0-1.11-1.79l-1.78-.9A2 2 0 0 1 15 10.76V7a1 1 0 0 1 1-1 2 2 0 0 0 0-4H8a2 2 0 0 0 0 4 1 1 0 0 1 1 1z") }
    val ChevronUpDown: ImageVector by lazy { lucide("chevrons-up-down", "m7 15 5 5 5-5", "m7 9 5-5 5 5") }
    val Droplet: ImageVector by lazy { lucide("droplet", "M12 22a7 7 0 0 0 7-7c0-2-1-3.9-3-5.5s-3.5-4-4-6.5c-.5 2.5-2 4.9-4 6.5C6 11.1 5 13 5 15a7 7 0 0 0 7 7z") }
    val Trash: ImageVector by lazy { lucide("trash-2", "M3 6h18", "M19 6v14c0 1-1 2-2 2H7c-1 0-2-1-2-2V6", "M8 6V4c0-1 1-2 2-2h4c1 0 2 1 2 2v2", "M10 11v6", "M14 11v6") }
    /** 2.2 (code critic B1 R2 M3): Lucide « archive » — Agents › Archivés and the delete dialog (nothing is erased). */
    val Archive: ImageVector by lazy { lucide("archive", "M3 3h18a1 1 0 0 1 1 1v3a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1z", "M4 8v11a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8", "M10 12h4") }
    /** 2.2.0-beta2 (critic R3 N2): a running step under reduced motion — Lucide « loader », still, never a frozen arc. */
    val Loader: ImageVector by lazy { lucide("loader", "M12 2v4", "m16.2 7.8 2.9-2.9", "M18 12h4", "m16.2 16.2 2.9 2.9", "M12 18v4", "m4.9 19.1 2.9-2.9", "M2 12h4", "m4.9 4.9 2.9 2.9") }
    /** UxA P3: neutral default for an activity with no specific icon (a small dot, not sparkles). */
    val Dot: ImageVector by lazy { lucide("circle-small", "M12 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    /** UxA P3: the Hermes agent, monochrome (tab, tools menu, empty state). */
    val Bot: ImageVector by lazy { lucide("bot", "M12 8V4H8", "M6 8h12a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2v-8a2 2 0 0 1 2-2z", "M2 14h2", "M20 14h2", "M15 13v2", "M9 13v2") }
    /** B4.4: Lucide file-code (the Markdown export) and file (the PDF export). */
    val FileCode: ImageVector by lazy { lucide("file-code", "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4", "M10 12.5 8 15l2 2.5", "m14 12.5 2 2.5-2 2.5") }
    val File: ImageVector by lazy { lucide("file", "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4") }
    /** B4.4 D: Lucide circle-dot, the step in progress. */
    val CircleDot: ImageVector by lazy { lucide("circle-dot", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2z") }
    /** beta2 « @ » list: a project file (outlined, lucide file-text). */
    val FileText: ImageVector by lazy { lucide("file-text", "M15 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V7Z", "M14 2v4a2 2 0 0 0 2 2h4", "M10 9H8", "M16 13H8", "M16 17H8") }
    /** beta2 header pill « Build APK » (outlined, lucide hammer; no emoji). */
    val Hammer: ImageVector by lazy {
        lucide("hammer", "m15 12-8.373 8.373a1 1 0 1 1-3-3L12 9", "m18 15 4-4",
            "m21.5 11.5-1.914-1.914A2 2 0 0 1 19 8.172V7l-2.26-2.26a6 6 0 0 0-4.202-1.756L9 2.96l.92.82A6.18 6.18 0 0 1 12 8.4V10l2 2h1.172a2 2 0 0 1 1.414.586L18.5 14.5")
    }
    /** beta3 MCP smart pill: an outlined plug (lucide), never an emoji. */
    val Plug: ImageVector by lazy { lucide("plug", "M12 22v-5", "M9 8V2", "M15 8V2", "M18 8v5a4 4 0 0 1-4 4h-4a4 4 0 0 1-4-4V8Z") }
    /** beta3 Outlaw Studio (MCP server outlaw_config): an outlined palette (lucide). */
    val Palette: ImageVector by lazy {
        lucide("palette", "M12 22a1 1 0 0 1 0-20a10 9 0 0 1 10 9a5 5 0 0 1-5 5h-2.25a1.75 1.75 0 0 0-1.4 2.8l.3.4a1.75 1.75 0 0 1-1.4 2.8z",
            "M13.5 6a.5.5 0 1 0 0 1a.5.5 0 1 0 0-1z", "M17.5 10a.5.5 0 1 0 0 1a.5.5 0 1 0 0-1z", "M6.5 12a.5.5 0 1 0 0 1a.5.5 0 1 0 0-1z", "M8.5 7a.5.5 0 1 0 0 1a.5.5 0 1 0 0-1z")
    }
    /** beta3 Studio pending card « tester sur le banc »: an outlined conical flask (lucide). */
    val Flask: ImageVector by lazy {
        lucide("flask-conical", "M14 2v6a2 2 0 0 0 .245.96l5.51 10.08A2 2 0 0 1 18 22H6a2 2 0 0 1-1.755-2.96l5.51-10.08A2 2 0 0 0 10 8V2", "M6.453 15h11.094", "M8.5 2h7")
    }
    val Plus: ImageVector by lazy { lucide("plus", "M5 12h14", "M12 5v14") }
    val Menu: ImageVector by lazy { lucide("menu", "M4 6h16", "M4 12h16", "M4 18h16") }
    val Close: ImageVector by lazy { lucide("x", "M18 6 6 18", "m6 6 12 12") }
    val AlertTriangle: ImageVector by lazy {
        lucide("triangle-alert", "m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3", "M12 9v4", "M12 17h.01")
    }
    val Search: ImageVector by lazy { lucide("search", "M11 3a8 8 0 1 0 0 16a8 8 0 1 0 0-16z", "m21 21-4.3-4.3") }
    val ArrowUp: ImageVector by lazy { lucide("arrow-up", "m5 12 7-7 7 7", "M12 19V5") }
    val Terminal: ImageVector by lazy { lucide("square-terminal", "m7 11 2-2-2-2", "M11 13h4", "M5 3h14a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z") }
    val Folder: ImageVector by lazy {
        lucide("folder", "M20 20a2 2 0 0 0 2-2V8a2 2 0 0 0-2-2h-7.9a2 2 0 0 1-1.69-.9L9.6 3.9A2 2 0 0 0 7.93 3H4a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2Z")
    }
    val GitBranch: ImageVector by lazy { lucide("git-branch", "M6 3v12", "M18 9a3 3 0 1 0 0-6a3 3 0 0 0 0 6z", "M6 21a3 3 0 1 0 0-6a3 3 0 0 0 0 6z", "M15 6a9 9 0 0 0-9 9") }

    // DRFIX8 (DR-DRFIX6 M1): the Material « Outlined » glyphs that render solid or heavy (leaf, gauge, bars, server, compass,
    // bug, pencil, download/upload arrows, refresh, globe, mic) are drawn from this one Lucide set, one stroke width.
    val Leaf: ImageVector by lazy { lucide("leaf", "M11 20A7 7 0 0 1 9.8 6.1C15.5 5 17 4.48 19 2c1 2 2 4.18 2 8 0 5.5-4.78 10-10 10Z", "M2 21c0-3 1.85-5.36 5.08-6C9.5 14.52 12 13 13 12") }
    val Gauge: ImageVector by lazy { lucide("gauge", "m12 14 4-4", "M3.34 19a10 10 0 1 1 17.32 0") }
    val ChartColumn: ImageVector by lazy { lucide("chart-column", "M3 3v16a2 2 0 0 0 2 2h16", "M18 17V9", "M13 17V5", "M8 17v-3") }
    val Server: ImageVector by lazy {
        lucide("server", "M4 2h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M4 14h16a2 2 0 0 1 2 2v4a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2v-4a2 2 0 0 1 2-2z", "M6 6h.01", "M6 18h.01")
    }
    // 2.2 (agents, Guest 2026-10-26): the agent's computer, the profile button, Pause, « Scanner et créer ».
    val Monitor: ImageVector by lazy {
        lucide("monitor", "M4 3h16a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M8 21h8", "M12 17v4")
    }
    val User: ImageVector by lazy {
        lucide("user", "M19 21v-2a4 4 0 0 0-4-4H9a4 4 0 0 0-4 4v2", "M12 3a4 4 0 1 0 0 8a4 4 0 1 0 0-8z")
    }
    val Pause: ImageVector by lazy {
        lucide("pause", "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1h-2a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z", "M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1-1 1H7a1 1 0 0 1-1-1V5a1 1 0 0 1 1-1z")
    }
    val ScanLine: ImageVector by lazy {
        lucide("scan-line", "M3 7V5a2 2 0 0 1 2-2h2", "M17 3h2a2 2 0 0 1 2 2v2", "M21 17v2a2 2 0 0 1-2 2h-2", "M7 21H5a2 2 0 0 1-2-2v-2", "M7 12h10")
    }
    val Compass: ImageVector by lazy {
        lucide("compass", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "m16.24 7.76-1.804 5.411a2 2 0 0 1-1.265 1.265L7.76 16.24l1.804-5.411a2 2 0 0 1 1.265-1.265z")
    }
    val Bug: ImageVector by lazy {
        lucide(
            "bug", "m8 2 1.88 1.88", "M14.12 3.88 16 2", "M9 7.13v-1a3.003 3.003 0 1 1 6 0v1",
            "M12 20c-3.3 0-6-2.7-6-6v-3a4 4 0 0 1 4-4h4a4 4 0 0 1 4 4v3c0 3.3-2.7 6-6 6", "M12 20v-9", "M6.53 9C4.6 8.8 3 7.1 3 5",
            "M6 13H2", "M3 21c0-2.1 1.7-3.9 3.8-4", "M20.97 5c0 2.1-1.6 3.8-3.5 4", "M22 13h-4", "M17.2 17c2.1.1 3.8 1.9 3.8 4",
        )
    }
    val Pencil: ImageVector by lazy {
        lucide("pencil", "M21.174 6.812a1 1 0 0 0-3.986-3.987L3.842 16.174a2 2 0 0 0-.5.83l-1.321 4.352a.5.5 0 0 0 .623.622l4.353-1.32a2 2 0 0 0 .83-.497z", "m15 5 4 4")
    }
    val Download: ImageVector by lazy { lucide("download", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m7 10 5 5 5-5", "M12 15V3") }
    val Upload: ImageVector by lazy { lucide("upload", "M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4", "m17 8-5-5-5 5", "M12 3v12") }
    val RefreshCw: ImageVector by lazy {
        lucide("refresh-cw", "M3 12a9 9 0 0 1 9-9 9.75 9.75 0 0 1 6.74 2.74L21 8", "M21 3v5h-5", "M21 12a9 9 0 0 1-9 9 9.75 9.75 0 0 1-6.74-2.74L3 16", "M8 16H3v5")
    }
    /** 0.2.2 B3 (Ordinateur): processes, and the live screen's « Plein écran » corner (Lucide activity, maximize-2). */
    val Activity: ImageVector by lazy { lucide("activity", "M22 12h-2.48a2 2 0 0 0-1.93 1.46l-2.35 8.36a.25.25 0 0 1-.48 0L9.24 2.18a.25.25 0 0 0-.48 0l-2.35 8.36A2 2 0 0 1 4.49 12H2") }
    val Maximize: ImageVector by lazy { lucide("maximize-2", "M15 3h6v6", "M9 21H3v-6", "M21 3l-7 7", "M3 21l7-7") }
    /** Lucide hand: « give the hand back » on the take-over bar (Hark video 2). */
    val Hand: ImageVector by lazy { lucide("hand", "M18 11V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2", "M14 10V4a2 2 0 0 0-2-2a2 2 0 0 0-2 2v2", "M10 10.5V6a2 2 0 0 0-2-2a2 2 0 0 0-2 2v8", "M18 8a2 2 0 1 1 4 0v6a8 8 0 0 1-8 8h-2c-2.8 0-4.5-.86-5.99-2.34l-3.6-3.6a2 2 0 0 1 2.83-2.82L7 15") }
    val Globe: ImageVector by lazy { lucide("globe", "M12 2a10 10 0 1 0 0 20a10 10 0 1 0 0-20z", "M12 2a14.5 14.5 0 0 0 0 20 14.5 14.5 0 0 0 0-20", "M2 12h20") }
    // 0.2.0 R1: the call's « onde » and hang-up.
    val AudioLines: ImageVector by lazy { lucide("audio-lines", "M2 10v3", "M6 6v11", "M10 3v18", "M14 8v7", "M18 5v13", "M22 10v3") }
    val PhoneOff: ImageVector by lazy {
        lucide(
            "phone-off",
            "M10.68 13.31a16 16 0 0 0 3.41 2.6l1.27-1.27a2 2 0 0 1 2.11-.45 12.84 12.84 0 0 0 2.81.7 2 2 0 0 1 1.72 2v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.42 19.42 0 0 1-3.33-2.67m-2.67-3.34a19.79 19.79 0 0 1-3.07-8.63A2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72 12.84 12.84 0 0 0 .7 2.81 2 2 0 0 1-.45 2.11L8.09 9.91",
            "M22 2 2 22",
        )
    }
    val Mic: ImageVector by lazy { lucide("mic", "M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z", "M19 10v2a7 7 0 0 1-14 0v-2", "M12 19v3") }
    val ChevronUp: ImageVector by lazy { lucide("chevron-up", "m18 15-6-6-6 6") }
    /** DRFIX10 (DR-DRFIX8 SHOULD 1): the most-seen controls (chat actions, composer, file viewer, mic) in one stroke. */
    /** 0.1.1 H: « Répondre » (swipe / long-press reply). */
    val Reply: ImageVector by lazy { lucide("reply", "M9 17 4 12l5-5", "M20 18v-2a4 4 0 0 0-4-4H4") }
    val Copy: ImageVector by lazy { lucide("copy", "M10 8h10a2 2 0 0 1 2 2v10a2 2 0 0 1-2 2H10a2 2 0 0 1-2-2V10a2 2 0 0 1 2-2z", "M4 16c-1.1 0-2-.9-2-2V4c0-1.1.9-2 2-2h10c1.1 0 2 .9 2 2") }
    val History: ImageVector by lazy { lucide("history", "M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8", "M3 3v5h5", "M12 7v5l4 2") }
    val Save: ImageVector by lazy {
        lucide("save", "M15.2 3a2 2 0 0 1 1.4.6l3.8 3.8a2 2 0 0 1 .6 1.4V19a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2z", "M17 21v-7a1 1 0 0 0-1-1H8a1 1 0 0 0-1 1v7", "M7 3v4a1 1 0 0 0 1 1h7")
    }
    val Camera: ImageVector by lazy { lucide("camera", "M14.5 4h-5L7 7H4a2 2 0 0 0-2 2v9a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2V9a2 2 0 0 0-2-2h-3l-2.5-3z", "M12 10a3 3 0 1 0 0 6a3 3 0 1 0 0-6z") }
    val Paperclip: ImageVector by lazy {
        lucide("paperclip", "m21.44 11.05-9.19 9.19a6 6 0 0 1-8.49-8.49l8.57-8.57A4 4 0 1 1 18 8.84l-8.59 8.57a2 2 0 0 1-2.83-2.83l8.49-8.48")
    }
    val MicOff: ImageVector by lazy {
        lucide("mic-off", "m2 2 20 20", "M18.89 13.23A7.12 7.12 0 0 0 19 12v-2", "M5 10v2a7 7 0 0 0 12 5", "M15 9.34V5a3 3 0 0 0-5.68-1.33", "M9 9v3a3 3 0 0 0 5.12 2.12", "M12 19v3")
    }
    /**
     * DRFIX12 (DR-DRFIX10 SHOULD 1): THE stop glyph, shared by the dictation stop (ComposerVoice) and the reply stop
     * (ChatScreen send button). A filled rounded square: drawn as a stroke it read as an empty checkbox. It is the ONE
     * filled media glyph allowed in this stroke set ([FILLED_MEDIA]); every other glyph stays a stroke.
     */
    val Stop: ImageVector by lazy {
        ImageVector.Builder(name = "stop-filled", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
            .addPath(pathData = addPathNodes("M8 6h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z"), fill = SolidColor(Color.Black))
            .build()
    }

    /** ChatGPT iOS « nouvelle discussion »: the square and pencil (lucide square-pen). */
    val NewChat: ImageVector by lazy {
        lucide("square-pen", "M12 3H5a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2v-7", "M18.375 2.625a1 1 0 0 1 3 3l-9.013 9.014a2 2 0 0 1-.853.505l-2.873.84a.5.5 0 0 1-.62-.62l.84-2.873a2 2 0 0 1 .506-.852z")
    }
    /** « ⋯ » more options (lucide ellipsis). */
    val MoreHorizontal: ImageVector by lazy {
        lucide("ellipsis", "M12 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2z", "M19 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2z", "M5 11a1 1 0 1 0 0 2a1 1 0 1 0 0-2z")
    }
    /** Outlaw Studio (lucide wand): the self-improvement workshop, never the sparkles glyph. */
    val Wand: ImageVector by lazy {
        lucide("wand", "M15 4V2", "M15 16v-2", "M8 9h2", "M20 9h2", "M17.8 11.8 19 13", "M15 9h.01", "M17.8 6.2 19 5", "m3 21 9-9", "M12.2 6.2 11 5")
    }
    /** Theme glyphs (lucide sun / moon). */
    val Sun: ImageVector by lazy {
        lucide("sun", "M12 8a4 4 0 1 0 0 8a4 4 0 1 0 0-8z", "M12 2v2", "M12 20v2", "m4.93 4.93 1.41 1.41", "m17.66 17.66 1.41 1.41", "M2 12h2", "M20 12h2", "m6.34 17.66-1.41 1.41", "m19.07 4.93-1.41 1.41")
    }
    val Moon: ImageVector by lazy { lucide("moon", "M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z") }
    /** Language (lucide languages) — stroke, never the solid Material glyph. */
    val Languages: ImageVector by lazy {
        lucide("languages", "m5 8 6 6", "m4 14 6-6 2-3", "M2 5h12", "M7 2h1", "m22 22-5-10-5 10", "M14 18h6")
    }
    /** Zap (lucide) — the « Auto » mode glyph, stroke. */
    val Zap: ImageVector by lazy {
        lucide("zap", "M4 14a1 1 0 0 1-.78-1.63l9.9-10.2a.5.5 0 0 1 .86.46l-1.92 6.02A1 1 0 0 0 13 10h7a1 1 0 0 1 .78 1.63l-9.9 10.2a.5.5 0 0 1-.86-.46l1.92-6.02A1 1 0 0 0 11 14z")
    }

    /** Shield (lucide) — a permission the person grants (inline approval), stroke. */
    val Shield: ImageVector by lazy {
        lucide("shield", "M20 13c0 5-3.5 7.5-7.66 8.95a1 1 0 0 1-.67-.01C7.5 20.5 4 18 4 13V6a1 1 0 0 1 1-1c2 0 4.5-1.2 6.24-2.72a1.17 1.17 0 0 1 1.52 0C14.51 3.81 17 5 19 5a1 1 0 0 1 1 1z")
    }

    // 2.0 (Guest 2026-10-25): the Agents feature, the home suggestion cards and the action cards (lucide, ISC).
    val Users: ImageVector by lazy {
        lucide("users", "M16 21v-2a4 4 0 0 0-4-4H6a4 4 0 0 0-4 4v2", "M5 7a4 4 0 1 0 8 0a4 4 0 1 0-8 0", "M22 21v-2a4 4 0 0 0-3-3.87", "M16 3.13a4 4 0 0 1 0 7.75")
    }
    /** 0.2.3: the team graph (Lucide « network »). */
    val Network: ImageVector by lazy {
        lucide("network", "M17 16h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z", "M3 16h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1H3a1 1 0 0 1-1-1v-4a1 1 0 0 1 1-1z", "M10 2h4a1 1 0 0 1 1 1v4a1 1 0 0 1-1 1h-4a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z", "M5 16v-3a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1v3", "M12 12V8")
    }
    val ListChecks: ImageVector by lazy { lucide("list-checks", "m3 17 2 2 4-4", "m3 7 2 2 4-4", "M13 6h8", "M13 12h8", "M13 18h8") }
    val CirclePlus: ImageVector by lazy { lucide("circle-plus", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0", "M8 12h8", "M12 8v8") }
    /** B4.4 gap #10: « Partager » a conversation (Lucide share-2). */
    val Share: ImageVector by lazy {
        lucide(
            "share-2", "M18 2a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M6 9a3 3 0 1 0 0 6a3 3 0 1 0 0-6z", "M18 16a3 3 0 1 0 0 6a3 3 0 1 0 0-6z",
            "m8.59 13.51 6.83 3.98", "m15.41 6.51-6.82 3.98",
        )
    }
    val Send: ImageVector by lazy { lucide("send", "M22 2 11 13", "M22 2 15 22 11 13 2 9z") }
    val Mail: ImageVector by lazy { lucide("mail", "M4 4h16a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V6a2 2 0 0 1 2-2z", "m22 6-10 7L2 6") }
    /** 0.2.0 W1–W3: shopping (Lucide « shopping-bag », « truck », « star »). */
    val ShoppingBag: ImageVector by lazy { lucide("shopping-bag", "M6 2 3 6v14a2 2 0 0 0 2 2h14a2 2 0 0 0 2-2V6l-3-4Z", "M3 6h18", "M16 10a4 4 0 0 1-8 0") }
    val Truck: ImageVector by lazy { lucide("truck", "M14 18V6a2 2 0 0 0-2-2H4a2 2 0 0 0-2 2v11a1 1 0 0 0 1 1h2", "M15 18H9", "M19 18h2a1 1 0 0 0 1-1v-3.65a1 1 0 0 0-.22-.624l-3.48-4.35A1 1 0 0 0 17.52 8H14", "M5 18a2 2 0 1 0 4 0a2 2 0 1 0-4 0", "M15 18a2 2 0 1 0 4 0a2 2 0 1 0-4 0") }
    val Star: ImageVector by lazy { lucide("star", "M11.525 2.295a.53.53 0 0 1 .95 0l2.31 4.679a2.123 2.123 0 0 0 1.595 1.16l5.166.756a.53.53 0 0 1 .294.904l-3.736 3.638a2.123 2.123 0 0 0-.611 1.878l.882 5.14a.53.53 0 0 1-.771.56l-4.618-2.428a2.122 2.122 0 0 0-1.973 0L6.396 21.01a.53.53 0 0 1-.77-.56l.881-5.139a2.122 2.122 0 0 0-.611-1.879L2.16 9.795a.53.53 0 0 1 .294-.906l5.165-.755a2.122 2.122 0 0 0 1.597-1.16z") }
    /** 0.2.0 AD4: a link in the Bibliothèque (Lucide « link »). */
    val Link: ImageVector by lazy { lucide("link", "M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71", "M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71") }
    /** 0.2.0 T1: a goal (Lucide « target »). */
    val Target: ImageVector by lazy { lucide("target", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0", "M6 12a6 6 0 1 0 12 0a6 6 0 1 0-12 0", "M10 12a2 2 0 1 0 4 0a2 2 0 1 0-4 0") }
    val Clock: ImageVector by lazy { lucide("clock", "M2 12a10 10 0 1 0 20 0a10 10 0 1 0-20 0", "M12 6v6l4 2") }
    val Brain: ImageVector by lazy {
        lucide("brain", "M12 5a3 3 0 1 0-5.997.125 4 4 0 0 0-2.526 5.77 4 4 0 0 0 .556 6.588A4 4 0 1 0 12 18Z", "M12 5a3 3 0 1 1 5.997.125 4 4 0 0 1 2.526 5.77 4 4 0 0 1-.556 6.588A4 4 0 1 1 12 18Z", "M12 5v13")
    }
    /** v21 (v2j design S3): the interruption card's glyphs in the app's Lucide family (was Material WifiOff/PlayArrow/Key). */
    val WifiOff: ImageVector by lazy {
        lucide(
            "wifi-off", "M12 20h.01", "M8.5 16.429a5 5 0 0 1 7 0", "M5 12.859a10 10 0 0 1 5.17-2.69", "M19 12.859a10 10 0 0 0-2.007-1.523",
            "M2 8.82a15 15 0 0 1 4.177-2.643", "M22 8.82a15 15 0 0 0-11.288-3.764", "m2 2 20 20",
        )
    }
    val Play: ImageVector by lazy { lucide("play", "M6 3l14 9-14 9z") }
    val Key: ImageVector by lazy { lucide("key", "m15.5 7.5 2.3 2.3a1 1 0 0 0 1.4 0l2.1-2.1a1 1 0 0 0 0-1.4L19 4", "m21 2-9.6 9.6", "M2 15.5a5.5 5.5 0 1 0 11 0a5.5 5.5 0 1 0-11 0") }
    // 0.2.2: the secure-key card's lock badge and lock line (Lucide « lock »).
    // OUTLAW 0.2.2 builder #6 (Réglages rows, Hark video 2): Lucide puzzle, wallet, bell, code.
    val Puzzle: ImageVector by lazy { lucide("puzzle", "M15.39 4.39a1 1 0 0 0 1.68-.474 2.5 2.5 0 1 1 3.014 3.015 1 1 0 0 0-.474 1.68l1.683 1.682a2.414 2.414 0 0 1 0 3.414L19.61 15.39a1 1 0 0 1-1.68-.474 2.5 2.5 0 1 0-3.014 3.015 1 1 0 0 1 .474 1.68l-1.683 1.682a2.414 2.414 0 0 1-3.414 0L8.61 19.61a1 1 0 0 0-1.68.474 2.5 2.5 0 1 1-3.014-3.015 1 1 0 0 0 .474-1.68l-1.683-1.682a2.414 2.414 0 0 1 0-3.414L4.39 8.61a1 1 0 0 1 1.68.474 2.5 2.5 0 1 0 3.014-3.015 1 1 0 0 1-.474-1.68l1.683-1.682a2.414 2.414 0 0 1 3.414 0z") }
    val Wallet: ImageVector by lazy { lucide("wallet", "M19 7V4a1 1 0 0 0-1-1H5a2 2 0 0 0 0 4h15a1 1 0 0 1 1 1v4h-3a2 2 0 0 0 0 4h3a1 1 0 0 0 1-1v-2a1 1 0 0 0-1-1", "M3 5v14a2 2 0 0 0 2 2h15a1 1 0 0 0 1-1v-4") }
    val Bell: ImageVector by lazy { lucide("bell", "M10.268 21a2 2 0 0 0 3.464 0", "M3.262 15.326A1 1 0 0 0 4 17h16a1 1 0 0 0 .74-1.673C19.41 13.956 18 12.499 18 8A6 6 0 0 0 6 8c0 4.499-1.411 5.956-2.738 7.326") }
    val Code: ImageVector by lazy { lucide("code", "m16 18 6-6-6-6", "m8 6-6 6 6 6") }
    val Lock: ImageVector by lazy { lucide("lock", "M5 11h14a2 2 0 0 1 2 2v7a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a2 2 0 0 1 2-2z", "M7 11V7a5 5 0 0 1 10 0v4") }
    val Eye: ImageVector by lazy { lucide("eye", "M2.062 12.348a1 1 0 0 1 0-.696 10.75 10.75 0 0 1 19.876 0 1 1 0 0 1 0 .696 10.75 10.75 0 0 1-19.876 0", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0-6 0") }
    // Onboarding V3 round 2 (key field show/hide, « Coller », links that open the browser).
    val EyeOff: ImageVector by lazy { lucide("eye-off", "M10.733 5.076a10.744 10.744 0 0 1 11.205 6.575 1 1 0 0 1 0 .696 10.747 10.747 0 0 1-1.444 2.49", "M14.084 14.158a3 3 0 0 1-4.242-4.242", "M17.479 17.499a10.75 10.75 0 0 1-15.417-5.151 1 1 0 0 1 0-.696 10.75 10.75 0 0 1 4.446-5.143", "m2 2 20 20") }
    val ClipboardPaste: ImageVector by lazy { lucide("clipboard-paste", "M9 2h6a1 1 0 0 1 1 1v2a1 1 0 0 1-1 1H9a1 1 0 0 1-1-1V3a1 1 0 0 1 1-1z", "M8 4H6a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h12a2 2 0 0 0 1.793-1.113", "M16 4h2a2 2 0 0 1 2 2v1.344", "M11 14h10", "m17 18 4-4-4-4") }
    val ExternalLink: ImageVector by lazy { lucide("external-link", "M15 3h6v6", "M10 14 21 3", "M18 13v6a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h6") }

    /** The names of the filled media glyphs allowed in this stroke set: exactly the stop. */
    val FILLED_MEDIA: Set<String> = setOf("stop-filled")
}
