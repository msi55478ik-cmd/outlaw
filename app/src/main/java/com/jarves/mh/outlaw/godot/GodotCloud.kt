package com.jarves.mh.outlaw.godot

import java.io.File

/**
 * Steer 7: the Godot side of v22-ag's shared « Cloud » target. Same steps and words as
 * `com.jarves.mh.cloud.CloudOffload.run` (lane v22-ag, read-only here): [plan] what would leave the phone → the person
 * taps yes on THAT plan → [run] with `approved` = that plan → a [Result] whose summary is [CHANGED] when the folder no
 * longer matches (nothing was sent; [Result.plan] is what to show again). The artefact lands inside the project
 * (`<project>/cloud/`); Outlaw signs the APK on the phone, so the games key never leaves the Android Keystore.
 *
 * At the v22-ag merge, one adapter plugs it in. Not compiled on this branch, but checked against v22-ag's CloudOffload as
 * written below (round-3 S7: UploadPlan.files is a count, an Int):
 * ```
 * class AgyGodotCloud(private val offload: CloudOffload, private val tmp: File) : GodotCloud {
 *     private fun toPlan(p: CloudJobs.UploadPlan) = GodotCloud.Plan(p.files, p.bytes, p.excluded, p)
 *     override fun plan(projectDir: File) = toPlan(CloudJobs.plan(projectDir))
 *     override fun run(projectKey: String, platform: GodotPlatform, projectDir: File, artifact: String, cancelled: () -> Boolean,
 *                      progress: (String) -> Unit, approved: GodotCloud.Plan): GodotCloud.Result {
 *         val kind = if (platform == GodotPlatform.WEB) CloudJobKind.GODOT_WEB else CloudJobKind.GODOT_ANDROID
 *         val r = offload.run(projectKey, CloudJob(kind, projectDir, artifact), tmp, cancelled, progress, approved.handle as CloudJobs.UploadPlan)
 *         return GodotCloud.Result(r.ok, r.artifact, r.summary, r.plan?.let { toPlan(it) })
 *     }
 * }
 * ```
 * Blocking: called from Dispatchers.IO.
 */
interface GodotCloud {
    /** What would be sent: [files] files, [bytes] bytes, [excluded] left on the phone; [handle] = the cloud side's own plan. */
    class Plan(val files: Int, val bytes: Long, val excluded: List<String>, val handle: Any?)

    class Result(val ok: Boolean, val artifact: File?, val summary: String, val plan: Plan? = null)

    fun plan(projectDir: File): Plan

    fun run(
        projectKey: String,
        platform: GodotPlatform,
        projectDir: File,
        artifact: String,
        cancelled: () -> Boolean,
        progress: (String) -> Unit,
        approved: Plan,
    ): Result

    companion object {
        /** CloudOffload's own summary words. */
        const val CANCELLED = "cancelled"
        const val TIMEOUT = "timeout"
        const val CHANGED = "changed"
    }
}
