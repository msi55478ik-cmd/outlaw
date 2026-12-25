package com.jarves.mh.runtime

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * 4.6 code review S4: the network lock proven on a REAL PRoot, not a source grep. The shipped PRoot sources
 * (third_party/proot, with the Outlaw patches) are built for this machine and a probe runs under `proot --loopback-only`:
 * loopback goes; IPv4/IPv6/mapped destinations, sendmsg, a vector of sendmmsg, a send to AF_UNSPEC, Android's DNS proxy
 * socket and io_uring are all refused. Skipped only where the machine has no C toolchain or talloc (like the header test).
 */
class S46RealProotLoopbackTest {
    private val root = listOf(File("../third_party/proot"), File("third_party/proot")).first { it.isDirectory }

    private fun run(dir: File, timeoutS: Long, vararg cmd: String, env: Map<String, String?> = emptyMap()): Pair<Int, String> {
        val log = File(dir, "out-${System.nanoTime()}.log")
        val b = ProcessBuilder(*cmd).directory(dir).redirectErrorStream(true).redirectOutput(log)
        env.forEach { (k, v) -> if (v == null) b.environment().remove(k) else b.environment()[k] = v }
        val p = b.start()
        val done = p.waitFor(timeoutS, TimeUnit.SECONDS)
        if (!done) { p.destroyForcibly(); p.waitFor(5, TimeUnit.SECONDS) }
        return (if (done) p.exitValue() else -1) to log.readText()
    }

    private fun has(tool: String) = runCatching { ProcessBuilder("sh", "-c", "command -v $tool").start().waitFor() == 0 }.getOrDefault(false)

    @Test fun aProbeUnderTheRealPRootReachesOnlyThisDevice() {
        assumeTrue("no C toolchain here", has("cc") && has("make"))
        assumeTrue("no talloc headers here", File("/usr/include/talloc.h").isFile)
        assumeTrue("x86_64/arm64 Linux only", System.getProperty("os.name").lowercase().contains("linux"))
        val work = java.nio.file.Files.createTempDirectory("proot-lock").toFile()
        try {
            File(root, "src").copyRecursively(File(work, "src"))
            val (built, buildLog) = run(File(work, "src"), 240, "make", "-j2", "proot")
            assertEquals("PRoot builds: ${buildLog.takeLast(800)}", 0, built)
            File(work, "probe.c").writeText(javaClass.getResource("/s46_loopback_probe.c")!!.readText())
            val (cc, ccLog) = run(work, 60, "cc", "-O1", "-o", "probe", "probe.c")
            assertEquals(ccLog, 0, cc)
            // With and without PROOT_NO_SECCOMP in the environment: the extension turns seccomp off itself.
            listOf(mapOf<String, String?>("PROOT_NO_SECCOMP" to null), mapOf<String, String?>("PROOT_NO_SECCOMP" to "1")).forEach { env ->
                val (rc, out) = run(work, 30, "./src/proot", "-r", "/", "--loopback-only", "./probe", env = env)
                assertTrue("$env: $out", out.contains("all-ok"))
                assertEquals(out, 0, rc)
                listOf("sendto 127.0.0.1", "sendto 1.1.1.1", "sendmmsg [lo, 1.1.1.1]", "sendto AF_UNSPEC", "connect /dev/socket/dnsproxyd", "io_uring_setup")
                    .forEach { assertTrue("$env: $it checked", out.contains("ok $it")) }
            }
        } finally {
            work.deleteRecursively()
        }
    }
}
