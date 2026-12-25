package com.jarves.mh.runtime

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * S1 code review #7 and #8: PRoot's --loopback-bind rewrite, compiled and run on this host (the rewrite is the pure
 * header the extension includes), and the option fails closed when the extension cannot start.
 */
class S1LoopbackBindTest {
    private val proot = listOf(File("../third_party/proot"), File("third_party/proot")).first { File(it, "src").isDirectory }
    private val header = File(proot, "src/extension/loopback_bind/loopback_bind_rewrite.h")

    @Test fun theRewriteCoversEveryWildcardAndNothingElse() {
        assertTrue("missing $header", header.isFile)
        val dir = Files.createTempDirectory("lb").toFile()
        val test = File(dir, "t.c")
        test.writeText(
            """
            #include <stdio.h>
            #include <arpa/inet.h>
            #include "${header.absolutePath}"
            static int v4(const char *in, const char *want) {
                struct sockaddr_storage s; memset(&s, 0, sizeof s);
                struct sockaddr_in *a = (struct sockaddr_in *) &s; a->sin_family = AF_INET; inet_pton(AF_INET, in, &a->sin_addr);
                loopback_bind_rewrite(&s, sizeof(struct sockaddr_in));
                char out[64]; inet_ntop(AF_INET, &a->sin_addr, out, sizeof out);
                if (strcmp(out, want)) { printf("v4 %s -> %s, want %s\n", in, out, want); return 1; } return 0;
            }
            static int v6(const char *in, const char *want) {
                struct sockaddr_storage s; memset(&s, 0, sizeof s);
                struct sockaddr_in6 *a = (struct sockaddr_in6 *) &s; a->sin6_family = AF_INET6; inet_pton(AF_INET6, in, &a->sin6_addr);
                loopback_bind_rewrite(&s, sizeof(struct sockaddr_in6));
                char out[64]; inet_ntop(AF_INET6, &a->sin6_addr, out, sizeof out);
                if (strcmp(out, want)) { printf("v6 %s -> %s, want %s\n", in, out, want); return 1; } return 0;
            }
            int main(void) {
                int bad = 0;
                bad += v4("0.0.0.0", "127.0.0.1");
                bad += v4("192.168.1.20", "192.168.1.20");
                bad += v4("127.0.0.1", "127.0.0.1");
                bad += v6("::", "::1");
                bad += v6("::ffff:0.0.0.0", "::ffff:127.0.0.1");
                bad += v6("::ffff:10.0.0.7", "::ffff:10.0.0.7");
                bad += v6("fe80::1", "fe80::1");
                /* Too short for its family: left alone. */
                struct sockaddr_storage s; memset(&s, 0, sizeof s); s.ss_family = AF_INET;
                if (loopback_bind_rewrite(&s, 4) != 0) { printf("short sockaddr rewritten\n"); bad++; }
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

    @Test fun theOptionFailsClosedWhenTheExtensionCannotStart() {
        val cli = File(proot, "src/cli/proot.c").readText()
        val handler = cli.substringAfter("static int handle_option_loopback_bind").substringBefore("\n}\n")
        assertTrue(handler, Regex("if \\(status < 0\\)[^}]*return -1;", RegexOption.DOT_MATCHES_ALL).containsMatchIn(handler))
        val patch = listOf(File("../scripts/proot-patches"), File("scripts/proot-patches")).first { it.isDirectory }
        val shipped = patch.listFiles().orEmpty().filter { it.name.endsWith(".patch") }.joinToString("\n") { it.readText() }
        assertTrue("the shipped patch carries the v4-mapped case", shipped.contains("IN6_IS_ADDR_V4MAPPED"))
        assertTrue("the shipped patch fails closed", shipped.contains("loopback-bind not initialized") && shipped.contains("return -1;"))
    }
}
