package com.jarves.mh.outlaw.tool.fs

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.IgnoreRules
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import java.io.File

/**
 * v24 — `view_image` (Codex's tool of the same name, codex-rs/core/src/tools/handlers/view_image.rs): attach a picture of
 * the project (a screenshot, a mock-up, an icon) so the model can look at it. READ, project files only (same
 * [Workspace] rules as read_file), PNG/JPEG/WebP/GIF told apart by their bytes, at most [MAX_BYTES] so one image cannot
 * eat a 4G budget (the codecs refuse bigger ones too).
 */
class ViewImageTool(ignoreFor: (File) -> IgnoreRules = IgnoreRules::load) : FileTool(ignoreFor) {
    override val spec = ToolSpec(
        name = NAME,
        description = "Look at an image file of the project (screenshot, mock-up, icon): it is attached to your next step. " +
            "PNG, JPEG, WebP or GIF, at most 1.5 MB.",
        parametersSchema = objectSchema(listOf("path" to stringProp("Image path, relative to the project")), listOf("path")),
        access = ToolAccess.READ,
    )

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val args = Args.parse(call.argumentsJson) ?: return badArgs(NAME, "arguments are not a JSON object", EXPECTED)
        val path = args.str("path")?.takeIf { it.isNotBlank() } ?: return badArgs(NAME, "no path given", EXPECTED)
        val file = when (val r = workspace(context).resolve(path)) {
            is Workspace.Resolved.Refused -> return ToolOutcome("error: ${r.message}", "image refusée", isError = true)
            is Workspace.Resolved.Ok -> r.file
        }
        if (!file.isFile) return ToolOutcome("error: $path does not exist", "image introuvable", isError = true)
        if (file.length() > MAX_BYTES) {
            return ToolOutcome("error: $path is ${file.length() / 1024} kB, above the ${MAX_BYTES / 1024} kB limit; make a smaller copy first (for example with ImageMagick or Python PIL) and view that.", "image trop lourde", isError = true)
        }
        val kind = kindOf(file) ?: return ToolOutcome("error: $path is not a PNG, JPEG, WebP or GIF image", "pas une image", isError = true)
        return ToolOutcome("Image $path ($kind, ${file.length() / 1024} kB) is attached.", "image $path", imagePaths = listOf(file.absolutePath))
    }

    companion object {
        const val NAME = "view_image"
        const val MAX_BYTES = 1_500_000L
        private const val EXPECTED = """{"path": "screenshots/home.png"}"""

        /** The image type from the first bytes, or null. */
        fun kindOf(f: File): String? = runCatching {
            val b = com.jarves.mh.outlaw.context.OutlawMemoryFile.readHead(f, 12)
            fun at(i: Int, vararg v: Int) = b.size >= i + v.size && v.indices.all { (b[i + it].toInt() and 0xFF) == v[it] }
            when {
                at(0, 0x89, 0x50, 0x4E, 0x47) -> "png"
                at(0, 0xFF, 0xD8, 0xFF) -> "jpeg"
                at(0, 0x47, 0x49, 0x46, 0x38) -> "gif"
                at(0, 0x52, 0x49, 0x46, 0x46) && at(8, 0x57, 0x45, 0x42, 0x50) -> "webp"
                else -> null
            }
        }.getOrNull()
    }
}
