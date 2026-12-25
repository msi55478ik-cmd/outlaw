package com.jarves.mh.outlaw.tool.builtin

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import java.io.File
import org.json.JSONObject

/**
 * v2f (Guest 2026-10-25 « l’agent ne peut pas me donner d’image, de fichier et vidéos »): `send_file` hands a file of the
 * project to the person on purpose; the chat shows it under the answer as a card (image, video player, audio, or a file
 * card with Ouvrir / Partager / Enregistrer). It only names a file that already exists inside the project: nothing is
 * written, sent off the phone or run — READ access like `ask_user`, through the same gate as every tool.
 */
class SendFileTool : Tool {
    override val spec = ToolSpec(
        NAME,
        "Give the person a file from the project: it appears in the chat as a card they can open, share or save " +
            "(an image, a video, audio, a PDF, an archive, an APK…). Use it for deliverables you made. path: inside the project " +
            "(relative, or under the project's /workspace folder). caption: one short line, optional.",
        """{"type":"object","properties":{"path":{"type":"string"},"caption":{"type":"string"}},"required":["path"],"additionalProperties":false}""",
        ToolAccess.READ,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview =
        ApprovalPreview(ApprovalKind.OTHER, NAME, args(call)?.optString("path").orEmpty().take(300))

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = args(call) ?: return ToolOutcome("error: arguments must be a JSON object with a path", "$NAME : arguments invalides", isError = true)
        val path = a.optString("path").trim()
        if (path.isEmpty()) return ToolOutcome("error: path is missing", "$NAME : pas de chemin", isError = true)
        val file = resolve(context, path)
            ?: return ToolOutcome("error: $path is not a file inside the project", "$NAME : introuvable", isError = true)
        val guest = context.guestWorkspace.trimEnd('/') + "/" + file.relativeTo(context.hostWorkspace.canonicalFile).invariantSeparatorsPath
        val caption = a.optString("caption").trim().take(200)
        return ToolOutcome(
            "sent to the person: $guest (${file.length()} bytes)" + (if (caption.isNotEmpty()) " — $caption" else ""),
            file.name,
        )
    }

    private fun args(call: ToolCall): JSONObject? = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()

    companion object {
        const val NAME = "send_file"

        /** A regular file inside the project (canonical containment), from a relative path or the project's guest path. */
        fun resolve(context: ToolContext, path: String): File? = runCatching {
            val root = context.hostWorkspace.canonicalFile
            val guestRoot = context.guestWorkspace.trimEnd('/')
            val rel = when {
                path == guestRoot -> return null
                path.startsWith("$guestRoot/") -> path.removePrefix("$guestRoot/")
                path.startsWith("/") -> return null
                else -> path.removePrefix("./")
            }
            File(root, rel).canonicalFile.takeIf { it.isFile && it.toPath().startsWith(root.toPath()) }
        }.getOrNull()
    }
}
