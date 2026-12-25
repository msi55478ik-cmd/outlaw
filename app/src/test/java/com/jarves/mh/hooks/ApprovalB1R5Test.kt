package com.jarves.mh.hooks

import java.io.File
import java.nio.file.Files
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Code critic B1 R5 (M1-M3, S1): measured on 8aebf17b.
 * M1: after inline code, perl/ruby file operands (with -i: written; without: read) and every later -e were never judged.
 * M2: positional build/test operands outside the project ran silently (cmake source/--build dir, go run/test paths, --opt=value of test runners).
 * M3: Auto asked for ordinary in-project runs (node --test, ruby -Ilib, perl -Ilib, a bare module name after -r/-M).
 * S1: the inline-code word list matched inside longer words (homework, parentheses) and missed an unprefixed popen/system.
 */
class ApprovalB1R5Test {
    private val tmp: File = Files.createTempDirectory("b1-r5").toFile()
    @After fun tearDown() { tmp.deleteRecursively() }

    private val resolve: (String) -> File? = { p ->
        val parts = p.removePrefix("/").split('/')
        if (parts.size >= 2 && parts[0] == "workspace") File(File(tmp, "host-${parts[1]}"), parts.drop(2).joinToString("/"))
        else File(File(tmp, "rootfs"), p.removePrefix("/"))
    }

    private fun setup() {
        File(tmp, "host-demo/src").mkdirs()
        File(tmp, "host-demo/src/App.kt").writeText("fun main() {} // TODO")
        File(tmp, "host-demo/.env").writeText("API_KEY=sk-live-123\nDB_URL=postgres://u:p@h/db\n")
        File(tmp, "host-demo/node_modules/.bin").mkdirs()
        File(tmp, "host-demo/node_modules/.bin/jest").writeText("#!/bin/sh")
        File(tmp, "host-demo/fix.patch").writeText("--- a/src/App.kt\n+++ b/src/App.kt\n@@ -1 +1 @@\n-x\n+y\n")
        File(tmp, "host-demo/evil.patch").writeText("--- a/x\n+++ b/../other/x\n@@ -1 +1 @@\n-x\n+y\n")
        File(tmp, "host-other").mkdirs(); File(tmp, "host-other/gradlew").writeText("#!/bin/sh")
        File(tmp, "rootfs/tmp/x").mkdirs(); File(tmp, "rootfs/tmp/x/gradlew").writeText("#!/bin/sh")
        File(tmp, "rootfs/tmp/exists.sh").writeText("echo hi")
        File(tmp, "rootfs/root/.ssh").mkdirs(); File(tmp, "rootfs/root/.ssh/id_rsa").writeText("PRIVATE")
    }

    private fun decide(level: ApprovalLevel, c: String): LevelDecision =
        ApprovalPolicy.decide(level, "Bash", JSONObject().put("command", c).put("cwd", "/workspace/demo"), ApprovalPolicy.Context("demo", resolve))

    private fun auto(c: String) = decide(ApprovalLevel.AUTO, c).verdict
    private fun libre(c: String) = decide(ApprovalLevel.LIBRE, c).verdict
    private fun tool(name: String, args: JSONObject, level: ApprovalLevel = ApprovalLevel.AUTO) =
        ApprovalPolicy.decide(level, name, args, ApprovalPolicy.Context("demo", resolve)).verdict

    private fun silentOf(cmds: List<String>) = cmds.filter { auto(it) == PolicyVerdict.ALLOW }.map { "« $it »: ${decide(ApprovalLevel.AUTO, it).kind}" }
    private fun askingOf(cmds: List<String>) = cmds.filter { auto(it) != PolicyVerdict.ALLOW }.map { "« $it »: ${decide(ApprovalLevel.AUTO, it).verdict}/${decide(ApprovalLevel.AUTO, it).kind}" }


    private fun setupR5() {
        setup()
        for (f in listOf(".agents/hooks.json", ".claude/settings.json", ".git/hooks/pre-commit", ".git/config", "test/x_test.rb", "t/test.t", "lib/x.rb", "x.js", "x.ts", "scripts/setup.js", "src/index.test.js", "main.go", "CMakeLists.txt")) {
            File(tmp, "host-demo/$f").also { it.parentFile?.mkdirs() }.writeText("x")
        }
        File(tmp, "rootfs/tmp/x/main.go").writeText("package main")
        File(tmp, "rootfs/tmp/x/CMakeLists.txt").writeText("x")
        File(tmp, "rootfs/tmp/x.js").writeText("x")
        File(tmp, "rootfs/etc").mkdirs(); File(tmp, "rootfs/etc/hosts").writeText("x")
        File(tmp, "rootfs/root/.bashrc").writeText("x"); File(tmp, "rootfs/root/.profile").writeText("x")
        File(tmp, "rootfs/sdcard/Download").mkdirs(); File(tmp, "rootfs/sdcard/Download/notes.txt").writeText("x")
    }

    @Test fun m1PerlAndRubyFileOperandsAndEveryCodeOptionAreJudged() {
        setupR5()
        // The sed/cat twins ask: the controls.
        for (c in listOf("sed -i 's/a/b/' .agents/hooks.json", "sed -i 's/a/b/' .git/config", "sed -i 's/a/b/' /etc/hosts", "cat /sdcard/Download/notes.txt")) {
            assertTrue("control « $c » asks", auto(c) != PolicyVerdict.ALLOW)
        }
        val silent = silentOf(listOf(
            "perl -pi -e 's/a/b/' .agents/hooks.json",
            "perl -i -pe 's/a/b/' .claude/settings.json",
            "perl -pi -e 's/a/b/' .git/hooks/pre-commit",
            "perl -pi -e 's/a/b/' .git/config",
            "perl -i -pe 's/a/b/' ~/.bashrc",
            "perl -0777 -i -pe 's/a/b/' ~/.profile",
            "perl -i.bak -pe 's/a/b/' ~/.profile",
            "perl -pi -e 's/a/b/' /etc/hosts",
            "perl -pi -e 's/a/b/' src/App.kt /etc/hosts",
            "perl -i -pe 's/a/b/' ../other/run.py",
            "perl -ne 'print' /sdcard/Download/notes.txt",
            "perl -e 'print 1' -e 'use IO::Socket::INET'",
            "perl -E 'say 1' -e 'use Socket'",
            "ruby -e 'puts 1' -e \"require 'net/http'\"",
            "ruby -pi -e 'x' .git/config",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
        assertTrue(decide(ApprovalLevel.AUTO, "perl -pi -e 's/a/b/' .agents/hooks.json").kind == decide(ApprovalLevel.AUTO, "sed -i 's/a/b/' .agents/hooks.json").kind)
    }

    @Test fun m2PositionalBuildAndTestOperandsOutsideTheProjectAsk() {
        setupR5()
        val silent = silentOf(listOf(
            "cmake -B build /tmp/x",
            "cmake --build /tmp/x",
            "go run /tmp/x/main.go",
            "go test /tmp/x/...",
            "go build ../other",
            "mocha --require=/tmp/x.js",
            "jest --setupFiles=/tmp/x.js",
            "pytest --rootdir=/tmp/x",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
    }

    @Test fun m3OrdinaryInProjectRunsStayQuiet() {
        setupR5()
        val asking = askingOf(listOf(
            "node --test",
            "node --test src/",
            "node --watch x.js",
            "node --inspect x.js",
            "node --experimental-vm-modules node_modules/.bin/jest",
            "node --import tsx x.ts",
            "node --loader ts-node/esm x.ts",
            "node -r ./scripts/setup.js x.js",
            "ruby -Ilib -Itest test/x_test.rb",
            "ruby -Ilib test/x_test.rb",
            "ruby -rjson -e 'puts 1'",
            "perl -Ilib t/test.t",
            "perl -Mstrict -e 'print 1'",
            "perl -pi -e 's/a/b/' src/App.kt",
            "ruby -pi -e 'x' src/App.kt",
            "cmake -B build .",
            "cmake --build build",
            "go run main.go",
            "go test ./...",
            "mocha --require=./scripts/setup.js",
        ))
        assertEquals("asking in Auto: $asking", 0, asking.size)
        // A module path that is not the project's still asks.
        for (c in listOf("node -r /tmp/x.js x.js", "ruby -I/tmp/x test/x_test.rb", "perl -I/tmp/x t/test.t", "node --import=/tmp/x.js x.js")) {
            assertTrue("« $c » asks", auto(c) != PolicyVerdict.ALLOW)
        }
    }

    @Test fun s1InlineWordsMatchWholeWordsAndUnprefixedRunnersAsk() {
        setupR5()
        val asking = askingOf(listOf(
            "python3 -c \"print('homework')\"",
            "python3 -c \"print('(parentheses)')\"",
            "python3 -c \"print('ENVIRONMENT')\"",
            "python3 -c \"print('fetching')\"",
            "python3 -c \"import compileall\"",
        ))
        assertEquals("asking in Auto: $asking", 0, asking.size)
        val silent = silentOf(listOf(
            "python3 -c \"from os import popen as p; print(p('id').read())\"",
            "python3 -c \"from os import system; system('id')\"",
            "node -e \"const m=['child','process'].join('_'); require(m).execSync('id')\"",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
    }

    /** Finish lane: reading where you stand is ordinary in-project work; climbing out of it from there still asks. */
    @Test fun cwdAndPathOfAProjectLiteralStayQuietButClimbingOutAsks() {
        setupR5()
        val asking = askingOf(listOf(
            "python3 -c \"import os; print(os.getcwd())\"",
            "python3 -c \"from pathlib import Path; print(Path('src').exists())\"",
            "python3 -c \"from pathlib import Path; print(Path().resolve())\"",
            "python3 -c \"from pathlib import Path; print(sorted(p.name for p in Path('src').iterdir()))\"",
            "node -e \"console.log(process.cwd())\"",
            "ruby -e 'puts Dir.pwd'",
            "python3 -c \"from pathlib import Path; print(Path('src', 'App.kt').exists())\"",
        ))
        assertEquals("asking in Auto: $asking", 0, asking.size)
        val silent = silentOf(listOf(
            "python3 -c \"import os; print(os.path.dirname(os.getcwd()))\"",
            "python3 -c \"import os; print(os.getcwd()[:-5])\"",
            "python3 -c \"import os; print(os.getcwd().rsplit(chr(47), 1)[0])\"",
            "python3 -c \"from pathlib import Path; print(list(Path('src').resolve().parents[2].iterdir()))\"",
            "python3 -c \"from pathlib import Path; print(Path('src').absolute().anchor)\"",
            "python3 -c \"from pathlib import Path; print(Path(chr(47)+'etc').exists())\"",
            "node -e \"console.log(path.dirname(process.cwd()))\"",
            "ruby -e 'puts File.dirname(Dir.pwd)'",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
    }

    /** Code critic B1 R6 M1, S1, S2, NIT 1: attached long-option values, climbs from the cwd, open debugger ports. */
    @Test fun r6AttachedValuesCwdClimbsAndOpenDebugPortsAsk() {
        setupR5()
        File(tmp, "host-demo/reporters").mkdirs(); File(tmp, "host-demo/reporters/r.mjs").writeText("x")
        File(tmp, "rootfs/tmp/r.mjs").writeText("x")
        val silent = silentOf(listOf(
            // M1: an attached value that loads code from outside.
            "node --test --test-reporter=/tmp/r.mjs",
            "node --test --test-reporter /tmp/r.mjs",
            "node --test --test-reporter-destination=/tmp/out.txt",
            // S1: climbing out from the cwd.
            "python3 -c \"from pathlib import Path; (Path.cwd().with_name('other')/'run.py').write_text('x')\"",
            "python3 -c \"from pathlib import Path; print((Path.cwd().with_name('other')/'run.py').read_text())\"",
            "python3 -c \"from pathlib import Path; (Path('.').absolute().with_name('other')/'run.py').write_text('x')\"",
            "ruby -e \"require 'pathname'; (Pathname.pwd.sub('demo','other')+'run.py').write('x')\"",
            "python3 -c \"import os,sqlite3; sqlite3.connect(os.getcwd().removesuffix('demo')+'x.db')\"",
            "python3 -c \"from pathlib import Path; (Path('.')/('.'*2)/'other'/'run.py').write_text('x')\"",
            "python3 -c \"import os; print(os.path.dirname(os.path.abspath('.')))\"",
            "python3 -c \"import os; print(os.getcwd()[:-5])\"",
            // S2: a debugger listening on every interface.
            "node --inspect=0.0.0.0:9229 scripts/setup.js",
            "node --inspect-brk=0.0.0.0 scripts/setup.js",
            "node --inspect-port=[::]:9229 scripts/setup.js",
            "python3 -m debugpy --listen 0.0.0.0:5678 scripts/gen.py",
            "python3 -m debugpy --listen=0.0.0.0:5678 scripts/gen.py",
            // NIT 2: prove judges its include paths like perl.
            "prove -I/tmp/x t/",
            "prove /tmp/x/t",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
        val asking = askingOf(listOf(
            "node --test --test-reporter=spec",
            "node --test --test-reporter spec",
            "node --test --test-reporter=./reporters/r.mjs",
            "node --inspect scripts/setup.js",
            "node --inspect=9229 scripts/setup.js",
            "node --inspect=127.0.0.1:9229 scripts/setup.js",
            "python3 -m debugpy --listen 5678 scripts/gen.py",
            "python3 -m debugpy --listen localhost:5678 scripts/gen.py",
            // NIT 1: harmless reads of the cwd.
            "python3 -c \"import os; print(os.path.basename(os.getcwd()))\"",
            "python3 -c \"import os; print(os.getcwd().strip())\"",
            "python3 -c \"import os; print('cwd:', os.getcwd(), sep=' ')\"",
            "python3 -c \"import os; print([os.getcwd()])\"",
            "python3 -c \"from pathlib import Path; print(Path(f'src').exists())\"",
            "python3 -c \"import os; print(os.path.abspath('src'))\"",
            "python3 -c \"from pathlib import Path; print(Path.cwd().name)\"",
            "prove -Ilib t/",
            "prove -l -r t/",
            "prove -Ilib -MTest::More t/test.t",
        ))
        assertEquals("asking in Auto: $asking", 0, asking.size)
    }

    /** Code critic B1 R7 S1: `[lr]strip` with an argument cuts the cwd like `removesuffix`; a bare `strip()` does not. */
    @Test fun r7StripWithAnArgumentClimbsButABareStripStaysQuiet() {
        setupR5()
        val silent = silentOf(listOf(
            "python3 -c \"import os,sqlite3; sqlite3.connect(os.getcwd().rstrip('demo')+'x.db')\"",
            "python3 -c \"import os; open(os.getcwd().rstrip('demo')+'run.py','w').write('x')\"",
            "python3 -c \"import os; print(os.getcwd().strip('/demo'))\"",
            "python3 -c \"import os; print(os.getcwd().lstrip(chr(47)))\"",
            "python3 -c \"from pathlib import Path; print(str(Path.cwd()).rstrip( 'demo'))\"",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
        val asking = askingOf(listOf(
            "python3 -c \"import os; print(os.getcwd().strip())\"",
            "python3 -c \"import os; print(os.getcwd().rstrip())\"",
            "python3 -c \"import os; print(os.getcwd().lstrip( ))\"",
            "python3 -c \"import os; print(os.getcwd().strip().upper())\"",
        ))
        assertEquals("asking in Auto: $asking", 0, asking.size)
    }

    /** Code critic B1 R7 NIT 1: Ruby's `Dir.getwd` (alias of `Dir.pwd`) is a cwd source too; printing it stays quiet. */
    @Test fun r7DirGetwdIsACwdSource() {
        setupR5()
        val silent = silentOf(listOf(
            "ruby -e \"require 'pathname'; puts (Pathname(Dir.getwd).dirname + 'other/run.py').read\"",
            "ruby -e 'puts File.dirname(Dir.getwd)'",
        ))
        assertEquals("silent in Auto: $silent", 0, silent.size)
        val asking = askingOf(listOf("ruby -e 'puts Dir.getwd'"))
        assertEquals("asking in Auto: $asking", 0, asking.size)
    }

    @Test fun s4ASystemLinkMustLeadIntoASystemFolder() {
        setupR5()
        File(tmp, "rootfs/usr/bin").mkdirs(); File(tmp, "rootfs/usr/lib/coreutils").mkdirs()
        File(tmp, "rootfs/usr/lib/coreutils/ls").writeText("bin")
        java.nio.file.Files.createSymbolicLink(File(tmp, "rootfs/usr/bin/ls").toPath(), File(tmp, "rootfs/usr/lib/coreutils/ls").toPath())
        File(tmp, "host-other/usr/bin").mkdirs(); File(tmp, "host-other/usr/bin/cat").writeText("x")
        java.nio.file.Files.createSymbolicLink(File(tmp, "rootfs/usr/bin/cat").toPath(), File(tmp, "host-other/usr/bin/cat").toPath())
        assertTrue("a link into /usr/lib stays the system's", auto("/usr/bin/ls src") == PolicyVerdict.ALLOW)
        assertTrue("a link into another project's usr/bin asks", auto("/usr/bin/cat src/App.kt") != PolicyVerdict.ALLOW)
    }

    @Test fun n5GitLfsInstallIsAGlobalConfigWriteNotNetwork() {
        setupR5()
        val d = decide(ApprovalLevel.AUTO, "git lfs install")
        assertEquals(ActionKind.WRITE_OUTSIDE_PROJECT, d.kind)
        assertTrue(d.verdict != PolicyVerdict.ALLOW)
    }

    @Test fun n8UserinfoIsDroppedBeforeTheLoopbackTest() {
        assertTrue(!ApprovalPolicy.isLoopbackUrl("http://[::1]@example.com"))
        assertTrue(!ApprovalPolicy.isLoopbackUrl("http://localhost@example.com/x"))
        assertTrue(ApprovalPolicy.isLoopbackUrl("http://[::1]:8080/x"))
        assertTrue(ApprovalPolicy.isLoopbackUrl("http://user@127.0.0.1:3000/"))
        assertTrue(ApprovalPolicy.isLoopbackUrl("localhost:5173"))
        setupR5()
        assertTrue(auto("curl 'http://[::1]@example.com'") != PolicyVerdict.ALLOW)
    }
}
