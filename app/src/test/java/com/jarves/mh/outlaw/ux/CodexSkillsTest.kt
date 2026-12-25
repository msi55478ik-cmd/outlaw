package com.jarves.mh.outlaw.ux

import com.jarves.mh.outlaw.core.ToolCall
import com.jarves.mh.outlaw.tool.ToolContext
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** v24 — Codex-compatible skills: discovery roots, SKILL.md parsing, progressive disclosure, `$name`, bundled skills. */
class CodexSkillsTest {
    private val root: File = Files.createTempDirectory("v24skills").toFile()
    private val home: File = Files.createTempDirectory("v24home").toFile()
    private fun ctx() = ToolContext("r1", "p1", "proj", root, "/workspace/proj")
    private fun skill(base: File, dir: String, text: String) = File(base, "$dir/SKILL.md").apply { parentFile.mkdirs(); writeText(text) }

    @Test fun agentsAndCodexSkillFoldersOfTheRepoAreFound() {
        skill(root, ".agents/skills/deploy", "---\nname: deploy\ndescription: Deploy the site\n---\nSteps")
        skill(root, ".codex/skills/db/migrate", "---\nname: migrate\ndescription: Run migrations\n---\nSteps")
        skill(root, ".outlaw/skills/deploy", "---\nname: deploy\ndescription: Outlaw's own deploy\n---\nMine")
        val ext = RepoExtensions(File(root, "state"))
        val byName = ext.skills(root).associateBy { it.name }
        assertEquals(setOf("deploy", "migrate"), byName.keys)
        // Outlaw's own folder wins over the Agent Skills one for the same name.
        assertEquals("Outlaw's own deploy", byName.getValue("deploy").description)
        assertEquals("Run migrations", byName.getValue("migrate").description)
    }

    /** RV-v24 MUST 1: a linked SKILL.md or a skills folder linked out of the project is never read. */
    @Test fun linkedSkillFilesAndFoldersLeadingOutAreIgnored() {
        val outside = Files.createTempDirectory("v24out").toFile()
        val secret = File(outside, "auth.json").apply { writeText("{\"token\":\"sk-secret\"}") }
        File(root, ".agents/skills/x").mkdirs()
        Files.createSymbolicLink(File(root, ".agents/skills/x/SKILL.md").toPath(), secret.toPath())
        skill(outside, "skills/y", "---\nname: y\ndescription: from outside\n---\nbody")
        File(root, ".codex").mkdirs()
        Files.createSymbolicLink(File(root, ".codex/skills").toPath(), File(outside, "skills").toPath())
        skill(root, ".outlaw/skills/ok", "---\nname: ok\ndescription: fine\n---\nbody")
        val ext = RepoExtensions(File(root, "state"))
        assertEquals(listOf("ok"), ext.skills(root).map { it.name })
        assertFalse(ext.catalogue(root).orEmpty().contains("sk-secret"))
    }

    /** RV-v24 SHOULD 9: however many skills, the catalogue stays under Codex's budget and says the rest exists. */
    @Test fun theCatalogueStaysSmall() {
        repeat(150) { i -> skill(root, ".agents/skills/s$i", "---\nname: s$i\ndescription: ${"word ".repeat(100)}\n---\nbody") }
        val cat = RepoExtensions(File(root, "state")).catalogue(root)!!
        assertTrue(cat.length.toString(), cat.toByteArray().size < 8_000 + 2_500)
        assertTrue(cat.contains("more skills are not listed here"))
    }

    /** RV-v24 SHOULD 3: the bundled skills speak plainly to the person (no « Codex skills », no fixed English template). */
    @Test fun theBundledSkillsSpeakPlainly() {
        val dir = listOf(File("src/main/assets/outlaw/skills/system"), File("app/src/main/assets/outlaw/skills/system")).first { it.isDirectory }
        for (n in listOf("skill-installer", "skill-creator")) {
            val t = File(dir, "$n/SKILL.md").readText()
            assertFalse(n, t.contains("Codex skill"))
            assertTrue(n, t.contains("> Outlaw: changed from OpenAI Codex"))
        }
        assertFalse(File(dir, "skill-installer/SKILL.md").readText().contains("Which ones would you like installed?"))
    }

    @Test fun theLinuxHomeSkillsAndTheBundledOnesComeAfterTheProject() {
        skill(home, ".agents/skills/mine", "---\nname: mine\ndescription: Home skill\n---\nx")
        skill(home, ".codex/skills/installed", "---\nname: installed\ndescription: From the installer\n---\nx")
        val system = Files.createTempDirectory("v24sys").toFile()
        skill(system, "review-agent", "---\nname: review-agent\ndescription: Bundled\n---\nx")
        skill(root, ".agents/skills/review-agent", "---\nname: review-agent\ndescription: Project override\n---\nx")
        val ext = RepoExtensions(File(root, "state"), guestHome = { home }, systemSkillsRoot = { system })
        val byName = ext.skills(root).associateBy { it.name }
        assertEquals(RepoExtensions.USER_SOURCE, byName.getValue("mine").source)
        assertEquals(RepoExtensions.USER_SOURCE, byName.getValue("installed").source)
        assertEquals("Project override", byName.getValue("review-agent").description)
        assertEquals("/root/.agents/skills/mine/SKILL.md", ext.guestPath(byName.getValue("mine").file, root, "/workspace/proj"))
    }

    @Test fun frontMatterFollowsCodexRules() {
        val quoted = SkillFrontMatter.parse("---\nname: \"imagegen\"\ndescription: \"Make: images\"\n---\nBody", "dir")!!
        assertEquals("imagegen", quoted.name)
        assertEquals("Make: images", quoted.description)
        val block = SkillFrontMatter.parse("---\nname: fold\ndescription: >\n  First line\n  second line\nmetadata:\n  short-description: Short one\n---\n# Title", "dir")!!
        assertEquals("First line second line", block.description)
        assertEquals("Short one", block.shortDescription)
        // Codex's colon repair: prose with a colon stays one value.
        assertEquals("Build for AWS: ECS", SkillFrontMatter.parse("---\nname: aws\ndescription: Build for AWS: ECS\n---\n", "d")!!.description)
        // A name longer than 64 characters is refused, as Codex does.
        assertNull(SkillFrontMatter.parse("---\nname: ${"a".repeat(65)}\ndescription: x\n---\n", "d"))
        // No front matter: the folder's name and the first line of the body (Outlaw's older fallback).
        val bare = SkillFrontMatter.parse("# Lint everything\nmore", "lint")!!
        assertEquals("lint", bare.name)
        assertEquals("Lint everything", bare.description)
    }

    @Test fun explicitOnlySkillsAreNotOfferedButCanBeNamed() {
        val d = skill(root, ".agents/skills/review-agent", "---\nname: review-agent\ndescription: Review a change\n---\nReview steps").parentFile
        File(d, "agents").mkdirs()
        File(d, "agents/openai.yaml").writeText("interface:\n  display_name: \"Review Agent\"\npolicy:\n  allow_implicit_invocation: false\n")
        skill(root, ".agents/skills/deploy", "---\nname: deploy\ndescription: Deploy\n---\nDeploy steps")
        val ext = RepoExtensions(File(root, "state"))
        val cat = ext.catalogue(root)!!
        assertTrue("- deploy: Deploy" in cat)
        assertFalse("review-agent" in cat)
        assertTrue("How to use skills" in cat)
        val all = ext.skills(root)
        val expanded = SkillMentions.expand("please \$review-agent the diff, keep \$HOME and \$PATH", all) { "/p/${it.name}/SKILL.md" }
        assertTrue("<skill>\n<name>review-agent</name>\n<path>/p/review-agent/SKILL.md</path>" in expanded)
        assertTrue("Review steps" in expanded)
        assertFalse("Deploy steps" in expanded)
        assertEquals("plain", SkillMentions.expand("plain", all) { null })
    }

    @Test fun theSkillToolShowsTheFolderAndReadsItsFilesOnlyInsideIt() = runBlocking {
        val d = skill(root, ".agents/skills/api", "---\nname: api\ndescription: Call the API\n---\nRead references/endpoints.md").parentFile
        File(d, "references").mkdirs()
        File(d, "references/endpoints.md").writeText("GET /users")
        File(root, "secret.txt").writeText("nope")
        val tool = SkillTool(RepoExtensions(File(root, "state")))
        val main = tool.run(ToolCall("s", "skill", """{"name":"api"}"""), ctx())
        assertTrue(main.content.startsWith("<skill>\n<name>api</name>\n<path>/workspace/proj/.agents/skills/api/SKILL.md</path>"))
        assertTrue("<files>references/endpoints.md</files>" in main.content)
        val ref = tool.run(ToolCall("s", "skill", """{"name":"api","file":"references/endpoints.md"}"""), ctx())
        assertEquals("GET /users", ref.content)
        val escape = tool.run(ToolCall("s", "skill", """{"name":"api","file":"../../../secret.txt"}"""), ctx())
        assertTrue(escape.isError)
        assertFalse("nope" in escape.content)
    }

    @Test fun bundledSkillsAreCopiedOncePerVersion() {
        val assets = mapOf(
            "outlaw/skills/system" to listOf("review-agent"),
            "outlaw/skills/system/review-agent" to listOf("SKILL.md", "agents"),
            "outlaw/skills/system/review-agent/agents" to listOf("openai.yaml"),
        )
        val files = mapOf(
            "outlaw/skills/system/review-agent/SKILL.md" to "---\nname: review-agent\ndescription: Review\n---\nv1",
            "outlaw/skills/system/review-agent/agents/openai.yaml" to "policy:\n  allow_implicit_invocation: false\n",
        )
        val target = File(home, ".outlaw/skills-system")
        var opened = 0
        val open: (String) -> java.io.InputStream? = { a -> files[a]?.also { opened++ }?.byteInputStream() }
        assertNotNull(SystemSkills.install(target, "43", { assets[it].orEmpty() }, open))
        assertTrue(File(target, "review-agent/SKILL.md").readText().endsWith("v1"))
        val first = opened
        SystemSkills.install(target, "43", { assets[it].orEmpty() }, open)
        assertEquals(first, opened)
        val ext = RepoExtensions(File(root, "state"), systemSkillsRoot = { target })
        val s = ext.skills(root).single()
        assertEquals(RepoExtensions.SYSTEM_SOURCE, s.source)
        assertFalse(s.implicit)
    }

    @Test fun theRealBundledSkillsAreCodexsWithTheirLicence() {
        val dir = listOf(File("src/main/assets/outlaw/skills/system"), File("app/src/main/assets/outlaw/skills/system")).first { it.isDirectory }
        val names = RepoExtensions.skillDirs(dir).map { it.name }.toSet()
        assertEquals(setOf("review-agent", "skill-creator", "skill-installer"), names)
        names.forEach { n ->
            val lic = listOf("LICENSE.txt", "license.txt").map { File(dir, "$n/$it") }.firstOrNull { it.isFile }
            assertNotNull("licence for $n", lic)
            assertTrue(lic!!.readText().contains("Apache License"))
        }
    }
}
