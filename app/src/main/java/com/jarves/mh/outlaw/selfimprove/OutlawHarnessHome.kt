package com.jarves.mh.outlaw.selfimprove

import android.content.Context
import java.io.File

/**
 * Lane W1: where the person's harness lives on the phone (H4 self-improvement). Everything is app-private and OUTSIDE
 * every PRoot bind (the rootfs, /workspace, /pocket-bridge), so no command the agent runs can rewrite the harness,
 * the history or the proposals (RV-H4c SHOULD 6):
 *  - `files/outlaw-harness/` — [HarnessStore] (live/, versions/, state.json);
 *  - `files/outlaw-harness-proposals/` — [ProposalQueue];
 *  - `files/outlaw-harness-factory/<app update time>/` — the factory harness extracted from the APK
 *    (`assets/outlaw/harness`), re-extracted after an app update; older copies are removed.
 * Self-improvement is OFF until the person turns it on (NATIVE_HARNESS: OFF by default).
 */
object OutlawHarnessHome {
    const val ASSET_ROOT = "outlaw/harness"

    fun storeRoot(filesDir: File) = File(filesDir, "outlaw-harness")
    fun proposalsDir(filesDir: File) = File(filesDir, "outlaw-harness-proposals")

    /** Opens (first time: creates, OFF) the store. Disk work: call off the main thread. */
    fun open(context: Context): Pair<HarnessStore, ProposalQueue> {
        val factory = factoryDir(context)
        val store = HarnessStore(storeRoot(context.filesDir), factory, initialOff = true)
        return store to ProposalQueue(proposalsDir(context.filesDir))
    }

    fun factoryDir(context: Context): File {
        val stamp = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime }.getOrDefault(0L)
        val parent = File(context.filesDir, "outlaw-harness-factory")
        val dir = File(parent, stamp.toString())
        if (File(dir, ".complete").isFile) return dir
        val tmp = File(parent, ".$stamp.tmp").apply { deleteRecursively(); mkdirs() }
        copyAssets(context, ASSET_ROOT, tmp)
        File(tmp, ".complete").writeText("1")
        dir.deleteRecursively()
        if (!tmp.renameTo(dir)) {
            tmp.copyRecursively(dir, overwrite = true)
            tmp.deleteRecursively()
        }
        parent.listFiles()?.filter { it.name != dir.name }?.forEach { it.deleteRecursively() }
        return dir
    }

    private fun copyAssets(context: Context, path: String, into: File) {
        val names = context.assets.list(path).orEmpty()
        if (names.isEmpty()) {
            runCatching { context.assets.open(path).use { input -> into.outputStream().use { input.copyTo(it) } } }
            return
        }
        into.mkdirs()
        for (n in names) {
            val child = File(into, n)
            val sub = context.assets.list("$path/$n").orEmpty()
            if (sub.isEmpty()) context.assets.open("$path/$n").use { input -> child.outputStream().use { input.copyTo(it) } }
            else copyAssets(context, "$path/$n", child)
        }
    }
}
