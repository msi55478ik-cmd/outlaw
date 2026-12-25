package com.jarves.mh.atelier

import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex

/**
 * The self-improvement harness (H4: OUTLAW.md, rules/, vaccins/, skills/, tools/) as Outlaw Studio sees it. Production:
 * [com.jarves.mh.ui.OutlawEngineWiring] over HarnessStore + ProposalQueue + SelfImproveController. A proposal is never
 * applied here: it is queued, scored on the frozen bench (`test`), shown to the person, then kept — or not.
 */
interface StudioHarness {
    /** The harness Outlaw runs with now (relative path → text). */
    suspend fun files(): Map<String, String>
    /** Null when [rel] may hold [content] on the harness surface; else why not. */
    fun refuse(rel: String, content: String?): String?
    /** Queues one proposal (the changed files, null = delete); the answer for the agent. */
    suspend fun propose(summary: String, files: Map<String, String?>): String
    /** Scores every queued proposal on the bench; a better one is shown to the person before it is kept. */
    suspend fun test(): String
    /** « Annuler » on the last kept harness change. */
    suspend fun undoLast(): String
    /** One paragraph: on/off, current version, waiting proposals. */
    suspend fun status(): String
}

/**
 * Outlaw Studio inside the workspace (Guest 11:27Z: Antigravity's file tools work only under the active workspace, never
 * under /root). The app keeps one folder in step with what Outlaw uses now, in two places:
 *  - `/workspace/outlaw-harness/` (host `files/workspaces/outlaw-harness`, the dedicated project);
 *  - `/workspace/<projet>/.outlaw-harness/` of the project that runs (kept out of its git by `.git/info/exclude`).
 *
 * Layout: `live/` (theme.json, loop.json, prompts/ — the Atelier, hot), `harness/` (the H4 harness), MANIFEST.md,
 * HISTORY.md, STATUS.md, `bin/outlaw-studio|outlaw-run|outlaw-wait`, `logs/`, `source/README.md`.
 *
 * The folder is a proposal surface, never the source of truth (the stores stay app-private): [scan] reads what the agent
 * changed there; a `live/` file goes through [applyAtelier] (schema, invariants, the « Demander » card, history with
 * « Annuler »), a `harness/` change becomes ONE bench proposal; then the folder is rewritten from the stores whatever the
 * outcome, and STATUS.md says what happened and why. A half-written file is left until it is the same on two scans.
 */
class StudioWorkspace(
    private val atelierFiles: () -> Map<String, String>,
    private val history: () -> List<AtelierStore.Change>,
    private val version: () -> Int,
    private val harness: StudioHarness?,
    /** Applies one Atelier edit for the project [slug] after the person's yes; returns the answer text. */
    private val applyAtelier: suspend (slug: String, path: String, content: String?, summary: String) -> String,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What the app last wrote per folder (absolute path → relative path → text); the folder itself is not trusted. */
    private val written = HashMap<String, Map<String, String>>()
    /** The previous scan's view per folder, for the « same on two scans » rule. */
    private val previous = HashMap<String, Map<String, String>>()
    private val status = ArrayDeque<String>()
    private val busy = Mutex()

    /** Rewrites [dir] from the stores. Safe to call often (unchanged files are not touched). */
    suspend fun render(dir: File) {
        val live = atelierFiles().filterKeys { AtelierInvariants.isSurface(it) }
        val h = harness?.files().orEmpty().filterKeys { harness?.refuse(it, null) == null }
        val want = LinkedHashMap<String, String>()
        live.forEach { (p, t) -> want["live/$p"] = t }
        h.forEach { (p, t) -> want["harness/$p"] = t }
        dir.mkdirs()
        listOf("logs", "bin", "source").forEach { File(dir, it).mkdirs() }
        put(File(dir, "MANIFEST.md"), MANIFEST)
        put(File(dir, "source/README.md"), SOURCE_README)
        put(File(dir, "bin/outlaw-studio"), CLI, exec = true)
        put(File(dir, "bin/outlaw-run"), RUN, exec = true)
        put(File(dir, "bin/outlaw-wait"), WAIT, exec = true)
        // 2.0 item 5: parallel reads in one call (on PATH through bin/, and where the Harness² spec puts it).
        put(File(dir, "bin/outlaw-batch"), com.jarves.mh.v2arch.reason.OutlawBatch.SCRIPT, exec = true)
        put(File(dir, "scripts/outlaw-batch"), com.jarves.mh.v2arch.reason.OutlawBatch.SCRIPT, exec = true)
        put(File(dir, "HISTORY.md"), historyMarkdown(history(), version(), harness?.status()))
        put(File(dir, "STATUS.md"), statusMarkdown())
        want.forEach { (rel, t) -> put(File(dir, rel), t) }
        for (top in listOf("live", "harness")) {
            val root = File(dir, top)
            root.walkBottomUp().filter { it.isFile }.forEach { f -> if ("$top/" + f.relativeTo(root).invariantSeparatorsPath !in want) f.delete() }
            root.walkBottomUp().filter { it.isDirectory && it != root && it.list().isNullOrEmpty() }.forEach { it.delete() }
        }
        synchronized(written) { written[dir.absolutePath] = want; previous.remove(dir.absolutePath) }
    }

    /** The agent's edits in [dir] since the last [render], stable over two scans: relative path → new text (null = deleted). */
    fun edits(dir: File): Map<String, String?> {
        val mine = synchronized(written) { written[dir.absolutePath] } ?: return emptyMap()
        val now = LinkedHashMap<String, String>()
        for (top in listOf("live", "harness")) {
            val root = File(dir, top)
            root.walkTopDown().onEnter { !java.nio.file.Files.isSymbolicLink(it.toPath()) }
                .filter { it.isFile && it.length() <= MAX_FILE_BYTES && !it.name.startsWith(".") }
                .forEach { f -> now["$top/" + f.relativeTo(root).invariantSeparatorsPath] = runCatching { f.readText() }.getOrDefault("") }
        }
        val before = synchronized(written) { previous.put(dir.absolutePath, now) }
        val changed = LinkedHashMap<String, String?>()
        now.forEach { (rel, t) -> if (mine[rel] != t && before?.get(rel) == t) changed[rel] = t }
        mine.keys.forEach { rel -> if (rel !in now && before != null && rel !in before) changed[rel] = null }
        return changed
    }

    /**
     * One pass over [dir] for the project [slug]: each stable edit is decided (`live/` → the person's card, `harness/` →
     * one bench proposal, anything else → refused and removed), then the folder is rewritten. The results, for the agent.
     * Skipped (empty) while an earlier pass waits on the person.
     */
    suspend fun scan(dir: File, slug: String): List<String> {
        if (!busy.tryLock()) return emptyList()
        try {
            val e = edits(dir)
            if (e.isEmpty()) return emptyList()
            val out = ArrayList<String>()
            val harnessEdits = LinkedHashMap<String, String?>()
            for ((rel, text) in e) {
                when {
                    rel.startsWith("live/") -> {
                        val path = rel.removePrefix("live/")
                        out += "$rel : " + if (!AtelierInvariants.isSurface(path)) "refusé, hors de l’Atelier (theme.json, loop.json, prompts/<profil>.md)"
                        else applyAtelier(slug, path, text, if (text == null) "Remettre $path d’origine" else "Modifier $path (Outlaw Studio)")
                    }
                    harness == null -> out += "$rel : le harnais d’auto-amélioration n’est pas disponible ici"
                    else -> {
                        val p = rel.removePrefix("harness/")
                        val why = harness.refuse(p, text)
                        if (why != null) out += "$rel : refusé, $why" else harnessEdits[p] = text
                    }
                }
            }
            if (harnessEdits.isNotEmpty() && harness != null) {
                val names = harnessEdits.keys.joinToString()
                out += "harness/ ($names) : " + harness.propose("Outlaw Studio : $names", harnessEdits)
            }
            remember(out)
            render(dir)
            return out
        } finally {
            busy.unlock()
        }
    }

    /** Adds lines to STATUS.md (the last [MAX_STATUS] kept). */
    fun remember(lines: List<String>) {
        val at = java.time.Instant.ofEpochMilli(clock()).toString().take(19).replace('T', ' ')
        synchronized(status) {
            lines.forEach { status.addLast("$at · $it") }
            while (status.size > MAX_STATUS) status.removeFirst()
        }
    }

    fun statusMarkdown(): String = buildString {
        append("# État d’Outlaw Studio\n\nVersion de l’Atelier : ").append(version()).append("\n\n")
        val lines = synchronized(status) { status.toList() }
        if (lines.isEmpty()) append("Aucune modification traitée depuis l’ouverture d’Outlaw.\n")
        lines.asReversed().forEach { append("- ").append(it.replace('\n', ' ')).append('\n') }
    }

    companion object {
        const val DEDICATED = "outlaw-harness"
        const val IN_PROJECT = ".outlaw-harness"
        const val MAX_FILE_BYTES = 64 * 1024L
        const val MAX_STATUS = 30

        /** Keeps `.outlaw-harness/` out of the project's git (no-op without a repository). */
        fun excludeFromGit(projectDir: File) {
            val info = File(projectDir, ".git/info")
            if (!File(projectDir, ".git").isDirectory) return
            runCatching {
                info.mkdirs()
                val ex = File(info, "exclude")
                val text = if (ex.isFile) ex.readText() else ""
                if (text.lines().none { it.trim() == "/$IN_PROJECT/" }) ex.writeText(text.trimEnd().let { if (it.isEmpty()) "" else it + "\n" } + "/$IN_PROJECT/\n")
            }
        }

        fun historyMarkdown(history: List<AtelierStore.Change>, version: Int, harnessStatus: String?): String = buildString {
            append("# Historique d’Outlaw Studio\n\n## Atelier (live/) — version actuelle : ").append(version).append("\n\n")
            if (history.isEmpty()) append("Aucun changement.\n")
            history.forEach { c ->
                append("- v").append(c.n).append(" · ").append(c.kind).append(" · ").append(c.path).append(" · ").append(c.author)
                    .append(" · ").append(java.time.Instant.ofEpochMilli(c.atMillis).toString().take(19)).append(" — ").append(c.summary.replace('\n', ' ')).append('\n')
            }
            append("\n## Harnais (harness/)\n\n").append(harnessStatus ?: "Non disponible.").append('\n')
        }

        private fun put(f: File, text: String, exec: Boolean = false) {
            if (!(f.isFile && runCatching { f.readText() }.getOrNull() == text)) {
                f.parentFile?.mkdirs()
                val tmp = File(f.parentFile, "." + f.name + ".studio-tmp")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
            }
            if (exec) f.setExecutable(true, false)
        }

        val MANIFEST: String = """# Outlaw Studio — MANIFEST

Ce dossier est Outlaw Studio : ce qu’Outlaw utilise MAINTENANT, que tu peux lire et modifier avec tes outils de fichiers.
Il est réécrit par l’app après chaque décision : modifier un fichier ici est une PROPOSITION, jamais une application directe.

## Architecture

| Dossier | Contenu | Pris en compte |
|---|---|---|
| live/theme.json | thème : couleurs (rôles sombre / clair), police, taille du texte, coins, espacement, mise en page | à chaud, tout de suite |
| live/loop.json | boucle d’agent : maxSteps, maxToolCallsPerStep, maxRunMinutes, maxToolOutputChars, retries, tools.deny / tools.ask | au prochain lancement d’agent |
| live/prompts/<profil>.md | prompt système d’un profil de modèle | au prochain lancement d’agent |
| harness/OUTLAW.md, harness/rules/, harness/vaccins/ | instructions et règles lues par chaque agent natif | après test sur le banc et validation |
| harness/skills/<nom>/SKILL.md | skills | après test sur le banc et validation |
| harness/tools/<nom>.sh, .py, .js (+ .json) | outils scripts lancés dans le Linux | après test sur le banc et validation |
| logs/ | journaux des tâches longues (outlaw-run), affichés en direct dans l’app | — |
| source/ | où trouver le code Kotlin (niveau 2) | reconstruction de l’app |

Hors d’Outlaw Studio, jamais modifiables d’ici : le hook d’approbation et son mode strict, la liste « Toujours autorisé »,
le mode « Demander » / « Auto » / « Plan », les moteurs (opt-in), les clés et secrets, les serveurs MCP, le banc d’essai.

Ce qui demande une reconstruction (niveau 2, pas d’ici) : l’interface Kotlin / Compose, les hooks, les scripts Gradle
et PRoot, l’installateur. Voir source/README.md.

## Proposer, tester, appliquer, annuler

1. Modifie un fichier de live/ ou harness/ (ou crée-en un, par exemple harness/rules/mon-idee.md).
2. Valider et appliquer :  bin/outlaw-studio apply
   - live/ : schéma vérifié (valeur invalide = refusée, l’ancienne gardée, la raison dans STATUS.md), puis la personne
     voit le changement (diff) sur la carte « Demander » ; oui = appliqué et rechargé à chaud, avec « Annuler ».
   - harness/ : devient une proposition (3 au plus en attente).
3. Tester (harness/) :  bin/outlaw-studio test   — note la proposition sur le banc gelé (avant / après) ; meilleure
   = carte de validation pour la personne ; sinon rien n’est gardé.
4. Annuler :  bin/outlaw-studio undo [n]   (live/, changement n ou le dernier)   ·   bin/outlaw-studio undo harness
5. Voir :  bin/outlaw-studio status   ·   bin/outlaw-studio history   ·   cat STATUS.md HISTORY.md

L’app relit aussi le dossier toute seule pendant qu’un agent tourne : « apply » ne fait que le demander tout de suite.

## Tâches longues

bin/outlaw-run <nom> <commande>  lance la commande en arrière-plan, journal dans logs/<nom>.log (la personne le voit en direct).
bin/outlaw-wait <nom> [secondes]  attend la fin (un seul appel) puis montre la fin du journal et le code de sortie.
Un moteur qui a ses propres tâches longues (run_command et manage_task) les garde : ces deux scripts servent quand il n’en a pas.
Les commandes tournent sans question (CI=1) : passe toujours l’option oui (apt-get install -y, npx --yes).
"""

        val SOURCE_README: String = """# Code source d’Outlaw (niveau 2)

Le code Kotlin n’est pas embarqué dans l’app. Une modification de l’interface Kotlin, des hooks ou des scripts de
construction est une proposition de niveau 2 : un patch sur le dépôt GitHub d’Outlaw, construit et signé par GitHub
Actions, puis proposé par la mise à jour intégrée de l’app (voir LEVEL2.md dans le dépôt). Rien de ce qui est ici ne
modifie l’app installée.
"""

        val CLI: String = """#!/bin/sh
# outlaw-studio : Outlaw Studio en ligne de commande (lis MANIFEST.md).
here=§(cd "§(dirname "§0")/.." && pwd)
case "§here" in */.outlaw-harness) proj=§(basename "§(dirname "§here")");; *) proj=§(basename "§here");; esac
run() { OUTLAW_PROJECT="§proj" /usr/local/lib/nodejs/current/bin/node /usr/local/lib/outlaw/outlaw-config.mjs "§@"; }
cmd=§{1:-help}; [ §# -gt 0 ] && shift
case "§cmd" in
  status) cat "§here/STATUS.md"; run studio-status;;
  apply) run scan;;
  test) run test;;
  undo) if [ "§{1:-}" = harness ]; then run harness-undo; else run undo "§{1:-0}"; fi;;
  revert) run revert "§{1:?numéro de version}";;
  history) run history;;
  *) sed -n '/## Proposer/,/## Tâches longues/p' "§here/MANIFEST.md";;
esac
""".replace('§', '$')

        val RUN: String = """#!/bin/sh
# outlaw-run <nom> <commande…> : Outlaw Studio. Lance une tâche longue en arrière-plan ; sa sortie va dans
# logs/<nom>.log (affichée en direct dans l’app), son code de sortie dans logs/<nom>.exit.
[ §# -ge 2 ] || { echo "usage : outlaw-run <nom> <commande…>" >&2; exit 2; }
name=§1; shift
case "§name" in ""|*[!A-Za-z0-9._-]*) echo "nom invalide : lettres, chiffres, . _ -" >&2; exit 2;; esac
d=§(cd "§(dirname "§0")/.." && pwd)/logs; mkdir -p "§d"; rm -f "§d/§name.exit"
( sh -c "§*" > "§d/§name.log" 2>&1; echo §? > "§d/§name.exit.tmp"; mv "§d/§name.exit.tmp" "§d/§name.exit" ) < /dev/null > /dev/null 2>&1 &
echo "lancé : §name (journal : §d/§name.log). Attends la fin avec : outlaw-wait §name"
""".replace('§', '$')

        val WAIT: String = """#!/bin/sh
# outlaw-wait <nom> [secondes, 600 par défaut] : Outlaw Studio. Attend la fin de la tâche lancée par outlaw-run,
# puis affiche la fin du journal et le code de sortie. Un seul appel, pas de relecture toutes les 10 s.
name=§{1:?usage : outlaw-wait <nom> [secondes]}; max=§{2:-600}
d=§(cd "§(dirname "§0")/.." && pwd)/logs; t=0
while [ ! -f "§d/§name.exit" ] && [ "§t" -lt "§max" ]; do sleep 2; t=§((t + 2)); done
tail -n 40 "§d/§name.log" 2>/dev/null
if [ -f "§d/§name.exit" ]; then echo "[outlaw-wait] §name terminé, code §(cat "§d/§name.exit")"; else echo "[outlaw-wait] §name tourne encore après §max s ; relance outlaw-wait §name pour continuer d’attendre"; fi
""".replace('§', '$')
    }
}

/**
 * Part 3.3: the long-task logs (`logs/` of every Studio folder, written by `outlaw-run`) streamed live into the chat.
 * Polls once a second ONLY while an engine runs ([setActive]); a log shows while it grows and for [keepDoneMs] after
 * its task ended.
 */
class StudioLogs(
    private val dirs: () -> List<File>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = 1_000,
    private val keepDoneMs: Long = 120_000,
    private val staleMs: Long = 30 * 60_000L,
) {
    data class LiveLog(val name: String, val tail: List<String>, val bytes: Long, val updatedAt: Long, val exitCode: Int?) {
        val done: Boolean get() = exitCode != null
    }

    private val _logs = MutableStateFlow<List<LiveLog>>(emptyList())
    val logs: StateFlow<List<LiveLog>> = _logs.asStateFlow()
    private val active = MutableStateFlow(false)

    fun setActive(on: Boolean) { active.value = on }

    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                active.first { it }
                runCatching { _logs.value = scan() }
                delay(pollMs)
            }
        }
    }

    /** The logs to show now (newest first, at most 3). */
    fun scan(): List<LiveLog> {
        val now = clock()
        return dirs().flatMap { dir ->
            dir.listFiles { f -> f.isFile && f.name.endsWith(".log") }.orEmpty().mapNotNull { f ->
                val name = f.name.removeSuffix(".log")
                val exitFile = File(dir, "$name.exit")
                val code = exitFile.takeIf { it.isFile }?.readText()?.trim()?.toIntOrNull()
                val updated = maxOf(f.lastModified(), if (exitFile.isFile) exitFile.lastModified() else 0L)
                val keep = if (code != null) now - updated <= keepDoneMs else now - updated <= staleMs
                if (!keep) null else LiveLog(name, tail(f, 8), f.length(), updated, code)
            }
        }.sortedByDescending { it.updatedAt }.distinctBy { it.name }.take(3)
    }

    companion object {
        /** The last [n] lines of [f] (reads at most the last 8 KB; ANSI colour codes and carriage-return redraws removed). */
        fun tail(f: File, n: Int): List<String> = runCatching {
            RandomAccessFile(f, "r").use { r ->
                val len = r.length()
                val start = maxOf(0L, len - 8192)
                r.seek(start)
                val buf = ByteArray((len - start).toInt())
                r.readFully(buf)
                val text = buf.decodeToString().replace(ANSI, "")
                text.lines().map { it.substringAfterLast('\r') }.dropLastWhile { it.isBlank() }.let { if (start > 0) it.drop(1) else it }.takeLast(n)
            }
        }.getOrDefault(emptyList())

        private val ANSI = Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]")
    }
}
