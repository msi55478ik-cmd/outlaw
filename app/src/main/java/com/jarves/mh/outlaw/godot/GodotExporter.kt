package com.jarves.mh.outlaw.godot

import com.jarves.mh.outlaw.tool.ToolContext
import java.io.File
import org.json.JSONObject

/** Where a game is exported (Guest 12:05Z « il doit faire des jeux Android »). */
enum class GodotPlatform(val wire: String) { WEB("web"), ANDROID("android") }

/** One export's result, said to the model and the chat. [file] is on the Android side (host path). */
sealed interface GodotExportResult {
    data class Done(val file: File, val bytes: Long, val signedBy: String?, val seconds: Double, val warnings: List<String>) : GodotExportResult
    data class Unavailable(val content: String, val summary: String) : GodotExportResult
    data class Failed(val content: String, val summary: String) : GodotExportResult
    /** The project holds flagged code: the export (which runs the editor) waits for the person's yes. */
    data class NeedsApproval(val kinds: List<String>, val message: String) : GodotExportResult
}

/**
 * The export step behind an interface so it can run here (Godot in Outlaw's Linux: ~800 MB RAM for ~15 s measured
 * for Android) or remotely (a cloud Linux workspace, lane v22-ag) for heavy projects.
 */
interface GodotExporter {
    val id: String
    /** [approvedId]: the approval id of the flagged-code card the person said yes to (r3 MUST 3), else null. */
    suspend fun export(platform: GodotPlatform, context: ToolContext, debug: Boolean, approvedId: String? = null): GodotExportResult
}

/** On the phone: template on demand ([GodotTarget.ensureTemplate]), `export` on the bridge, APK signed in the app. */
class LocalGodotExporter(
    internal val target: GodotTarget,
    private val signer: GameApkSigner?,
) : GodotExporter {
    override val id = "local"

    override suspend fun export(platform: GodotPlatform, context: ToolContext, debug: Boolean, approvedId: String?): GodotExportResult {
        val t = GodotTexts.current
        val tpl = if (platform == GodotPlatform.WEB) GodotDist.Template.WEB else GodotDist.Template.ANDROID
        target.ensureTemplate(tpl).exceptionOrNull()?.let { e ->
            val msg = e.message.orEmpty()
            return if (msg.startsWith("no_space")) GodotExportResult.Unavailable(
                "error: not enough free space for Godot's ${platform.wire} export template (${tpl.bytes / 1_000_000} MB). Tell the person.",
                t.fmt(t.exportNoSpace, (tpl.bytes / 1_000_000).toString()),
            ) else GodotExportResult.Failed(
                "error: the ${platform.wire} export template could not be downloaded ($msg). Retry later once.",
                t.exportTemplateFailed,
            )
        }
        val c = when (val r = target.connect(context)) {
            is GodotConnect.Unavailable -> return GodotExportResult.Unavailable(r.content, r.summary)
            // R5: flagged or unreadable autoloads hold Godot back; the yes on the export card's autoload card lifts a flagged one (R6).
            is GodotConnect.AutoloadsNeedApproval -> GodotTools.autoloadOutcome(r.verdict).let { return GodotExportResult.Unavailable(it.content, it.summary) }
            is GodotConnect.Ready -> r.client
        }
        val params = JSONObject().put("platform", platform.wire).put("wait", true).put("debug", debug).put("signed", false)
        if (approvedId != null) params.put("approved_id", approvedId)
        val reply = c.callIo("export", params, EXPORT_TIMEOUT_MS)
        if (reply is GodotReply.NeedsApproval) {
            return GodotExportResult.NeedsApproval(reply.kinds, reply.message)
        }
        if (reply !is GodotReply.Ok) {
            target.broken(reply, c)
            return GodotExportResult.Failed("error: export failed: ${describe(reply)}", t.exportFailed)
        }
        val res = reply.result
        // The file is where Outlaw expects it, not wherever the bridge says (critic r1 SHOULD-7).
        val project = target.projectDir(context)
        val produced = expectedOutput(project, platform)
        // Steer 5/6: the APK/HTML is read, signed and written only inside the project, never through a planted symlink.
        if (!GodotSafePaths.regularFileInside(project, produced)) {
            return GodotExportResult.Failed("error: the export folder is not a plain folder inside the project (a link?); nothing was signed.", t.exportFailed)
        }
        if (produced.length() == 0L) {
            return GodotExportResult.Failed("error: Godot reported an export but ${produced.name} is missing.", t.exportFailed)
        }
        val warnings = res.optJSONArray("errors")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
        val secs = res.optDouble("seconds", 0.0)
        if (platform == GodotPlatform.WEB) {
            val total = produced.parentFile?.listFiles()?.filter { GodotSafePaths.regularFileInside(project, it) }?.sumOf { it.length() } ?: produced.length()
            return GodotExportResult.Done(produced, total, null, secs, warnings)
        }
        val s = signer ?: return GodotExportResult.Done(produced, produced.length(), null, secs, warnings)
        val signed = File(produced.parentFile, safeName(context.projectSlug) + ".apk")
        if (!GodotSafePaths.inside(project, signed) || java.nio.file.Files.isSymbolicLink(java.io.File(signed.path + ".part").toPath())) {
            return GodotExportResult.Failed("error: the signed APK's place is not a plain file inside the project (a link?).", t.signFailed)
        }
        val sha = s.sign(produced, signed).getOrElse {
            return GodotExportResult.Failed("error: the APK was exported but signing failed (${it.message}).", t.signFailed)
        }
        produced.delete()
        return GodotExportResult.Done(signed, signed.length(), sha, secs, warnings)
    }

    companion object {
        const val EXPORT_TIMEOUT_MS = 15 * 60_000

        /** The bridge's fixed export file: <project>/godot/.outlaw/export/<platform>/(index.html | game.apk). */
        fun expectedOutput(project: File, platform: GodotPlatform): File =
            File(project, ".outlaw/export/${platform.wire}/" + if (platform == GodotPlatform.WEB) "index.html" else "game.apk")
        fun safeName(slug: String): String = slug.lowercase().filter { it in 'a'..'z' || it in '0'..'9' || it == '-' }.ifBlank { "jeu" }.take(40)

        fun describe(r: GodotReply): String = when (r) {
            is GodotReply.Failed -> r.error + ": " + r.message.take(300) + (r.raw.optJSONArray("errors")?.let { " " + it.toString().take(1_500) } ?: "")
            is GodotReply.NeedsApproval -> "needs approval (" + r.kinds.joinToString() + ")"
            else -> r::class.simpleName.orEmpty()
        }
    }
}

/**
 * Steer 7: export in v22-ag's cloud workspace through [GodotCloud] (CloudOffload's shape). Sending the project is an
 * outward step, so [GodotExportTool] always asks first and shows [plan]; [export] runs only with the plan the person
 * saw. The artefact must land inside the project; the APK is then signed HERE with the Keystore key, like a local one.
 * [cloud] null (v22-ag not merged, or no key) = it says so and the agent exports on the phone.
 */
class CloudGodotExporter(private val cloud: GodotCloud?, private val signer: GameApkSigner?) : GodotExporter {
    override val id = "cloud"

    val connected: Boolean get() = cloud != null

    /** What would leave the phone (read-only); null when no cloud is connected. */
    fun plan(context: ToolContext): GodotCloud.Plan? = cloud?.plan(File(context.hostWorkspace, GodotEngine.PROJECT_DIR))

    override suspend fun export(platform: GodotPlatform, context: ToolContext, debug: Boolean, approvedId: String?): GodotExportResult =
        if (cloud == null) notConnected()
        else GodotExportResult.Failed("error: a cloud export needs the plan the person approved.", GodotTexts.current.exportFailed)

    suspend fun export(platform: GodotPlatform, context: ToolContext, debug: Boolean, shown: GodotCloud.Plan): GodotExportResult {
        val t = GodotTexts.current
        val c = cloud ?: return notConnected()
        val project = File(context.hostWorkspace, GodotEngine.PROJECT_DIR)
        val artifact = if (platform == GodotPlatform.WEB) "build/web/index.html" else "build/game.apk"
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        val t0 = System.currentTimeMillis()
        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            c.run(context.projectSlug, platform, project, artifact, cancelled = { job?.isActive == false }, progress = {}, approved = shown)
        }
        if (r.summary == GodotCloud.CHANGED) return GodotExportResult.Failed(
            "error: the project changed after the person's yes; nothing was sent. Call godot_export with target cloud again: " +
                "Outlaw shows the new summary" + (r.plan?.let { " (${it.files} files, ${it.bytes} bytes)" } ?: "") + ".",
            t.cloudChanged,
        )
        val f = r.artifact
        if (!r.ok || f == null) return GodotExportResult.Failed("error: the cloud export failed (${r.summary.take(300)}).", t.exportFailed)
        if (!GodotSafePaths.regularFileInside(project, f) || f.length() == 0L) {
            return GodotExportResult.Failed("error: the cloud's file did not land as a plain file inside the project; it was not used.", t.exportFailed)
        }
        val secs = (System.currentTimeMillis() - t0) / 1000.0
        if (platform == GodotPlatform.WEB) return GodotExportResult.Done(f, f.length(), null, secs, emptyList())
        val s = signer ?: return GodotExportResult.Done(f, f.length(), null, secs, emptyList())
        val name = LocalGodotExporter.safeName(context.projectSlug)
        val signed = File(f.parentFile, "$name.apk").let { if (it.absoluteFile == f.absoluteFile) File(f.parentFile, "$name-signed.apk") else it }
        if (!GodotSafePaths.inside(project, signed) || java.nio.file.Files.isSymbolicLink(signed.toPath())) {
            return GodotExportResult.Failed("error: the signed APK's place is not a plain file inside the project (a link?).", t.signFailed)
        }
        val sha = s.sign(f, signed).getOrElse {
            return GodotExportResult.Failed("error: the cloud APK came back but signing failed (${it.message}).", t.signFailed)
        }
        f.delete()
        return GodotExportResult.Done(signed, signed.length(), sha, secs, emptyList())
    }

    private fun notConnected() = GodotExportResult.Unavailable(
        "error: no cloud workspace is connected for exports yet; export on the phone (target « local »).",
        GodotTexts.current.cloudNotConnected,
    )
}
