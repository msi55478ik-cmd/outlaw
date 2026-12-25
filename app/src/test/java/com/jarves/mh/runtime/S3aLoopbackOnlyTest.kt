package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * PRoot's « --loopback-only » (patches 0004/0005, written for the Salons network lock in beta 4.5/4.6). Salons left the
 * app in 4.6 and no Outlaw launch passes the option any more, but the patched PRoot still ships: its check keeps being
 * compiled and run on this host, and the engines' launch is proven not to carry it.
 */
class S3aLoopbackOnlyTest {
    private val proot = listOf(File("../third_party/proot"), File("third_party/proot")).first { File(it, "src").isDirectory }
    private val header = File(proot, "src/extension/loopback_only/loopback_only_check.h")

    @Test fun onlyDestinationsOnThisDeviceAreAllowed() {
        assertTrue("missing $header", header.isFile)
        val dir = Files.createTempDirectory("lo").toFile()
        val test = File(dir, "t.c")
        test.writeText(
            """
            #include <stdio.h>
            #include <sys/un.h>
            #include <arpa/inet.h>
            #include "${header.absolutePath}"
            static int v4(const char *ip, int want) {
                struct sockaddr_storage s; memset(&s, 0, sizeof s);
                struct sockaddr_in *a = (struct sockaddr_in *) &s; a->sin_family = AF_INET; inet_pton(AF_INET, ip, &a->sin_addr);
                int got = loopback_only_allowed(&s, sizeof(struct sockaddr_in), 1) & loopback_only_allowed(&s, sizeof(struct sockaddr_in), 0);
                if (got != want) { printf("v4 %s -> %d, want %d\n", ip, got, want); return 1; } return 0;
            }
            static int v6(const char *ip, int want) {
                struct sockaddr_storage s; memset(&s, 0, sizeof s);
                struct sockaddr_in6 *a = (struct sockaddr_in6 *) &s; a->sin6_family = AF_INET6; inet_pton(AF_INET6, ip, &a->sin6_addr);
                int got = loopback_only_allowed(&s, sizeof(struct sockaddr_in6), 1) & loopback_only_allowed(&s, sizeof(struct sockaddr_in6), 0);
                if (got != want) { printf("v6 %s -> %d, want %d\n", ip, got, want); return 1; } return 0;
            }
            static int family(int f, size_t size, int connect, int want) {
                struct sockaddr_storage s; memset(&s, 0, sizeof s); s.ss_family = f;
                int got = loopback_only_allowed(&s, size, connect);
                if (got != want) { printf("family %d size %zu connect %d -> %d, want %d\n", f, size, connect, got, want); return 1; } return 0;
            }
            static int unix_path(const char *path, int want) {
                struct sockaddr_un u; memset(&u, 0, sizeof u); u.sun_family = AF_UNIX; strncpy(u.sun_path, path, sizeof u.sun_path - 1);
                struct sockaddr_storage s; memset(&s, 0, sizeof s); memcpy(&s, &u, sizeof u);
                size_t size = sizeof(sa_family_t) + strlen(path) + 1;
                int got = loopback_only_allowed(&s, size, 1) & loopback_only_allowed(&s, size, 0);
                if (got != want) { printf("unix %s -> %d, want %d\n", path, got, want); return 1; } return 0;
            }
            int main(void) {
                int bad = 0;
                bad += v4("127.0.0.1", 1);
                bad += v4("127.255.0.9", 1);
                bad += v4("1.1.1.1", 0);
                bad += v4("10.0.0.1", 0);
                bad += v4("192.168.1.20", 0);
                bad += v4("0.0.0.0", 0);
                bad += v4("255.255.255.255", 0);
                bad += v6("::1", 1);
                bad += v6("::ffff:127.0.0.1", 1);
                bad += v6("::ffff:8.8.8.8", 0);
                bad += v6("::", 0);
                bad += v6("2606:4700::1111", 0);
                bad += v6("fe80::1", 0);
                bad += family(AF_UNIX, sizeof(struct sockaddr_un), 1, 1);
                bad += family(AF_UNSPEC, sizeof(sa_family_t), 1, 1); /* connect(AF_UNSPEC): disconnect */
                bad += family(AF_UNSPEC, sizeof(sa_family_t), 0, 0); /* a send to AF_UNSPEC would use the socket's peer: refused */
                bad += family(AF_NETLINK, 12, 1, 1);
                bad += family(AF_PACKET, 20, 1, 0);
                bad += family(AF_INET, 4, 1, 0);   /* too short to hold an address: refused */
                bad += family(AF_INET6, 16, 1, 0);
                bad += family(AF_INET, 1, 1, 0);   /* not even a family */
                bad += unix_path("/tmp/.s.PGSQL.5432", 1);
                bad += unix_path("/run/outlaw/redis.sock", 1);
                bad += unix_path("/dev/socket/dnsproxyd", 0); /* Android's DNS proxy resolves for the caller */
                bad += unix_path("/dev/socket/fwmarkd", 0);
                if (bad == 0) printf("ok\n");
                return bad;
            }
            """.trimIndent(),
        )
        val exe = File(dir, "t")
        val cc = ProcessBuilder("cc", "-Wall", "-Werror", "-o", exe.path, test.path).redirectErrorStream(true).start()
        val ccOut = cc.inputStream.bufferedReader().readText()
        assertTrue(cc.waitFor(60, TimeUnit.SECONDS))
        assertEquals(ccOut, 0, cc.exitValue())
        val run = ProcessBuilder(exe.path).redirectErrorStream(true).start()
        val out = run.inputStream.bufferedReader().readText()
        assertTrue(run.waitFor(30, TimeUnit.SECONDS))
        assertEquals(out, "ok\n", out)
        dir.deleteRecursively()
    }

    @Test fun theExtensionCoversEverySendPathAndFailsClosed() {
        val ext = File(proot, "src/extension/loopback_only/loopback_only.c").readText()
        listOf("PR_connect", "PR_sendto", "PR_sendmsg", "PR_sendmmsg").forEach { assertTrue(it, ext.contains("case $it")) }
        assertTrue("io_uring refused", ext.contains("OUTLAW_NR_IO_URING_SETUP") && ext.contains("-ENOSYS"))
        assertTrue("an unreadable address is refused", ext.contains("return -EFAULT;"))
        val cli = File(proot, "src/cli/proot.c").readText()
        val handler = cli.substringAfter("static int handle_option_loopback_only").substringBefore("\n}\n")
        assertTrue(handler, Regex("if \\(status < 0\\)[^}]*return -1;", RegexOption.DOT_MATCHES_ALL).containsMatchIn(handler))
        assertTrue(File(proot, "src/cli/proot.h").readText().contains("\"--loopback-only\""))
        assertTrue(File(proot, "src/GNUmakefile").readText().contains("extension/loopback_only/loopback_only.o"))
        val cmake = listOf(File("src/main/cpp/CMakeLists.txt"), File("app/src/main/cpp/CMakeLists.txt")).first { it.isFile }.readText()
        assertTrue("the phone build compiles it", cmake.contains("extension/loopback_only/loopback_only.c"))
        val patches = listOf(File("../scripts/proot-patches"), File("scripts/proot-patches")).first { it.isDirectory }
        val shipped = patches.listFiles().orEmpty().filter { it.name.endsWith(".patch") }.joinToString("\n") { it.readText() }
        assertTrue("the shipped patch carries it", shipped.contains("loopback_only_allowed") && shipped.contains("loopback-only not initialized"))
        assertTrue("and the review's hardening", shipped.contains("int is_connect") && shipped.contains("/dev/socket/") && shipped.contains("setenv(\"PROOT_NO_SECCOMP\""))
    }

    @Test fun noOutlawLaunchPassesTheSalonsOnlyOptions() {
        // 4.6: the only users of these PRoot options (the Salons relay, Postgres, Redis) are gone; the engines never had them.
        val main = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
        val offenders = main.walkTopDown().filter { it.isFile && it.extension == "kt" }.filter { f ->
            val t = f.readText(); listOf("\"--loopback-only\"", "\"--loopback-bind\"", "\"--sysvipc\"").any { it in t }
        }.map { it.name }.toList()
        assertEquals(emptyList<String>(), offenders)
        // Every system call goes through PRoot (no seccomp shortcut), so even io_uring reaches the check: the extension
        // turns PRoot's seccomp filter off itself rather than trusting the launch environment.
        val ext = File(proot, "src/extension/loopback_only/loopback_only.c").readText()
        assertTrue(ext.contains("setenv(\"PROOT_NO_SECCOMP\", \"1\", 1)"))
    }
}
