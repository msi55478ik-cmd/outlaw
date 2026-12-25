package com.jarves.mh.outlaw.brain

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jarves.mh.harness.AgyMode
import com.jarves.mh.harness.FileChangeKind
import com.jarves.mh.harness.TurnChanges
import com.jarves.mh.harness.TurnFileChange
import com.jarves.mh.model.ChatMessage
import com.jarves.mh.model.VerifyResult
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

/**
 * v25 « vrais cerveaux » + experts' brains (Guest 2026-10-31: built beside the 0.2): lessons kept only with an outside
 * proof, scrubbed, merged, forgettable; the layout each trade's exam kept (worked example + same-trade checklist); the
 * invented lives shown in the Mémoire; the pack's rules out of the Mémoire.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class V25BrainsTest {
    @get:Rule val tmp = TemporaryFolder()
    private val packs: List<ExpertPack> by lazy { ExpertPacks.parse(File("src/main/assets/brain/packs.json").readText()) }
    private val kits: Map<String, ExpertKit> by lazy { ExpertKits.parse(File("src/main/assets/brain/expert.json").readText()) }

    private var n = 0
    private fun user(t: String) = ChatMessage(id = "m${n++}", fromUser = true, text = t)
    private fun agent(t: String, files: List<String> = emptyList()) = ChatMessage(
        id = "m${n++}", fromUser = false, text = t,
        changes = if (files.isEmpty()) null else TurnChanges("b", "a", AgyMode.entries.first(), files.map { TurnFileChange(it, FileChangeKind.MODIFIED, 3, 1, null, null) }),
    )
    private fun check(exit: Int, log: String = "") = ChatMessage(id = "m${n++}", fromUser = false, text = "", verify = VerifyResult("./gradlew test", exit, log, 10, 1, false))
    private fun lecon(l: String, marche: String = "", rate: String = "") =
        "fini\n```outlaw-lecon\n" + JSONObject().put("lecon", l).put("ce_qui_a_marche", marche).put("ce_qui_a_rate", rate) + "\n```"

    private var now = 1_000_000_000_000L
    private fun store() = LessonStore(tmp.newFolder(), clock = { now })
    private fun draft(l: String, src: String, proof: String = Lesson.PROOF_TESTS, kind: String = Lesson.KIND_REUSSITE, recit: String = "") =
        LessonDraft(kind, l, recit, proof, src)

    // ---- (b) the learning loop: only proven lessons -------------------------------------------------------------------

    @Test fun aLessonNeedsAnOutsideProof() {
        val words = lecon("Toujours compter les lignes avant et après chaque jointure", marche = "comptage avant/après")
        // Words alone: nothing.
        assertTrue(LessonDetector.detect(listOf(user("x"), agent(words, listOf("a.py")))).isEmpty())
        // A proof with no words: nothing (the Vécu still keeps the fix).
        assertTrue(LessonDetector.detect(listOf(user("x"), check(1, "error: boom"), agent("ok", listOf("a.py")), check(0))).isEmpty())
        // A flaky green with no change between: nothing.
        assertTrue(LessonDetector.detect(listOf(user("x"), check(1, "error"), agent(words), check(0))).isEmpty())
        // Red → change → green: kept, proven by the tests.
        val t = LessonDetector.detect(listOf(user("corrige le rapport"), check(1, "AssertionError: 31077 != 18412"), agent(words, listOf("rapport.py")), check(0)))
        assertEquals(Lesson.PROOF_TESTS, t.single().preuve)
        assertEquals(Lesson.KIND_REUSSITE, t.single().kind)
        assertEquals("comptage avant/après", t.single().recit)
        // The person says it works after a change to what they reported: kept, proven by the person.
        val p = LessonDetector.detect(listOf(user("l’export plante"), agent(lecon("Fermer le fichier avant de le renommer sur Android"), listOf("Export.kt")), user("ça marche, merci")))
        assertEquals(Lesson.PROOF_PERSON, p.single().preuve)
        assertEquals("l’export plante", p.single().recit)
    }

    @Test fun theAgentsOwnMistakeIsAnErrorLesson() {
        val chat = listOf(
            user("ajoute le tri par date"), agent("fait", listOf("Sort.kt")),
            user("ça plante quand la liste est vide"),
            agent(lecon("Tester la liste vide avant de trier par date", rate = "j’ai trié sans tester la liste vide"), listOf("Sort.kt")),
            user("c’est bon, ça marche"),
        )
        val d = LessonDetector.detect(chat).single()
        assertEquals(Lesson.KIND_ERREUR, d.kind)
        assertEquals("j’ai trié sans tester la liste vide", d.recit)
        // The same complaint with no change of the agent's before it is not its mistake.
        val notMine = LessonDetector.detect(listOf(user("ça plante quand la liste est vide"), agent(lecon("Tester la liste vide avant de trier par date"), listOf("Sort.kt")), user("ça marche")))
        assertEquals(Lesson.KIND_REUSSITE, notMine.single().kind)
    }

    @Test fun theLessonBlockAlsoFillsTheVecuAndIsReadByTheOldDetector() {
        val block = "```outlaw-lecon\n{\"lecon\":\"Vérifier le mot de passe vide côté serveur\",\"probleme\":\"connexion acceptée sans mot de passe\",\"cause\":\"champ vide non vérifié\",\"correction\":\"refus si vide\"}\n```"
        val v = VecuDetector.detect(listOf(user("x"), check(1, "error"), agent(block, listOf("Login.kt")), check(0))).single()
        assertEquals("connexion acceptée sans mot de passe", v.problem)
        assertEquals("champ vide non vérifié", v.cause)
    }

    @Test fun theStoreScrubsOnWriteAndOnRead() {
        val s = store()
        assertEquals(LessonStore.Outcome.ADDED, s.propose("a", draft("Le jeton ghp_ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789 va dans la config locale, écrire à bob@example.com", "m1",
            recit = "copié depuis /sdcard/Download/cles.txt, IBAN FR76 3000 6000 0112 3456 7890 189")))
        val l = s.list("a").single()
        assertFalse(l.lecon, l.lecon.contains("ghp_") || l.lecon.contains("bob@example.com"))
        assertFalse(l.recit, l.recit.contains("/sdcard") || l.recit.contains("3000 6000"))
        assertTrue(l.lecon.contains(VaultMask.MASK))
        // A file written before the scrubber knew a shape is cleaned when read, and rewritten.
        val dir = tmp.newFolder()
        val f = File(File(dir, "a"), LessonStore.FILE).apply { parentFile!!.mkdirs() }
        f.writeText(JSONObject().put("lessons", JSONArray().put(JSONObject().put("id", "x").put("lecon", "Appeler l’API avec Bearer abcdefghijklmnopqrstuvwxyz123456 toujours").put("recit", ""))).toString())
        val read = LessonStore(dir).list("a").single()
        assertFalse(read.lecon.contains("abcdefghijklmnop"))
        assertFalse(f.readText().contains("abcdefghijklmnop"))
    }

    @Test fun theStoreRefusesMergesReplacesAndForgets() {
        val s = store()
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("corrigé main.py", "m0")))
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Lancer npm install sans demander pour aller plus vite", "m1")))
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Toujours compter les lignes après la jointure adherent", "m2", proof = "modele")))
        assertEquals(LessonStore.Outcome.ADDED, s.propose("a", draft("Toujours compter les lignes avant et après la jointure sur adherent_id", "m3")))
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Autre chose de très différent ici", "m3")))
        assertEquals(LessonStore.Outcome.MERGED, s.propose("a", draft("Compter les lignes avant et après chaque jointure adherent_id", "m4", kind = Lesson.KIND_ERREUR)))
        val merged = s.list("a").single()
        assertEquals(2, merged.confirmations)
        assertEquals(Lesson.KIND_ERREUR, merged.kind)
        assertEquals(LessonStore.Outcome.REPLACED, s.propose("a", draft("Ne pas compter les lignes après la jointure adherent_id, trop lent", "m5")))
        assertTrue(s.list("a").single().lecon.startsWith("Ne pas"))
        // Forgotten: never back from the same proof, nor from nearly the same words.
        val id = s.list("a").single().id
        assertTrue(s.forget("a", id))
        assertTrue(s.list("a").isEmpty())
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Ne pas compter les lignes après la jointure adherent_id, trop lent", "m9")))
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Une leçon toute neuve sur les dates ISO", "m5")))
        // Learning off: nothing is kept; the switch is remembered.
        s.setLearning("a", false)
        assertFalse(s.learning("a"))
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("Importer les codes postaux en texte avec dtype str", "m10")))
        s.setLearning("a", true)
        assertEquals(LessonStore.Outcome.ADDED, s.propose("a", draft("Importer les codes postaux en texte avec dtype str", "m10")))
    }

    @Test fun theStoreIsCappedAndCountsTheWeek() {
        val s = store()
        repeat(LessonStore.MAX_KEPT + 5) { i ->
            now += 1_000
            assertEquals(LessonStore.Outcome.ADDED, s.propose("a", draft("leçon numéro alpha$i bravo$i charlie$i delta$i", "m$i")))
        }
        assertEquals(LessonStore.MAX_KEPT, s.list("a").size)
        assertFalse("the oldest went to the archive", s.list("a").any { it.lecon.contains("alpha0 ") })
        assertEquals(LessonStore.MAX_KEPT, s.learnedThisWeek("a"))
        now += 8L * 86_400_000L
        assertEquals(0, s.learnedThisWeek("a"))
        s.hideSouvenir("a", "android-kotlin/MAS-S01")
        assertEquals(setOf("android-kotlin/MAS-S01"), s.hiddenSouvenirs("a"))
        assertEquals(LessonStore.MAX_KEPT, s.list("a").size)
    }

    private fun writeChat(files: File, chatId: String, chat: List<ChatMessage>) {
        val dir = File(File(files, "chats"), "p1").apply { mkdirs() }
        File(dir, "$chatId.json").writeText(JSONArray().apply {
            chat.forEach { m ->
                put(JSONObject().put("id", m.id).put("fromUser", m.fromUser).put("text", m.text).also { o ->
                    m.changes?.let { o.put("changes", it.toJson()) }
                    m.verify?.let { v -> o.put("verify", JSONObject().put("command", v.command).put("exit", v.exitCode).put("log", v.log).put("ms", 1).put("attempt", 1)) }
                })
            }
        }.toString())
    }

    private fun provenChat(l: String) = listOf(user("la connexion accepte un mot de passe vide"), check(1, "AssertionError: login accepted"),
        agent(lecon(l), listOf("Login.kt")), check(0))

    @Test fun learnKeepsTheLessonOfATaskChatAndTheBriefCarriesIt() {
        val files = tmp.newFolder()
        writeChat(files, "c1", provenChat("Refuser un mot de passe vide avant tout appel réseau de connexion"))
        var a = PersonalAgent("ag1", "Mason", "dev", tasks = listOf(AgentTask("p1", "c1", "t", 1L)), brain = "debogueur")
        val lessons = AgentBrain.lessons(files)
        AgentBrain.learn(files, a, AgentBrain.store(files), lessons)
        assertEquals(1, lessons.list(a.id).size)
        AgentBrain.learn(files, a, AgentBrain.store(files), lessons)
        assertEquals("read twice, kept once", 1, lessons.list(a.id).size)
        val block = AgentBrain.block(packs, AgentBrain.store(files), a, "mot de passe vide connexion", lessons = lessons)
        assertTrue(block, block.contains("- [ta leçon, vérifiée] Refuser un mot de passe vide"))
        assertTrue(block.length <= BrainBrief.BUDGET_CHARS)
        // Learning off: a new chat's lesson is not kept; back on, it is (code review SHOULD 7).
        writeChat(files, "c2", provenChat("Vérifier le jeton expiré avant de relancer la synchronisation complète"))
        a = a.copy(tasks = a.tasks + AgentTask("p1", "c2", "t2", 2L))
        lessons.setLearning(a.id, false)
        AgentBrain.learn(files, a, AgentBrain.store(files), lessons)
        assertEquals(1, lessons.list(a.id).size)
        lessons.setLearning(a.id, true)
        AgentBrain.learn(files, a, AgentBrain.store(files), lessons)
        assertEquals(2, lessons.list(a.id).size)
    }

    // Code review MUST 1: of two chats that contradict, the newer verified lesson is the one kept, and it stays kept.
    @Test fun theNewerOfTwoContradictingLessonsWinsAndNeverFlips() {
        val files = tmp.newFolder()
        writeChat(files, "old", provenChat("Toujours vider le cache Gradle avant chaque build de connexion"))
        writeChat(files, "new", provenChat("Ne pas vider le cache Gradle avant chaque build de connexion, trop lent"))
        val a = PersonalAgent("ag2", "Mason", "dev", tasks = listOf(AgentTask("p1", "old", "t", 1L), AgentTask("p1", "new", "t", 2L)), brain = "debogueur")
        val lessons = AgentBrain.lessons(files)
        repeat(3) {
            AgentBrain.learn(files, a, AgentBrain.store(files), lessons)
            val kept = lessons.list(a.id)
            assertEquals(1, kept.size)
            assertTrue(kept.single().lecon, kept.single().lecon.startsWith("Ne pas"))
        }
    }

    @Test fun aLessonTheCapArchivedIsNotAddedAgain() {
        val s = store()
        repeat(LessonStore.MAX_KEPT + 1) { i -> now += 1_000; s.propose("a", draft("leçon numéro alpha$i bravo$i charlie$i delta$i", "m$i")) }
        assertFalse(s.list("a").any { it.lecon.contains("alpha0 ") })
        assertEquals(LessonStore.Outcome.REFUSED, s.propose("a", draft("leçon numéro alpha0 bravo0 charlie0 delta0", "m0")))
        assertFalse(s.list("a").any { it.lecon.contains("alpha0 ") })
    }

    // ---- experts' brains: the layout each trade's exam kept -----------------------------------------------------------

    @Test fun onlyTheTradesWhoseExamGainedGetTheExpertLayout() {
        assertEquals(setOf("android-kotlin", "designer-ui", "relecteur-code"), kits.keys)
        assertFalse("its exam dropped with it", "developpeur-fullstack" in kits)
        kits.values.forEach { k ->
            assertEquals(3, k.examples.size)
            assertTrue(k.slug, k.checklist.size >= 8)
            assertTrue(k.slug, k.examples.all { it.task.isNotBlank() && it.approach.isNotBlank() })
        }
        assertTrue(ExpertKits.parse("{\"packs\":{\"x\":{\"layout\":\"v99\",\"exemplaires\":[{\"titre\":\"t\"}]}}}").isEmpty())
        assertTrue(ExpertKits.parse("pas du json").isEmpty())
    }

    @Test fun theExpertLayoutCarriesTheExampleAndTheChecklistAndStaysBounded() {
        val android = packs.single { it.slug == "android-kotlin" }
        val kit = kits.getValue("android-kotlin")
        val requests = listOf("renomme une colonne Room sans perdre les données", "l’appli plante au démarrage", "", "relis ce diff", "PendingIntent targetSdk 31")
        for (slug in kits.keys) for (r in requests) {
            val p = packs.single { it.slug == slug }
            val b = BrainBrief.compose(p, emptyList(), r, expert = kits.getValue(slug))
            assertTrue("$slug ${b.length}", b.length <= BrainBrief.EXPERT_BUDGET_CHARS)
            assertTrue(b, b.startsWith("Tu es ${p.persona.trim()}, "))
            assertTrue(b.contains("Règles d’exécution") && b.contains("Exemple résolu par l’expert") && b.contains(BrainBrief.CHECKLIST_HEAD))
            assertTrue("the checklist is last, right before the task", b.trimEnd().lines().last().startsWith("- "))
            assertTrue(b.indexOf(BrainBrief.CHECKLIST_HEAD) > b.indexOf("outlaw-lecon"))
            // The exam-only lines are not carried into real projects.
            assertFalse(b.contains("app/src/main") && b.contains("Pas de projet"))
            assertFalse(b.contains("Tes tours sont comptés"))
            assertTrue(b.lines().count { it.startsWith("- [cas réel emprunté") } <= BrainBrief.EXPERT_CASES)
        }
        val room = BrainBrief.compose(android, emptyList(), "renomme une colonne Room sans perdre les données", expert = kit)
        assertTrue(room, room.contains("Room"))
        assertEquals("Renommer et convertir une colonne Room sans rien perdre", kit.example("colonne Room renommer migration")!!.title)
        // Another trade's kit is never applied to this pack; no kit = the classic block, unchanged.
        val classic = BrainBrief.compose(android, emptyList(), "crash")
        assertEquals(classic, BrainBrief.compose(android, emptyList(), "crash", expert = kits.getValue("designer-ui")))
        assertTrue(classic.startsWith("Cerveau « "))
    }

    @Test fun theAgentsTurnUsesTheExpertLayoutOnlyForItsTrade() {
        val store = VecuStore(tmp.newFolder())
        val mason = PersonalAgent("a1", "Mason", "dev", brain = "android-kotlin")
        val dan = PersonalAgent("a2", "Daniel", "dev", brain = "developpeur-fullstack")
        assertTrue(AgentBrain.block(packs, store, mason, "crash au démarrage", kits = kits).startsWith("Tu es Mason"))
        assertTrue(AgentBrain.block(packs, store, dan, "crash au démarrage", kits = kits).startsWith("Cerveau « "))
        assertTrue(AgentBrain.block(packs, store, mason, "crash au démarrage").startsWith("Cerveau « "))
    }

    // ---- (a) a lived past, shown in the Mémoire -------------------------------------------------------------------

    @Test fun theInventedLivesShipAndStayHonest() {
        val raw = File("src/main/assets/brain/souvenirs.json").readText()
        val lives = Souvenirs.parse(raw)
        assertEquals("every Cerveau has its invented life", packs.map { it.slug }.toSet(), lives.keys)
        lives.forEach { (slug, items) ->
            assertTrue(slug, items.size in 25..35)
            assertEquals(slug, items.size, items.map { it.id }.distinct().size)
            items.forEach { s ->
                assertTrue(s.id, s.recit.length <= Souvenir.RECIT_MAX && s.lecon.length <= Souvenir.LECON_MAX && s.sauf.length <= Souvenir.SAUF_MAX)
                assertTrue(s.id, s.titre.isNotBlank() && s.lecon.isNotBlank())
            }
            assertTrue(slug, items.count { it.type == Souvenir.TYPE_ERREUR } >= items.size / 5)
        }
        assertFalse("no URL with a query", Regex("https?://\\S+\\?\\S+").containsMatchIn(raw))
        // Code review SHOULD 8: the bounds hold in the file itself (parse cuts), and French spacing is the no-break one.
        val packsJson = JSONObject(raw).getJSONArray("packs")
        for (i in 0 until packsJson.length()) {
            val items = packsJson.getJSONObject(i).getJSONArray("souvenirs")
            for (j in 0 until items.length()) {
                val s = items.getJSONObject(j)
                assertTrue(s.toString(), s.getString("recit").length <= Souvenir.RECIT_MAX && s.getString("lecon").length <= Souvenir.LECON_MAX && s.optString("sauf").length <= Souvenir.SAUF_MAX)
                listOf("titre", "recit", "lecon", "sauf").forEach { k ->
                    assertFalse(s.optString(k), Regex(" [;:?!»]|« ").containsMatchIn(s.optString(k)))
                }
            }
        }
        // A life not marked as invented is never read.
        assertTrue(Souvenirs.parse("{\"packs\":[{\"slug\":\"x\",\"fictif\":false,\"souvenirs\":[{\"id\":\"S1\",\"titre\":\"t\",\"recit\":\"r\",\"lecon\":\"l\"}]}]}").isEmpty())
        assertTrue(Souvenirs.parse("{").isEmpty())
    }

    @Test fun souvenirsNeverReachTheBrief() {
        val android = packs.single { it.slug == "android-kotlin" }
        val first = Souvenirs.parse(File("src/main/assets/brain/souvenirs.json").readText()).getValue("android-kotlin").first()
        val b = AgentBrain.block(packs, VecuStore(tmp.newFolder()), PersonalAgent("a", "Mason", "dev", brain = android.slug), first.titre + " " + first.recit, kits = kits)
        assertFalse(b.contains(first.recit.take(40)))
    }
}
