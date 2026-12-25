package com.jarves.mh.runtime

import java.io.File

/**
 * v21 (critic v2k R3 S4): a process whose merged stdout and stderr go to [outputFile], the file the CLI bridges tail.
 * In the app it is always the native spawn ([NativeSpawnProcess]); a bridge-level test hands in its fake CLI.
 */
internal interface FileOutputProcess {
    val outputFile: File
}

/**
 * v21 (critic v2k R3 S4): the TEST-ONLY spawn seam of the warm-capable CLI bridges (Claude Code, DeepSeek Harness, ACP).
 * Null in the app, always: nothing in the app sets it, so every bridge checks the installed Linux runtime and spawns
 * through [RuntimeInstaller.process] exactly as before. A bridge-level test sets it to run real turns against a fake
 * CLI: [rootfs] stands in for the installed guest (the install checks are skipped, the files the bridge writes for the
 * CLI land there) and [spawn] receives the guest command and environment exactly where [RuntimeInstaller.process]
 * would, and returns a [FileOutputProcess].
 */
internal class CliBridgeTestSeam(
    val rootfs: File,
    val spawn: (command: List<String>, environment: Map<String, String>) -> Process,
) {
    /** The stand-in runtime: no PRoot binary is ever executed through the seam. */
    val installed: InstalledRuntime get() = InstalledRuntime(proot = File(rootfs, "seam-no-proot"), rootfs = rootfs)
}
