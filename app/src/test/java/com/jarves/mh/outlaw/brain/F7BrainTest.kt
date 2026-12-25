package com.jarves.mh.outlaw.brain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.VerifyResult
import com.jarves.mh.outlaw.agents.AgentBrief
import com.jarves.mh.outlaw.agents.AgentTask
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

/** F7 « Cerveau d’expert »: the shipped packs, retrieval, the bounded block, Vécu capture / scrub / dedupe / cap / delete. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class F7BrainTest {
    @get:Rule val tmp = TemporaryFolder()

    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()) }

    private fun case(id: String, title: String, tags: List<String> = emptyList(), own: Boolean = false) =
        BrainCase(id, title, title, "cause", "fix", tags = tags, own = own)

    // ---- the shipped packs -------------------------------------------------------------------------------------------

    @Test fun theElevenPacksShipWithTheirCasesAndNoThirdPartyQuote() {
        assertEquals(11, packs.size)
        // B4.3: the v2 brains (62–85 real cases each; 4.2 shipped 183 in all).
        assertEquals(775, packs.sumOf { it.cases.size })
        val raw = File("src/main/assets/brain/packs.json").readText()
        assertFalse("third-party quotes are not shipped", raw.contains("\"quote\""))
        assertFalse("per-case licence notes are not shipped", raw.contains("licence_usage"))
        packs.forEach { p ->
            assertTrue(p.slug, p.core.isNotBlank() && p.role.isNotBlank())
            p.cases.forEach { c -> assertTrue(c.id, c.source?.let { it.startsWith("https://") || it.startsWith("http://") } == true) }
        }
        assertTrue(File("src/main/assets/brain/NOTICE.txt").readText().contains("MAS-01"))
    }

    // ---- retrieval ranking -------------------------------------------------------------------------------------------

    @Test fun retrievalPutsTheMatchingRealCaseFirst() {
        val android = ExpertPacks.find(packs, "android-kotlin")!!
        val top = CaseSearch.rank("crash PendingIntent FLAG_IMMUTABLE au passage targetSdk 31", android.cases, 5)
        assertEquals("MAS-01", top.first().id)
    }

    @Test fun retrievalRanksMoreSharedRareTermsHigherAndIgnoresUnrelated() {
        val cases = listOf(
            case("A", "le cache Gradle grossit"),
            case("B", "fuite mémoire du ViewModel à la rotation", tags = listOf("rotation", "viewmodel")),
            case("C", "rotation de l’écran"),
            case("D", "recette de cuisine"),
        )
        val r = CaseSearch.rank("fuite mémoire ViewModel rotation", cases, 5)
        assertEquals(listOf("B", "C"), r.map { it.id })
        assertTrue(CaseSearch.rank("météo", cases, 5).isEmpty())
        assertTrue(CaseSearch.rank("", cases, 5).isEmpty())
        // Accents and case are folded; a plural matches its singular.
        assertEquals("B", CaseSearch.rank("FUITES MEMOIRE", cases, 1).single().id)
    }

    @Test fun retrievalIsDeterministicAndCapped() {
        val cases = (1..12).map { case("X$it", "erreur réseau timeout") }
        val r = CaseSearch.rank("erreur réseau", cases, 5)
        assertEquals((1..5).map { "X$it" }, r.map { it.id })
        assertEquals(r, CaseSearch.rank("erreur réseau", cases, 5))
    }

    // ---- prompt budget cap -------------------------------------------------------------------------------------------

    @Test fun theBrainBlockNeverExceedsItsBudgetForAnyPackAndRequest() {
        val longRequest = "erreur crash test rouge sécurité donnée produit " .repeat(200)
        val hugeVecu = (1..40).map { BrainCase("v$it", "erreur crash test " + "x".repeat(300), "s", "c".repeat(400), "f".repeat(400), own = true) }
        for (p in packs) for (q in listOf("", "crash", longRequest)) {
            val b = BrainBrief.compose(p, hugeVecu, q)
            assertTrue("${p.slug}: ${b.length}", b.length <= BrainBrief.BUDGET_CHARS)
        }
        val b = BrainBrief.compose(packs.first(), emptyList(), "x")
        // B4.3: a v2 pack's method stands in for the core it extends.
        assertTrue(b.contains(packs.first().method.ifBlank { packs.first().core }.take(40)))
    }

    @Test fun theBlockCarriesThreeToFiveRelevantCasesLabelledForWhatTheyAre() {
        val android = ExpertPacks.find(packs, "android-kotlin")!!
        val own = BrainCase("own1", "PendingIntent sans FLAG_IMMUTABLE", "PendingIntent sans FLAG_IMMUTABLE", "", "ajout de FLAG_IMMUTABLE", own = true)
        val b = BrainBrief.compose(android, listOf(own), "crash PendingIntent Android 12 targetSdk dépendances")
        val lines = b.lines().filter { it.startsWith("- [") }
        assertTrue("${lines.size}", lines.size in BrainBrief.MIN_CASES..BrainBrief.MAX_CASES)
        assertTrue(lines.any { it.startsWith("- [ton vécu : correction vérifiée, cause non vérifiée]") })
        assertTrue(lines.any { it.startsWith("- [cas réel emprunté MAS-01]") })
        assertTrue("never claims the borrowed cases as lived", b.contains("ce n’est pas ton vécu"))
        assertEquals("", BrainBrief.compose(null, emptyList(), "crash"))
    }

    @Test fun anAgentWithoutABrainKeepsItsBriefByteForByte() {
        val a = PersonalAgent("a1", "Mason", "Développeur Android")
        assertEquals(AgentBrief.wrap(a, "note"), AgentBrief.wrap(a, "note", brain = ""))
        val withBrain = AgentBrief.wrap(a, "note", brain = "Cerveau X\nméthode\n").before
        assertTrue(withBrain.indexOf("Cerveau X") < withBrain.indexOf(AgentBrief.Labels.FR.actions))
        assertEquals("tâche", AgentBrief.splitComposed(withBrain + "tâche")!!.second)
    }

    // ---- Vécu capture only on a verified fix -------------------------------------------------------------------------

    private var n = 0
    private fun user(t: String) = ChatMessage(id = "m${n++}", fromUser = true, text = t)
    private fun agent(t: String, files: List<String> = emptyList()) = ChatMessage(
        id = "m${n++}", fromUser = false, text = t,
        changes = if (files.isEmpty()) null else TurnChanges("b", "a", AgyMode.entries.first(), files.map { TurnFileChange(it, FileChangeKind.MODIFIED, 3, 1, null, null) }),
    )
    private fun check(exit: Int, log: String = "", timedOut: Boolean = false) =
        ChatMessage(id = "m${n++}", fromUser = false, text = "", verify = VerifyResult("./gradlew test", exit, log, 10, 1, timedOut))

    @Test fun redThenAFixThenGreenIsKept() {
        val d = VecuDetector.detect(listOf(user("ajoute le tri"), agent("fait", listOf("a/Sort.kt")), check(1, "Sorter > sorts FAILED\nexpected:<1> but was:<2>"),
            agent("corrigé\n```outlaw-vecu\n{\"probleme\":\"tri inversé\",\"cause\":\"comparateur à l’envers\",\"correction\":\"compareBy au lieu de compareByDescending\"}\n```", listOf("a/Sort.kt")), check(0)))
        assertEquals(1, d.size)
        assertEquals("tri inversé", d[0].problem)
        assertEquals("comparateur à l’envers", d[0].cause)
        assertEquals(VecuCase.VERIFY_TESTS, d[0].verifiedBy)
    }

    @Test fun withoutTheAgentsWordsTheErrorLineAndTheChangedFilesAreKept() {
        val d = VecuDetector.detect(listOf(user("x"), check(1, "BUILD\nerror: unresolved reference foo"), agent("ok", listOf("src/Foo.kt")), check(0)))
        assertEquals("error: unresolved reference foo", d.single().problem)
        assertTrue(d.single().fix.contains("Foo.kt"))
    }

    @Test fun nothingIsKeptWithoutAVerifiedFix() {
        // red only; green only; red→green with no change between (flaky); a timed-out run is not a verified failure.
        assertTrue(VecuDetector.detect(listOf(user("x"), check(1, "error"), agent("je regarde", listOf("a.kt")))).isEmpty())
        assertTrue(VecuDetector.detect(listOf(user("x"), agent("ok", listOf("a.kt")), check(0))).isEmpty())
        assertTrue(VecuDetector.detect(listOf(user("x"), check(1, "error"), agent("relance"), check(0))).isEmpty())
        assertTrue(VecuDetector.detect(listOf(user("x"), check(1, "", timedOut = true), agent("ok", listOf("a.kt")), check(0))).isEmpty())
        // the agent's own block with no verification is only words
        assertTrue(VecuDetector.detect(listOf(user("x"), agent("```outlaw-vecu\n{\"probleme\":\"p\",\"correction\":\"c\"}\n```", listOf("a.kt")))).isEmpty())
    }

    @Test fun thePersonSayingItWorksAfterAFixIsKeptButNotOtherwise() {
        val ok = VecuDetector.detect(listOf(user("l’appli plante au démarrage"), agent("corrigé", listOf("App.kt")), user("ça marche, merci")))
        assertEquals(VecuCase.VERIFY_PERSON, ok.single().verifiedBy)
        assertEquals("l’appli plante au démarrage", ok.single().problem)
        assertTrue(VecuDetector.detect(listOf(user("l’appli plante"), agent("corrigé", listOf("App.kt")), user("ça marche pas"))).isEmpty())
        assertTrue(VecuDetector.detect(listOf(user("l’appli plante"), agent("essaie de redémarrer"), user("ça marche"))).isEmpty())
        assertTrue(VecuDetector.detect(listOf(user("ajoute un bouton"), agent("fait", listOf("A.kt")), user("c’est bon"))).isEmpty())
    }

    // ---- secret scrubbing --------------------------------------------------------------------------------------------

    private val secrets = listOf(
        "sk-ant-api03-AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
        "ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789",
        "AKIAABCDEFGHIJKLMNOP",
        "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0In0.c2lnbmF0dXJlLXZhbHVl",
        "hunter2hunter2",
        "S3cr3tPassw0rd",
        "deadbeefdeadbeefdeadbeefdeadbeef00",
    )

    @Test fun noSecretEverReachesTheVecuFile() {
        val root = tmp.newFolder()
        val store = VecuStore(root)
        val problem = "401 with Authorization: Bearer ${secrets[3]} and key ${secrets[0]} password=${secrets[4]}"
        val fix = "rotated ${secrets[1]} / ${secrets[2]}; url https://bob:${secrets[5]}@git.example.com; token ${secrets[6]}"
        assertTrue(store.add("a1", VecuDraft(problem, "api_key: ${secrets[6]}", fix, VecuCase.VERIFY_TESTS, "s1")))
        val onDisk = File(File(root, "a1"), VecuStore.FILE).readText()
        secrets.forEach { assertFalse("leaked: $it", onDisk.contains(it)) }
        assertTrue(onDisk.contains(VaultMask.MASK))
        // A file written before (or by hand) is scrubbed when it is read back.
        File(File(root, "a2").apply { mkdirs() }, VecuStore.FILE).writeText(
            JSONArray().put(JSONObject().put("id", "x").put("problem", "key ${secrets[0]}").put("cause", "").put("fix", "f ${secrets[1]}").put("sourceId", "s")).toString(),
        )
        val read = store.list("a2").single()
        secrets.forEach { assertFalse(read.problem.contains(it) || read.fix.contains(it)) }
    }

    // ---- dedupe, cap, delete -----------------------------------------------------------------------------------------

    @Test fun theSameCaseIsKeptOnceAndTheStoreIsCapped() {
        val store = VecuStore(tmp.newFolder(), clock = { n++.toLong() })
        assertTrue(store.add("a", VecuDraft("tri inversé dans la liste", "", "compareBy au lieu de compareByDescending", VecuCase.VERIFY_TESTS, "s1")))
        assertFalse("same proof", store.add("a", VecuDraft("autre chose", "", "autre", VecuCase.VERIFY_TESTS, "s1")))
        assertFalse("nearly the same words", store.add("a", VecuDraft("Tri inversé dans la liste.", "", "compareBy au lieu de compareByDescending", VecuCase.VERIFY_PERSON, "s2")))
        assertEquals(1, store.count("a"))
        repeat(VecuStore.MAX + 5) { i -> store.add("a", VecuDraft("problème numéro $i unique$i", "", "correction $i spéciale$i", VecuCase.VERIFY_TESTS, "p$i")) }
        val all = store.list("a")
        assertEquals(VecuStore.MAX, all.size)
        assertTrue("the oldest go first", all.none { it.sourceId == "s1" } && all.last().sourceId == "p${VecuStore.MAX + 4}")
        assertTrue(all.all { it.problem.length <= VecuStore.FIELD_MAX && it.fix.length <= VecuStore.FIELD_MAX })
    }

    @Test fun aCaseCanBeDeleted() {
        val store = VecuStore(tmp.newFolder())
        store.add("a", VecuDraft("p un", "", "f un", VecuCase.VERIFY_TESTS, "1"))
        store.add("a", VecuDraft("p deux", "", "f deux", VecuCase.VERIFY_TESTS, "2"))
        val first = store.list("a").first()
        assertTrue(store.delete("a", first.id))
        assertEquals(listOf("p deux"), store.list("a").map { it.problem })
        assertFalse(store.delete("a", "nope"))
        assertTrue("an agent's Vécu is its own", store.list("b").isEmpty())
    }

    // ---- end to end: an agent's chat on disk → its Vécu → its next turn ----------------------------------------------

    @Test fun aVerifiedFixInAnAgentsChatIsLearnedOnceAndRetrievedNextTurn() {
        val files = tmp.newFolder()
        val chat = listOf(
            user("le test de connexion échoue"),
            check(1, "LoginTest > rejects FAILED\nAssertionError: expected 401"),
            agent("```outlaw-vecu\n{\"probleme\":\"connexion acceptée sans mot de passe\",\"cause\":\"champ vide non vérifié\",\"correction\":\"refus si le mot de passe est vide\"}\n```", listOf("Login.kt")),
            check(0),
        )
        val dir = File(File(files, "chats"), "p1").apply { mkdirs() }
        File(dir, "c1.json").writeText(JSONArray().apply {
            chat.forEach { m ->
                put(JSONObject().put("id", m.id).put("fromUser", m.fromUser).put("text", m.text).also { o ->
                    m.changes?.let { o.put("changes", it.toJson()) }
                    m.verify?.let { v -> o.put("verify", JSONObject().put("command", v.command).put("exit", v.exitCode).put("log", v.log).put("ms", 1).put("attempt", 1)) }
                })
            }
        }.toString())
        val a = PersonalAgent("ag1", "Mason", "dev", tasks = listOf(AgentTask("p1", "c1", "t", 1L)), brain = "android-kotlin")
        val store = AgentBrain.store(files)
        assertEquals(1, AgentBrain.learn(files, a, store))
        assertEquals(0, AgentBrain.learn(files, a, store))
        val block = AgentBrain.block(packs, store, a, "la connexion accepte un mot de passe vide")
        assertTrue(block, block.contains("[ton vécu : correction vérifiée, cause non vérifiée] problème : connexion acceptée sans mot de passe"))
        assertTrue(block.length <= BrainBrief.BUDGET_CHARS)
    }

    @Test fun theBrainChoiceSurvivesTheAgentStore() {
        val root = tmp.newFolder()
        val s = com.jarves.mh.outlaw.agents.PersonalAgentStore(root)
        val a = s.create("Olivia", "Débogueuse", com.jarves.mh.outlaw.agents.AgentGlyph.BOT, com.jarves.mh.outlaw.agents.AgentHue.INDIGO)
        s.update(a.id) { it.copy(brain = "debogueur") }
        assertEquals("debogueur", s.all().single { it.id == a.id }.brain)
        s.update(a.id) { it.copy(brain = null) }
        assertEquals(null, s.all().single { it.id == a.id }.brain)
    }
}
