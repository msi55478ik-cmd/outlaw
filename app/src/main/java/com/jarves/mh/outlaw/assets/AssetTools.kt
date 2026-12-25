package com.jarves.mh.outlaw.assets

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.core.ToolSpec
import com.jarves.mh.outlaw.tool.ApprovalPreview
import com.jarves.mh.outlaw.tool.Tool
import com.jarves.mh.outlaw.tool.ToolContext
import com.jarves.mh.outlaw.tool.ToolOutcome
import com.jarves.mh.tools.ApprovalKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The card lines for the asset tools (French defaults; [com.jarves.mh.ui.OutlawEngineWiring] sets [current] per locale). */
data class AssetTexts(
    val found: String = "%1${'$'}d modèles 3D · %2${'$'}s",
    val downloaded: String = "Modèle 3D ajouté : %1${'$'}s",
    val noKey: String = "Ajoute ta clé %1${'$'}s dans le Coffre",
    val offline: String = "Pas de réseau pour les modèles 3D",
    val quota: String = "%1${'$'}s : crédits ou quota épuisés",
    val failed: String = "Modèles 3D : %1${'$'}s",
) {
    fun fmt(p: String, vararg a: Any?): String = runCatching { String.format(java.util.Locale.getDefault(), p, *a) }.getOrDefault(p)
    companion object { @Volatile var current: AssetTexts = AssetTexts() }
}

/** The asset tools for every agent: search and download from free libraries; generation behind the person's key. */
object AssetTools {
    const val SEARCH = "asset_search"
    const val DOWNLOAD = "asset_download"
    const val GENERATE = "asset_generate"

    /** S7: `asset_generate` is offered only when a generator can really answer (none can in this version). */
    fun tools(libraries: List<AssetLibrary>, generators: List<AssetGenerator>): List<Tool> =
        listOf(AssetSearchTool(libraries), AssetDownloadTool(libraries)) +
            (if (generators.any { it !is PendingGenerator }) listOf(AssetGenerateTool(generators.filter { it !is PendingGenerator })) else emptyList())

    fun forApp(key: (String) -> String?): List<Tool> = tools(
        listOf(PolyHavenLibrary()),
        AssetProvider.entries.filter { it.kind == AssetProvider.Kind.GENERATOR }.map { p -> PendingGenerator(p) { p.keySlot?.let(key) } },
    )

    internal fun <T> outcomeOf(r: AssetResult<T>): ToolOutcome? {
        val t = AssetTexts.current
        return when (r) {
            is AssetResult.Ok -> null
            is AssetResult.NoKey -> ToolOutcome(
                "error: no ${r.provider.label} key. Ask the person to add their own ${r.provider.label} API key in the Coffre " +
                    "(Réglages › Coffre); do not retry before. Meanwhile asset_search (Poly Haven, free) or modelling in Blender work.",
                t.fmt(t.noKey, r.provider.label), isError = true,
            )
            is AssetResult.Quota -> ToolOutcome("error: ${r.provider.label} refused: no credits or quota left (${r.message.take(200)})", t.fmt(t.quota, r.provider.label), isError = true)
            AssetResult.Offline -> ToolOutcome("error: no network (or the provider is unreachable)", t.offline, isError = true)
            is AssetResult.Failed -> ToolOutcome("error: ${r.message.take(400)}", t.fmt(t.failed, r.message.take(80)), isError = true)
        }
    }

    internal fun args(call: ToolCall): JSONObject? = runCatching { JSONObject(call.argumentsJson.ifBlank { "{}" }) }.getOrNull()
}

class AssetSearchTool(private val libraries: List<AssetLibrary>) : Tool {
    override val spec = ToolSpec(
        AssetTools.SEARCH,
        "Search free 3D model libraries (Poly Haven: CC0, no key). Returns ids, names, licences and tags; then call " +
            "asset_download with provider + id. Prefer this over generating when a library model fits.",
        """{"type":"object","properties":{"query":{"type":"string"},"provider":{"type":"string","enum":["polyhaven"]},"limit":{"type":"integer","description":"1–50, default 10"}},"required":["query"],"additionalProperties":false}""",
        ToolAccess.NETWORK,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) =
        ApprovalPreview(ApprovalKind.NETWORK, "Poly Haven · " + (AssetTools.args(call)?.optString("query").orEmpty().take(80)), call.argumentsJson.take(300), canAlwaysAllow = true)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = AssetTools.args(call) ?: return ToolOutcome("error: arguments must be a JSON object", "asset_search", isError = true)
        val lib = libraries.firstOrNull { it.provider.id == a.optString("provider", "polyhaven") } ?: libraries.first()
        val r = lib.search(a.optString("query"), a.optInt("limit", 10))
        AssetTools.outcomeOf(r)?.let { return it }
        val hits = (r as AssetResult.Ok).value
        val arr = JSONArray()
        hits.forEach { arr.put(JSONObject().put("provider", it.provider.id).put("id", it.id).put("name", it.name).put("licence", it.licence).put("tags", JSONArray(it.tags.take(8)))) }
        val t = AssetTexts.current
        return ToolOutcome(JSONObject().put("results", arr).toString(), t.fmt(t.found, hits.size, lib.provider.label))
    }
}

class AssetDownloadTool(private val libraries: List<AssetLibrary>) : Tool {
    override val spec = ToolSpec(
        AssetTools.DOWNLOAD,
        "Download a library model (from asset_search) into the project's ${AssetProvider.PROJECT_DIR}/<provider>/<id>/ " +
            "folder (glTF + textures). Then import it with blender_exec (bpy.ops.import_scene.gltf on that path inside the " +
            "project), reduce it for the phone, and export with blender_export_gltf for Godot.",
        """{"type":"object","properties":{"provider":{"type":"string","enum":["polyhaven"]},"id":{"type":"string"},"name":{"type":"string"}},"required":["id"],"additionalProperties":false}""",
        ToolAccess.NETWORK,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext) =
        ApprovalPreview(ApprovalKind.NETWORK, "Poly Haven · " + (AssetTools.args(call)?.optString("id").orEmpty().take(80)), call.argumentsJson.take(300), canAlwaysAllow = true)

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = AssetTools.args(call) ?: return ToolOutcome("error: arguments must be a JSON object", "asset_download", isError = true)
        val lib = libraries.firstOrNull { it.provider.id == a.optString("provider", "polyhaven") } ?: libraries.first()
        val id = a.optString("id").trim()
        if (!id.matches(Regex("[A-Za-z0-9_\\-]{1,80}"))) return ToolOutcome("error: id must be a library id from asset_search", "asset_download", isError = true)
        val root = context.hostWorkspace.canonicalFile
        val dir = File(root, "${AssetProvider.PROJECT_DIR}/${lib.provider.id}").canonicalFile
        if (!dir.toPath().startsWith(root.toPath())) return ToolOutcome("error: bad folder", "asset_download", isError = true)
        val hit = AssetHit(lib.provider, id, a.optString("name", id), "CC0")
        val r = lib.download(hit, dir)
        AssetTools.outcomeOf(r)?.let { return it }
        val f = (r as AssetResult.Ok).value
        val rel = f.canonicalFile.toRelativeString(root)
        val t = AssetTexts.current
        return ToolOutcome(
            "downloaded (${hit.licence}) to $rel (guest path ${context.guestWorkspace}/$rel)",
            t.fmt(t.downloaded, hit.name), changedPaths = listOf(rel),
        )
    }
}

class AssetGenerateTool(private val generators: List<AssetGenerator>) : Tool {
    override val spec = ToolSpec(
        AssetTools.GENERATE,
        "Generate a 3D model from a text prompt with the person's own provider key (tripo, meshy, rodin, hunyuan). " +
            "Without a key it says so: then search the free library or model it in Blender.",
        """{"type":"object","properties":{"provider":{"type":"string","enum":["tripo","meshy","rodin","hunyuan"]},"prompt":{"type":"string"}},"required":["prompt"],"additionalProperties":false}""",
        ToolAccess.NETWORK,
    )

    override suspend fun preview(call: ToolCall, context: ToolContext): ApprovalPreview {
        val p = AssetProvider.of(AssetTools.args(call)?.optString("provider")) ?: AssetProvider.TRIPO
        return ApprovalPreview(ApprovalKind.NETWORK, p.label + " · " + AssetTools.args(call)?.optString("prompt").orEmpty().take(80), call.argumentsJson.take(300), canAlwaysAllow = true)
    }

    override suspend fun run(call: ToolCall, context: ToolContext): ToolOutcome {
        val a = AssetTools.args(call) ?: return ToolOutcome("error: arguments must be a JSON object", "asset_generate", isError = true)
        val p = AssetProvider.of(a.optString("provider", "tripo")) ?: AssetProvider.TRIPO
        val g = generators.firstOrNull { it.provider == p } ?: return ToolOutcome("error: unknown provider", "asset_generate", isError = true)
        val r = g.submit(a.optString("prompt"))
        AssetTools.outcomeOf(r)?.let { return it }
        val job = (r as AssetResult.Ok).value
        return ToolOutcome("submitted ${p.label} job ${job.id}", p.label)
    }
}
