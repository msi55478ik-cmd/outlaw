package com.jarves.mh.outlaw.devtools

import com.jarves.mh.outlaw.core.ToolAccess
import com.jarves.mh.outlaw.tool.ToolTestKit
import com.jarves.mh.outlaw.tool.accessFor
import com.jarves.mh.tools.impl.ExecDir
import com.jarves.mh.tools.impl.ExecResult
import com.jarves.mh.tools.impl.LinuxExec
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Linux env whose answers are scripted by command text. */
class ScriptedExec(var installed: Boolean = true, private val home: File? = null, val answer: (String) -> ExecResult) : LinuxExec {
    val commands = mutableListOf<String>()
    override fun available() = installed
    override fun guestHome(): File? = home
    override fun toolsDir() = ExecDir(File("/tmp"), "/root")
    override suspend fun run(argv: List<String>, cwd: ExecDir, env: Map<String, String>, stdin: String?, timeoutMs: Long, onOutput: ((String) -> Unit)?): ExecResult {
        val cmd = argv.joinToString(" ")
        commands += cmd
        return answer(cmd)
    }
}

class DoctorTest {
    private val kit = ToolTestKit()
    private val rootfs = File(kit.tmp, "rootfs").apply { mkdirs() }

    @After fun tearDown() = kit.close()

    @Test fun guestDnsIsRedWhenResolvConfIsEmptyAndRepairRewritesIt() = runBlocking {
        val exec = ScriptedExec { ExecResult(0, "1.2.3.4 host") }
        File(rootfs, "etc").mkdirs()
        File(rootfs, "etc/resolv.conf").writeText("nameserver fe80::1%wlan0\n")
        val probe = GuestDnsProbe(exec, rootfs, androidDns = { listOf("fe80::1%wlan0", "192.168.1.1", "2001:db8::1") })
        assertEquals(Doctor.Status.FAIL, probe.check().status)
        val fixed = probe.repair()
        assertTrue(fixed.message, fixed.ok)
        assertEquals("nameserver 192.168.1.1\nnameserver 2001:db8::1\nnameserver 8.8.8.8\n", File(rootfs, "etc/resolv.conf").readText())
        assertEquals(Doctor.Status.OK, probe.check().status)
    }

    @Test fun guestDnsIsRedWhenANameDoesNotResolve() = runBlocking {
        File(rootfs, "etc").mkdirs()
        File(rootfs, "etc/resolv.conf").writeText("nameserver 10.0.0.1\n")
        val probe = GuestDnsProbe(ScriptedExec { ExecResult(2, "") }, rootfs, { emptyList() })
        val r = probe.check()
        assertEquals(Doctor.Status.FAIL, r.status)
        assertTrue(r.detail.contains("ne se résout pas"))
        assertEquals(Doctor.Status.SKIPPED, GuestDnsProbe(ScriptedExec(installed = false) { ExecResult(0, "") }, rootfs, { emptyList() }).check().status)
    }

    @Test fun toolchainFindsMissingToolsAndInstallsThemWithApt() = runBlocking {
        var installed = false
        val exec = ScriptedExec { cmd ->
            when {
                cmd.contains("apt-get install") -> { installed = true; ExecResult(0, "") }
                cmd.contains("command -v") -> ExecResult(0, if (installed) "" else "MISSING:git\nMISSING:rg\n")
                else -> ExecResult(0, "")
            }
        }
        val p = ToolchainProbe(exec)
        val r = p.check()
        assertEquals(Doctor.Status.FAIL, r.status) // git is required
        assertTrue(r.detail.contains("git") && r.detail.contains("rg"))
        assertTrue(p.repair().ok)
        assertTrue(exec.commands.any { it.contains("apt-get install -y -qq git ripgrep") })
        assertEquals(Doctor.Status.OK, p.check().status)
    }

    @Test fun storageMemoryAndHostDnsThresholds() = runBlocking {
        val cache = File(kit.tmp, "cache").apply { mkdirs() }
        File(cache, "a.jpg").writeBytes(ByteArray(2_000_000))
        File(cache, "a.jpg").setLastModified(System.currentTimeMillis() - 2 * 3_600_000L) // older than the 1 h keep window
        val low = StorageProbe(kit.tmp, listOf(cache)) { 300L * 1024 * 1024 }
        assertEquals(Doctor.Status.FAIL, low.check().status)
        assertTrue(low.repair().ok)
        assertFalse(File(cache, "a.jpg").exists())
        assertEquals(Doctor.Status.OK, StorageProbe(kit.tmp, emptyList()) { 10L shl 30 }.check().status)
        var released = false
        val mem = MemoryProbe({ MemoryProbe.Snapshot(500L * 1024 * 1024, 4L shl 30, low = false) }) { released = true }
        assertEquals(Doctor.Status.WARN, mem.check().status)
        mem.repair()
        assertTrue(released)
        assertEquals(Doctor.Status.WARN, HostDnsProbe(listOf("a", "b")) { it == "a" }.check().status)
        assertEquals(Doctor.Status.FAIL, HostDnsProbe(listOf("a", "b")) { false }.check().status)
    }

    @Test fun aHangingProbeIsARedLineAndRepairIsOnlyOfferedWhenNotGreen() = runBlocking {
        val hang = CallbackProbe("hang", "Lent", { delay(10_000); Doctor.Status.OK to "" })
        val ok = CallbackProbe("ok", "Bien", { Doctor.Status.OK to "fine" }, repairLabel = "Réparer")
        val warn = CallbackProbe("warn", "Moyen", { Doctor.Status.WARN to "hmm" }, repairLabel = "Réparer", repairFn = { Doctor.RepairOutcome(true, "fait") })
        val d = Doctor(listOf(hang, ok, warn), probeTimeoutMs = 200)
        val results = d.runAll()
        assertEquals(Doctor.Status.FAIL, results.first { it.id == "hang" }.status)
        assertNull(results.first { it.id == "ok" }.repairLabel)
        assertEquals("Réparer", results.first { it.id == "warn" }.repairLabel)
        assertTrue(d.repair("warn").first.ok)
        assertFalse(d.repair("nope").first.ok)
    }

    @Test fun doctorToolIsReadOnly() = runBlocking {
        // A local probe says so (H7c: Probe.usesNetwork is fail-closed, an unmarked probe is skipped by the agent's tool).
        val d = Doctor(listOf(CallbackProbe("x", "Linux", { Doctor.Status.FAIL to "pas installé" }, repairLabel = "Réparer", usesNetwork = false)))
        val tool = DoctorTool(d)
        assertEquals(ToolAccess.READ, tool.spec.access)
        val out = tool.run(kit.call("doctor"), kit.context)
        assertTrue(out.content, out.content.startsWith("FAIL Linux: pas installé"))
        assertEquals("docteur : 1 rouge, 0 orange", out.summary)
    }
}

/** HARNESS_ALL 59 engine side, with a fake package manager. */
class DeviceAppRunnerTest {
    private val kit = ToolTestKit()

    private class FakePlatform : AppPlatform {
        val installed = mutableSetOf<String>()
        var launched: String? = null
        var installs = 0
        override fun packageName(apk: File) = if (apk.readText().startsWith("APK")) "com.acme.shop" else null
        override fun isInstalled(packageName: String) = packageName in installed
        override fun installedMatches(apk: File) = false
        override suspend fun install(apk: File, launchAfter: Boolean, timeoutMs: Long): AppPlatform.InstallResult? {
            installs++
            installed += "com.acme.shop"
            if (launchAfter) launched = "com.acme.shop"
            return AppPlatform.InstallResult(true, launchAfter, null)
        }
        override fun launch(packageName: String): Boolean { launched = packageName; return true }
    }

    @After fun tearDown() = kit.close()

    @Test fun findsInstallsAndLaunchesTheBuiltApk() = runBlocking {
        val platform = FakePlatform()
        val tool = DeviceAppTool(DeviceAppRunner(platform, AdbBridge(ScriptedExec(installed = false) { ExecResult(127, "") })), File(kit.tmp, "shots"))
        assertTrue(tool.run(kit.call("device_app", "action" to "list"), kit.context).content.startsWith("no APK"))
        kit.file("app/build/outputs/apk/debug/app-debug.apk", "APK-bytes")
        kit.file("app/build/intermediates/x.apk", "APK-ignored")
        val list = tool.run(kit.call("device_app", "action" to "list"), kit.context)
        assertTrue(list.content, list.content.startsWith("app/build/outputs/apk/debug/app-debug.apk  com.acme.shop"))
        assertFalse(list.content.contains("intermediates"))
        val inst = tool.run(kit.call("device_app", "action" to "install"), kit.context)
        assertFalse(inst.content, inst.isError)
        assertEquals("com.acme.shop", platform.launched)
        assertTrue(tool.run(kit.call("device_app", "action" to "launch"), kit.context).content.contains("launched com.acme.shop"))
        assertTrue(tool.run(kit.call("device_app", "action" to "install", "path" to "../../etc/x.apk"), kit.context).isError)
        assertEquals(1, platform.installs)
    }

    @Test fun screenshotAndLogcatNeedTheAdbPairingAndSaySo() = runBlocking {
        val tool = DeviceAppTool(DeviceAppRunner(FakePlatform(), AdbBridge(ScriptedExec { ExecResult(0, "List of devices attached\n\n") })), File(kit.tmp, "shots"))
        val shot = tool.run(kit.call("device_app", "action" to "screenshot"), kit.context)
        assertTrue(shot.isError)
        assertTrue(shot.content.contains("wireless debugging"))
        val log = tool.run(kit.call("device_app", "action" to "logcat", "package" to "com.acme.shop"), kit.context)
        assertTrue(log.isError)
        assertTrue(tool.run(kit.call("device_app", "action" to "logcat", "package" to "x; rm -rf /"), kit.context).isError)
    }

    @Test fun logcatThroughAdbIsRedacted() = runBlocking {
        val exec = ScriptedExec { cmd ->
            when {
                cmd.contains("adb devices") -> ExecResult(0, "List of devices attached\nlocalhost:37099\tdevice\n")
                cmd.contains("logcat") -> ExecResult(0, "E/Shop: login failed token=ghp_abcdefghijklmnopqrstuvwxyz0123456789 for bob@example.com\n")
                else -> ExecResult(0, "")
            }
        }
        val tool = DeviceAppTool(DeviceAppRunner(FakePlatform(), AdbBridge(exec)), File(kit.tmp, "shots"))
        val out = tool.run(kit.call("device_app", "action" to "logcat", "package" to "com.acme.shop"), kit.context)
        assertFalse(out.content, out.isError)
        assertTrue(out.content, out.content.contains("login failed"))
        assertFalse(out.content.contains("ghp_abcdef"))
        assertFalse(out.content.contains("bob@example.com"))
        assertEquals(listOf("localhost:37099"), AdbBridge.parseDevices("List of devices attached\nlocalhost:37099\tdevice\nemulator-5554\toffline\n"))
    }

    @Test fun accessPerAction() {
        val tool = DeviceAppTool(DeviceAppRunner(FakePlatform()), File(kit.tmp, "shots"))
        assertEquals(ToolAccess.READ, tool.accessFor(kit.call("device_app", "action" to "list")))
        assertEquals(ToolAccess.READ, tool.accessFor(kit.call("device_app", "action" to "logcat")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "install")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "screenshot")))
        assertEquals(ToolAccess.EXEC, tool.accessFor(kit.call("device_app", "action" to "whatever")))
    }
}
