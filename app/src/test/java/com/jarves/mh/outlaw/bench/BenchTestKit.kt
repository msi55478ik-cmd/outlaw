package com.jarves.mh.outlaw.bench

import com.jarves.mh.outlaw.profile.OutlawProfiles
import com.jarves.mh.outlaw.provider.ModelProfile
import com.jarves.mh.outlaw.provider.ProviderConfig
import com.jarves.mh.outlaw.provider.ProviderId
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.HostLinuxExec
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import java.nio.file.Files

/** Shared set-up for the bench tests: real assets, real checkers (python3 on the box), real tools, replayed model. */
class BenchTestKit(val home: File = Files.createTempDirectory("hb-bench").toFile()) {
    val assets: BenchAssets = BenchAssets.dir(ASSETS)
    /** A fake Linux rootfs: /root is the person's HOME, /root/outlaw-bench the bench's own folder. */
    val rootfs = File(home, "rootfs").apply { File(this, "root").mkdirs(); File(this, "usr/bin").mkdirs() }
    /** Every exec obeys the phone's workspace rule (PRoot refuses any other working folder with 127). */
    val proot = ProotRuleExec(rootfs, File(home, "tools"), HostLinuxExec(File(rootfs, "root")))
    val exec: LinuxExec = proot
    val workspaces = File(home, "workspaces")
    val benchRoot = File(rootfs, "root/outlaw-bench").apply { mkdirs() }
    val sandbox = BenchSandbox(workspaces, ExecDir(benchRoot, "/root/outlaw-bench"), listOf(File(rootfs, "usr/bin")), File(rootfs, "workspace"))

    /** What a run left behind in the bench folders (must be nothing) and every exec PRoot would have refused. */
    fun leftovers(): List<String> =
        workspaces.listFiles().orEmpty().map { "ws/" + it.name } + benchRoot.listFiles().orEmpty().map { "root/" + it.name } +
            // outlaw-tools is the Linux env's permanent tools folder (the tool probe's working folder), not a bench folder.
            File(rootfs, "workspace").listFiles().orEmpty().filter { it.name != "outlaw-tools" }.map { "mount/" + it.name } +
            proot.refused.map { "refused " + it }
    val store = BenchStore(File(home, "files/bench"))
    val profiles: OutlawProfiles = OutlawProfiles.fromDir(File(ASSETS, "outlaw/prompts"))
    val config = ProviderConfig(ProviderId.OPENAI_COMPATIBLE, "replay-model", "none")

    val generic: ModelProfile get() = profiles.profileFor(config)

    fun runner(exec: LinuxExec = this.exec, assets: BenchAssets = this.assets, capMb: Double = BenchGuard.DEFAULT_CAP_MB) =
        BenchRunner(assets, exec, sandbox, store, dataCapMb = capMb)

    fun recordings(): Map<String, ReplayProvider.Recording> = ReplayProvider.Recording.parseAll(
        requireNotNull(javaClass.getResource("/outlaw/bench/replay/generic.json")) { "replay recordings missing" }.readText(),
    )

    fun agent(recordings: Map<String, ReplayProvider.Recording> = recordings()): BenchAgent =
        NativeBenchAgent(exec, ReplayProviders(config, recordings))

    fun hasTool(name: String): Boolean =
        ProcessBuilder("sh", "-c", "command -v $name").start().waitFor() == 0

    /** Never File.deleteRecursively here: it follows symlinks (a test link once emptied the real bench assets). */
    fun close() {
        BenchFiles.deleteTree(home)
    }

    companion object {
        /** Gradle runs unit tests from app/ or from the repo root depending on the invocation. */
        val ASSETS: File = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.isDirectory }
    }
}
