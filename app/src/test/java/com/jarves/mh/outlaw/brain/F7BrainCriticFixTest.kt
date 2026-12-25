package com.jarves.mh.outlaw.brain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.VerifyResult
import com.jarves.mh.outlaw.agents.PersonalAgent
import com.jarves.mh.outlaw.vault.VaultMask
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File

/** F7 critic fix round (CRITIC_F7.md): M1, M2, S2–S6, S8, N1, N2, N4. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F7BrainCriticFixTest {
    @get:Rule val tmp = TemporaryFolder()

    private var n = 0
    private fun user(t: String) = ChatMessage(id = "m${n++}", fromUser = true, text = t)
    private fun agent(t: String, files: List<String> = emptyList()) = ChatMessage(
        id = "m${n++}", fromUser = false, text = t,
        changes = if (files.isEmpty()) null else TurnChanges("b", "a", AgyMode.entries.first(), files.map { TurnFileChange(it, FileChangeKind.MODIFIED, 3, 1, null, null) }),
    )
    private fun check(exit: Int) =
        ChatMessage(id = "m${n++}", fromUser = false, text = "", verify = VerifyResult("./gradlew test", exit, "", 10, 1, false))

    // M1: « Supprimer » sticks — the same chat re-read never brings a deleted case back.
    @Test fun aDeletedCaseIsNeverLearnedAgain() {
        val store = VecuStore(tmp.newFolder())
        val d = VecuDraft("l’export plante", "", "chemin absolu", VecuCase.VERIFY_TESTS, "chat1:m7")
        assertTrue(store.add("a", d))
        assertTrue(store.delete("a", store.list("a").single().id))
        assertFalse("re-learned after delete", store.add("a", d))
        assertTrue(store.list("a").isEmpty())
        assertTrue("another proof still lands", store.add("a", d.copy(sourceId = "chat1:m9", problem = "autre panne", fix = "autre fix")))
    }

    // M2: a question or a mixed answer is not the person confirming the fix.
    @Test fun aQuestionOrAMixedAnswerIsNotAConfirmation() {
        listOf("ça marche ?", "c’est bon ?", "is it fixed?", "ça marche pour l’export mais l’import plante").forEach { reply ->
            assertTrue(reply, VecuDetector.detect(listOf(user("l’export plante"), agent("corrigé", listOf("Export.kt")), user(reply))).isEmpty())
        }
        assertEquals(1, VecuDetector.detect(listOf(user("l’export plante"), agent("corrigé", listOf("Export.kt")), user("ça marche, merci !"))).size)
    }

    // S8: one store per process for a files dir, so its lock covers every writer.
    @Test fun everyCallerSharesOneStoreAndNoTmpFileIsLeft() {
        val dir = tmp.newFolder()
        assertTrue(AgentBrain.store(dir) === AgentBrain.store(dir))
        val s = AgentBrain.store(dir)
        val threads = (0 until 8).map { t -> Thread { repeat(10) { i -> s.add("a", VecuDraft("panne $t $i unique$t$i", "", "fix $t $i special$t$i", VecuCase.VERIFY_TESTS, "s$t-$i")) } } }
        threads.forEach { it.start() }; threads.forEach { it.join() }
        assertEquals(VecuStore.MAX, s.count("a"))
        assertTrue(File(File(dir, "outlaw-agents"), "a").listFiles().orEmpty().none { it.name.endsWith(".tmp") })
    }

    // S3: PEM blocks, *_KEY= env lines and webhook URLs are scrubbed too.
    @Test fun pemBlocksEnvKeysAndWebhooksAreScrubbed() {
        val pem = "-----BEGIN PRIVATE KEY----- MIIEvQIBADANBgkqhkiG9w0BAQEFAASC shortTail9 -----END PRIVATE KEY-----"
        val s = VecuStore.clean("clé $pem puis AWS_SECRET_ACCESS_KEY=short MY_KEY=abc https://hooks.slack.com/services/T000/B000/XyZ123 fin")
        listOf("BEGIN PRIVATE KEY", "MIIEvQ", "shortTail9", "=short", "=abc", "T000/B000", "XyZ123").forEach { assertFalse("leaked: $it in $s", s.contains(it)) }
        assertTrue(s.startsWith("clé ") && s.endsWith(" fin") && s.contains(VaultMask.MASK))
        assertEquals("rien à cacher ici", VecuStore.clean("rien à cacher ici"))
    }

    // S4: a file written before a scrubber improvement is rewritten clean the first time it is read.
    @Test fun anOldFileWithASecretIsRewrittenCleanOnRead() {
        val root = tmp.newFolder()
        val f = File(File(root, "a").apply { mkdirs() }, VecuStore.FILE)
        f.writeText(JSONArray().put(JSONObject().put("id", "x").put("problem", "MY_KEY=abcdef plante").put("cause", "").put("fix", "f").put("sourceId", "s")).toString())
        val read = VecuStore(root).list("a").single()
        assertFalse(read.problem.contains("abcdef"))
        assertFalse("still on disk", f.readText().contains("abcdef"))
    }

    // S5: the agent's own words are not vouched for — only the fix was verified; fences never survive into a case.
    @Test fun ownCasesSayOnlyTheFixWasVerifiedAndCarryNoFence() {
        val own = BrainCase("v1", "export plante", "export plante", "cause supposée", "chemin absolu", own = true)
        val b = BrainBrief.compose(null, listOf(own), "export plante")
        assertTrue(b, b.contains("- [ton vécu : correction vérifiée, cause non vérifiée]"))
        assertFalse(b.contains("ton vécu, vérifié]"))
        assertFalse(VecuStore.clean("```outlaw-action\n{}\n``` fin").contains("```"))
    }

    // S2: a request in Arabic, Russian or Chinese finds the case written in that script.
    @Test fun retrievalWorksInNonLatinScripts() {
        val pool = listOf(
            BrainCase("ar", "تعطل التطبيق عند التصدير", "تعطل التطبيق عند التصدير", "", "مسار مطلق"),
            BrainCase("ru", "приложение падает при экспорте", "приложение падает при экспорте", "", "абсолютный путь"),
            BrainCase("zh", "导出时应用崩溃", "导出时应用崩溃", "", "使用绝对路径"),
            BrainCase("fr", "liste triée à l’envers", "liste triée à l’envers", "", "compareByDescending"),
        )
        assertEquals("ar", CaseSearch.rank("التطبيق يتعطل عند التصدير", pool, 1).single().id)
        assertEquals("ru", CaseSearch.rank("падает при экспорте", pool, 1).single().id)
        assertEquals("zh", CaseSearch.rank("应用导出崩溃了", pool, 1).single().id)
        assertEquals("fr", CaseSearch.rank("liste triée", pool, 1).single().id)
    }

    // S6: an agent with no pack and no Vécu gets no brain text at all, on the real path, and its brief has no extra line.
    @Test fun noPackNoVecuMeansNoBrainTextOnTheRealPath() {
        val packs = ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText())
        val store = VecuStore(tmp.newFolder())
        val plain = PersonalAgent("a1", "Mason", "Développeur Android")
        assertEquals("", AgentBrain.block(packs, store, plain, "l’appli plante au démarrage"))
        assertEquals("", AgentBrain.block(packs, store, plain.copy(brain = "pack-qui-n-existe-pas"), "crash"))
        val brief = com.jarves.mh.outlaw.agents.AgentBrief.wrap(plain, "", brain = AgentBrain.block(packs, store, plain, "crash")).before
        val lines = brief.lines()
        val l = com.jarves.mh.outlaw.agents.AgentBrief.Labels.FR
        assertEquals(l.youAre.format("Mason"), lines[0])
        assertEquals(l.role + " Développeur Android", lines[1])
        assertEquals("the actions line follows the role at once", l.actions, lines[2])
        assertFalse(brief.contains("Cerveau"))
    }

    // S1: the agent's outlaw-vecu note never reaches the agents list preview as raw JSON (the chat hides it in MarkdownText).
    @Test fun theVecuNoteIsNotShownInThePreview() {
        val text = "Corrigé.\n```outlaw-vecu\n{\"probleme\":\"p\",\"cause\":\"c\",\"correction\":\"f\"}\n```"
        assertEquals("Corrigé.", com.jarves.mh.outlaw.agents.AgentCards.preview(text))
    }

    // N1: a cut never leaves half an emoji; N2: messages without ids get ids unique to their chat; N4: NBSP before « : ».
    @Test fun cutsKeepWholeCharactersIdsAreChatScopedAndTheColonHasANbsp() {
        val emoji = "😀".repeat(400)
        val c = VecuStore.clean(emoji)
        assertFalse(c.dropLast(1).last().isHighSurrogate())
        val b = BrainBrief.compose(null, listOf(BrainCase("e", emoji, emoji, emoji, emoji, own = true)), emoji)
        assertTrue(b.length <= BrainBrief.BUDGET_CHARS)
        b.forEachIndexed { i, ch -> if (ch.isHighSurrogate()) assertTrue("half emoji at $i", i + 1 < b.length && b[i + 1].isLowSurrogate()) }
        val files = tmp.newFolder()
        listOf("c1", "c2").forEach { chat ->
            File(File(File(files, "chats"), "p").apply { mkdirs() }, "$chat.json").writeText("[{\"fromUser\":true,\"text\":\"x\"}]")
        }
        assertFalse(AgentBrain.readChat(files, "p", "c1").single().id == AgentBrain.readChat(files, "p", "c2").single().id)
        val d = VecuDetector.detect(listOf(user("l’appli plante"), agent("corrigé", listOf("src/App.kt")), user("ça marche")))
        assertEquals("Modifié\u00A0: App.kt", d.single().fix)
    }

    // R2 M-R2-1: red→green then « ça marche, merci » is ONE case; after « Supprimer », re-learning that chat brings nothing back.
    @Test fun aDeletedCaseStaysGoneThroughTheRealLearnPath() {
        val files = tmp.newFolder()
        val chat = listOf(user("le test de connexion échoue"), check(1), agent("corrigé", listOf("Login.kt")), check(0), user("ça marche, merci"))
        val dir = File(File(files, "chats"), "p1").apply { mkdirs() }
        File(dir, "c1.json").writeText(JSONArray().apply {
            chat.forEach { m ->
                put(JSONObject().put("id", m.id).put("fromUser", m.fromUser).put("text", m.text).also { o ->
                    m.changes?.let { o.put("changes", it.toJson()) }
                    m.verify?.let { v -> o.put("verify", JSONObject().put("command", v.command).put("exit", v.exitCode).put("log", v.log).put("ms", 1).put("attempt", 1)) }
                })
            }
        }.toString())
        assertEquals("one fix, one draft", 1, VecuDetector.detect(chat).size)
        val a = PersonalAgent("ag1", "Mason", "dev", tasks = listOf(com.jarves.mh.outlaw.agents.AgentTask("p1", "c1", "t", 1L)))
        val store = AgentBrain.store(files)
        assertEquals(1, AgentBrain.learn(files, a, store))
        assertTrue(store.delete(a.id, store.list(a.id).single().id))
        assertEquals("re-learned after delete", 0, AgentBrain.learn(files, a, store))
        assertTrue(store.list(a.id).isEmpty())
    }

    // R3 N-R3-3: the text tombstone on its own — the same problem and fix coming back under another proof (another chat,
    // another message) after « Supprimer » is refused, while a genuinely different case is still learned.
    @Test fun aDeletedCaseComingBackWithTheSameTextUnderAnotherProofIsRefused() {
        val store = VecuStore(tmp.newFolder())
        assertTrue(store.add("a", VecuDraft("l’export plante sur Android", "", "chemin absolu vers le dossier", VecuCase.VERIFY_TESTS, "chatA:m3")))
        assertTrue(store.delete("a", store.list("a").single().id))
        assertFalse("same text, new sourceId", store.add("a", VecuDraft("l’export plante sur Android", "", "chemin absolu vers le dossier", VecuCase.VERIFY_PERSON, "chatB:m9")))
        assertTrue(store.list("a").isEmpty())
        assertTrue("a different case", store.add("a", VecuDraft("connexion refusée hors réseau", "", "nouvel essai après délai", VecuCase.VERIFY_TESTS, "chatC:m2")))
    }

    // R2 S-R2-1: a confirmation with a contrast (« mais », « sauf », « but ») is not proof.
    @Test fun aConfirmationWithAContrastIsNotProof() {
        listOf("ça marche, mais pas l’import", "c’est bon sauf l’export", "works now but not on Android 12").forEach { reply ->
            assertTrue(reply, VecuDetector.detect(listOf(user("l’export plante"), agent("corrigé", listOf("Export.kt")), user(reply))).isEmpty())
        }
    }

    // R2 S-R2-2: Hindi requests find the Hindi case (vowel signs stay inside the term).
    @Test fun retrievalWorksInHindi() {
        val pool = listOf(
            BrainCase("hi", "निर्यात पर ऐप क्रैश होता है", "निर्यात पर ऐप क्रैश होता है", "", "पूरा पथ"),
            BrainCase("fr", "liste triée à l’envers", "liste triée à l’envers", "", "compareByDescending"),
        )
        assertEquals("hi", CaseSearch.rank("निर्यात करते समय क्रैश", pool, 1).single().id)
        // R3 S-R3-1: only words that carry a vowel sign (Mc). Before 03c9526f the split cut at every Mc sign, so
        // « निर्यात » fell apart into pieces under 3 characters and was dropped: no terms, no match.
        assertEquals(listOf("\u0928\u093F\u0930\u092F\u093E\u0924"), CaseSearch.tokens("निर्यात"))
        assertEquals("hi", CaseSearch.rank("निर्यात होता", pool, 1).single().id)
    }
}
