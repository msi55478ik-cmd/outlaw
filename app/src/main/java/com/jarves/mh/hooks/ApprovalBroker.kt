package com.jarves.mh.hooks

import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * App side of [ApprovalProtocol]: one per Linux environment. Polls requests/ on IO (cheap: one
 * directory listing every [pollMs]), publishes [pending], records answers in [ApprovalDecisions] (the reply files are
 * only a mirror). Auto-allows a request already covered by the project's "Toujours autoriser" list, which SEC-P5 keeps
 * in app-private storage ([allowStore]) and matches here only: the guest has no copy and nothing reads one.
 */
class ApprovalBroker(
    /** Host path of the guest's `~/.outlaw/approvals`. */
    val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = 400,
    /**
     * SEC-P5 (P5): app-private directory of the « Toujours autoriser » lists (<slug>.txt), never inside the guest. The
     * default (a fresh temp dir) is for tests; the app passes a directory under its own filesDir.
     */
    val allowStore: File = java.nio.file.Files.createTempDirectory("outlaw-allow").toFile(),
    /**
     * AGYCUT2 (1.4.2): true while « Mode strict » is OFF (read at each request): [SafeAutoAllow]'s fixed list then passes
     * without a card ([AllowSource.SAFE_LIST]). Default false: tests and any caller that does not say so keep every card.
     */
    private val safeListOn: () -> Boolean = { false },
    /** AGYCUT2: guest path → host file, for the harness-folder rule's real (symlink-following) containment check. */
    private val resolveGuestPath: ((String) -> File?)? = null,
    /**
     * Approvals rework (Guest 2026-10-26 10:18Z): the [ApprovalLevel] of a project slug, read at each request
     * ([ApprovalPolicy]). Default « Prudent »: tests and callers that do not say so keep exactly the old « Demander » flow
     * (plus the hard-deny list, which holds in every level).
     */
    private val levelFor: (String) -> ApprovalLevel = { ApprovalLevel.PRUDENT },
    /** True when an MCP tool is annotated read-only by its server (Auto lets it through); unknown = false. */
    private val mcpReadOnly: (String) -> Boolean = { false },
    /**
     * Outlaw 0.1.1 F (Guest 2026-10-31): true when a write inside this project's folder passes without a card even in
     * « Prudent » (the app: every project not in Plan). Default false: tests and callers that do not say so keep the card.
     */
    private val editsFree: (String) -> Boolean = { false },
) {
    init { ApprovalChannel.register(this) }

    private val requests get() = File(dir, "requests")
    private val replies get() = File(dir, "replies")
    private val allowDir get() = allowStore
    private val _pending = MutableStateFlow<List<ApprovalProtocol.Pending>>(emptyList())
    val pending: StateFlow<List<ApprovalProtocol.Pending>> = _pending.asStateFlow()

    /**
     * F5 (AUDIT A P1 #24): an « Autoriser » that came after the hook stopped waiting (its request file is gone: the hook
     * timed out, which is a refusal, or the run ended). The card is not cleared as if it had worked: the surfaces show
     * « trop tard » for it until the person closes the line. Newest last, at most [MAX_LATE].
     */
    data class LateAnswer(val id: String, val slug: String, val request: com.jarves.mh.tools.ApprovalRequest, val at: Long)
    private val _late = MutableStateFlow<List<LateAnswer>>(emptyList())
    val late: StateFlow<List<LateAnswer>> = _late.asStateFlow()

    /** Closes a « trop tard » line. */
    fun dismissLate(id: String) { _late.value = _late.value.filterNot { it.id == id } }
    private val _questions = MutableStateFlow<List<AndonProtocol.Question>>(emptyList())

    /** Andon questions from `outlaw-ask` (ADR 0013 #3), oldest first. Same files, `type = question`. */
    val questions: StateFlow<List<AndonProtocol.Question>> = _questions.asStateFlow()
    private var job: Job? = null
    private val answered = HashSet<String>()
    /** SEC-P5e (RV-125 MUST-2): request id → sha-256 of the body the card and the « Toujours » match were built from. */
    private val judged = HashMap<String, String>()
    private val active = MutableStateFlow(true)
    /** A1: per-project trusted fingerprint of the build files (kept in [allowStore]); a safe-listed build passes only while unchanged. */
    internal val buildGuard = BuildFileGuard(allowStore)

    /**
     * Minor 11: the poll runs only while [setActive] says a run is live in a project with approval on; otherwise
     * the loop is suspended (no directory listing, no wake-ups).
     */
    fun setActive(on: Boolean) {
        active.value = on
        ApprovalChannelSupervisor.markActive(this, on)
    }

    private fun projectDir(slug: String): File? = resolveGuestPath?.let { r -> runCatching { r(SafeAutoAllow.projectRoot(slug)) }.getOrNull() }

    val isActive: Boolean get() = active.value

    fun start(scope: CoroutineScope) {
        live = this
        // 2.0 item 3: the approval channel's health check / restart loop (phone only; one for the app).
        ApprovalChannelSupervisor.ensureStarted()
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            while (isActive) {
                active.first { it }
                runCatching { pollOnce() }
                delay(pollMs)
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        ApprovalChannelSupervisor.markActive(this, false)
        ApprovalChannel.unregister(this)
        if (live === this) live = null
    }

    fun isPending(id: String): Boolean = _pending.value.any { it.request.id == id }

    /** One call the level decided without a card (« Fait automatiquement »), or refused by the hard-deny list. */
    data class AutoRan(val slug: String, val tool: String, val commandOrPath: String, val kind: ActionKind, val verdict: PolicyVerdict, val at: Long)

    private val _autoRan = MutableStateFlow<List<AutoRan>>(emptyList())

    /** The last [AUTO_RAN_KEEP] calls let through (or refused) by the level, newest last, for the tool card's neutral line. */
    val autoRan: StateFlow<List<AutoRan>> = _autoRan.asStateFlow()

    private fun recordAuto(p: ApprovalProtocol.Pending, kind: ActionKind, verdict: PolicyVerdict, now: Long) {
        // Critic B1 R1 N6: a key in the command is masked before it is kept in memory (as recordTask does on disk).
        val shown = com.jarves.mh.outlaw.connect.KeyDetector.redact(p.request.commandOrPath)
        _autoRan.value = (_autoRan.value + AutoRan(p.slug, p.request.tool, shown, kind, verdict, now)).takeLast(AUTO_RAN_KEEP)
    }

    /** Every project's « Toujours » rules (Réglages › Approbations lists them, with revoke per rule). */
    fun allAllowed(): Map<String, List<ApprovalProtocol.AllowEntry>> =
        allowDir.listFiles { f -> f.isFile && f.name.endsWith(".txt") && !f.name.startsWith(".") }.orEmpty()
            .associate { it.name.removeSuffix(".txt") to allowed(it.name.removeSuffix(".txt")) }
            .filterValues { it.isNotEmpty() }

    /** One scan of requests/ (also used by tests). */
    @Synchronized
    fun pollOnce() {
        val files = requests.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty().sortedBy { it.lastModified() }
        val now = clock()
        val known = _pending.value.associateBy { it.request.id }
        val knownQ = _questions.value.associateBy { it.id }
        val next = ArrayList<ApprovalProtocol.Pending>()
        val nextQ = ArrayList<AndonProtocol.Question>()
        for (f in files) {
            val id = f.name.removeSuffix(".json")
            if (id in answered) continue
            if (now - f.lastModified() > (ApprovalProtocol.WAIT_SECONDS + 60) * 1000L) { f.delete(); continue }
            val cached = known[id]
            if (cached != null) {
                // ARCH-H (RV-125b #1): a card drawn from a guest file planted under an id the app then wrote itself is
                // redrawn from the app's own copy; it is kept only when nothing owned exists or it is what was judged.
                val owned = OwnedRequests.sha256Of(dir, id)
                if (owned == null || owned == judged[id]) { next += cached; continue }
            }
            knownQ[id]?.let { nextQ += it; continue }
            // SEC-P5e (RV-125 MUST-2): a request the app wrote itself (native port, ACP gate) is judged and drawn from
            // the app's own copy; its guest-writable file is a mirror only and may have been swapped since it was written.
            val body = OwnedRequests.body(dir, id) ?: runCatching { f.readText() }.getOrNull() ?: continue
            if (AndonProtocol.isQuestion(body)) {
                AndonProtocol.parse(f.name, body, f.lastModified())?.let { nextQ += it }
                continue
            }
            val parsed = ApprovalProtocol.parseRequest(f.name, body, f.lastModified()) ?: continue
            val sha = OwnedRequests.sha256(body)
            judged[id] = sha
            // A1: the project's first request ever (before anything of it executed) fixes the trusted baseline.
            buildGuard.observe(parsed.slug, projectDir(parsed.slug))
            // R1 S4: a « Toujours autoriser » on a build does not outlive a build-file change: the card comes back.
            val buildChanged = parsed.request.kind == com.jarves.mh.tools.ApprovalKind.COMMAND &&
                SafeAutoAllow.mayBuild(parsed.request.commandOrPath) &&
                !buildGuard.unchanged(parsed.slug, projectDir(parsed.slug))
            // Approvals rework: the level's classifier. The hard-deny list comes first, in EVERY level (Libre included) and
            // before the « Toujours » list, which can never cover it.
            val level = runCatching { levelFor(parsed.slug) }.getOrDefault(ApprovalLevel.PRUDENT)
            val policy = runCatching {
                ApprovalPolicy.decideRequest(level, parsed.request.tool, body, ApprovalPolicy.Context(parsed.slug, resolveGuestPath, mcpReadOnly))
            }.getOrDefault(LevelDecision(PolicyVerdict.ASK, ActionKind.OTHER, canAlways = false))
            if (policy.verdict == PolicyVerdict.DENY) {
                writeReplyFile(dir, id, ApprovalProtocol.denyJson(HARD_DENY_REASON + policy.kind.name))
                answered += id
                recordAuto(parsed, policy.kind, PolicyVerdict.DENY, now)
                continue
            }
            // Guest 2026-10-26 10:30: a rule covers its command's family in this project (ApprovalProtocol.matchesFamily)
            // for what stays INSIDE the project (the classifier's SAFE kinds: builds, tests, installs into it, edits): a
            // remembered `npm test` lets `npm run build` through, never `npm publish`, `curl` or a protected file, and
            // never the hard-deny list (refused above). Outside-reaching commands keep the exact / extension match.
            // B4.4 C: only grants still running match (seven days, ApprovalProtocol.ALWAYS_TTL_MS); never outside the
            // project, since the classifier offers « Toujours » (canAlways) only for its SAFE kinds.
            val grants = ApprovalProtocol.live(allowed(parsed.slug), now)
            val byFamily = policy.kind.risk == ActionRisk.SAFE &&
                ApprovalProtocol.matchesFamily(grants, parsed.request.tool, body)
            if (!parsed.alwaysRefused && !buildChanged && policy.canAlways && (byFamily || ApprovalProtocol.matchesAllow(grants, parsed.request.tool, body))) {
                // Writer (c) of ADR 0007 §1: the person's own « Toujours autoriser » list (app-private, SEC-P5).
                AllowReplyWriter.allow(dir, id, AllowSource.ALWAYS_LIST, now, judgedSha256 = sha)
                answered += id
                continue
            }
            // Writer (d), AGYCUT2: Outlaw's fixed safe list, only while « Mode strict » is off (Guest's decision).
            if (!parsed.alwaysRefused && runCatching(safeListOn).getOrDefault(false) &&
                SafeAutoAllow.verdict(parsed.request.tool, body, parsed.slug, resolveGuestPath) { buildGuard.unchanged(parsed.slug, projectDir(parsed.slug)) } != null
            ) {
                AllowReplyWriter.allow(dir, id, AllowSource.SAFE_LIST, now, judgedSha256 = sha)
                answered += id
                continue
            }
            // Writer (e), approvals rework: the project's level lets this kind through (Auto's list, or Libre).
            // Critic B1 R1 N1: when the allow could not be written, the call falls through to a card (it is not marked
            // answered, which would leave the hook waiting for its own timeout and then refusing).
            val freeEdit = policy.kind == ActionKind.EDIT_IN_PROJECT && runCatching { editsFree(parsed.slug) }.getOrDefault(false)
            // OUTLAW 0.2.2 A: reads, searches, git status/log/diff and the project's tests never ask, « Prudent » included.
            // Never past « Mode strict » (the person's own « ask for everything », i.e. Prudent with the safe list off) and
            // never past the build guard (a build after a build-file change asks: code the agent wrote would run).
            val quiet = ApprovalPolicy.quietEverywhere(policy.kind) && !buildChanged &&
                (level != ApprovalLevel.PRUDENT || runCatching(safeListOn).getOrDefault(false))
            if ((level != ApprovalLevel.PRUDENT || freeEdit || quiet) && policy.verdict == PolicyVerdict.ALLOW &&
                AllowReplyWriter.allow(dir, id, AllowSource.MODE_POLICY, now, judgedSha256 = sha)
            ) {
                recordAuto(parsed, policy.kind, PolicyVerdict.ALLOW, now)
                answered += id
                continue
            }
            // A protected instruction/policy file (HARNESS_STUDY #6) is drawn without « Toujours pour ce projet ».
            val family = if (parsed.request.kind == com.jarves.mh.tools.ApprovalKind.COMMAND && policy.kind.risk == ActionRisk.SAFE) ApprovalProtocol.familyName(parsed.request.commandOrPath) else null
            val drawn = (if (level == ApprovalLevel.PRUDENT) parsed else parsed.copy(askKind = policy.kind)).copy(family = family)
            // 0.1.1 final: a request the policy never remembers is marked refused even when the protocol already took its
            // « Toujours » away (a file edit since promise B), so no later path can remember it.
            next += if (!policy.canAlways) drawn.copy(request = drawn.request.copy(canAlwaysAllow = false), alwaysRefused = true) else drawn
        }
        // A reply nobody read (the hook was killed first) is dropped after two minutes.
        replies.listFiles().orEmpty().filter { now - it.lastModified() > 120_000L }.forEach { it.delete() }
        val live = files.map { it.name.removeSuffix(".json") }.toSet()
        // SEC-P5: an answer whose request is gone is never handed out again (a re-planted request id gets no old allow).
        answered.filter { it !in live }.forEach { ApprovalDecisions.forget(dir, it) }
        // ARCH-H (RV-125 #5): the same for answers given outside this broker (notification Refuser / unlock-allow).
        ApprovalDecisions.idsIn(dir).filter { it !in live }.forEach { ApprovalDecisions.forget(dir, it) }
        answered.retainAll(live)
        judged.keys.retainAll(live)
        // ARCH-H (RV-125b #1): compared whole, not by id, so a card redrawn under the same id reaches the screen.
        if (next != _pending.value) _pending.value = next
        if (nextQ.map { it.id } != _questions.value.map { it.id }) _questions.value = nextQ
    }

    /**
     * Releases the waiting hook. Returns false when the request is gone (agy stopped, timed out) or was already
     * answered (ADR 0007 §7: the second tap, card vs notification, is a no-op). An allow goes through
     * [AllowReplyWriter] with [source] (default: the in-app card), which re-checks that the request is still live.
     */
    @Synchronized
    fun answer(
        id: String,
        allow: Boolean,
        reason: String? = null,
        remember: Boolean = false,
        source: AllowSource = AllowSource.CARD_TAP,
        /** H8: the hunk ids kept on the card's per-hunk review (null = the whole change); never with « Toujours ». */
        acceptedHunks: List<String>? = null,
    ): Boolean {
        if (id in answered) return false
        val p = _pending.value.firstOrNull { it.request.id == id }
        val written = if (allow) {
            AllowReplyWriter.allow(dir, id, source, clock(), acceptedHunks, judged[id])
        } else {
            File(requests, "$id.json").exists() && writeReplyFile(dir, id, ApprovalProtocol.denyJson(reason))
        }
        // A1: a build the person allowed re-trusts the build files as they are now.
        if (written && allow && source.byPerson && p != null && p.request.kind == com.jarves.mh.tools.ApprovalKind.COMMAND &&
            SafeAutoAllow.isBuildInvocation(p.request.commandOrPath)
        ) buildGuard.trust(p.slug, projectDir(p.slug))
        val raw = p?.rawValue
        if (written && remember && allow && acceptedHunks == null && p != null && raw != null && p.key != null && !p.alwaysRefused && p.request.canAlwaysAllow && ApprovalProtocol.canRemember(p.request)) {
            // B4.4 C: a new grant ends after ApprovalProtocol.ALWAYS_TTL_MS.
            remember(p.slug, ApprovalProtocol.AllowEntry(p.request.tool, raw, p.request.commandOrPath, p.key, expiresAt = clock() + ApprovalProtocol.ALWAYS_TTL_MS))
        }
        // F5 (AUDIT A P1 #24): an allow that could not be delivered is said, never cleared like a success.
        if (allow && !written && p != null) _late.value = (_late.value.filterNot { it.id == id } + LateAnswer(id, p.slug, p.request, clock())).takeLast(MAX_LATE)
        answered += id
        judged -= id
        _pending.value = _pending.value.filterNot { it.request.id == id }
        _questions.value = _questions.value.filterNot { it.id == id }
        return written
    }

    /** Andon: delivers the person's answer to `outlaw-ask` (no allow semantics). False when the question is gone or answered. */
    @Synchronized
    fun answerQuestion(id: String, text: String): Boolean {
        if (id in answered) return false
        val written = File(requests, "$id.json").exists() && writeReplyFile(dir, id, AndonProtocol.answerJson(text))
        answered += id
        _questions.value = _questions.value.filterNot { it.id == id }
        return written
    }

    /** Denies every waiting request of a project (its run ended or was stopped). */
    fun denyAll(slug: String, reason: String) {
        _pending.value.filter { it.slug == slug }.forEach { answer(it.request.id, false, reason) }
    }

    fun isQuestionPending(id: String): Boolean = _questions.value.any { it.id == id }

    fun allowed(slug: String): List<ApprovalProtocol.AllowEntry> {
        val file = File(allowDir, "$slug.txt").takeIf { it.isFile } ?: return emptyList()
        val all = ApprovalProtocol.parseAllow(file.readText())
        // 0.2 (Guest's rule, design audit C3): a grant for the network, a push, a secret or a path elsewhere is never kept,
        // even one an older version stored: it is dropped here, so it neither answers a request nor shows on the page.
        val kept = all.filter { mayRemember(slug, it) }
        if (kept.size != all.size) writeAllow(slug, kept)
        return kept
    }

    /** What the grant's own command or path is, as the classifier sees it; an entry without a field never matches anyway. */
    private fun mayRemember(slug: String, e: ApprovalProtocol.AllowEntry): Boolean {
        val key = e.key ?: return true
        val kind = runCatching {
            ApprovalPolicy.classify(e.tool, org.json.JSONObject().put(key, e.display), ApprovalPolicy.Context(slug, resolveGuestPath, mcpReadOnly))
        }.getOrDefault(ActionKind.OTHER)
        return ApprovalPolicy.rememberable(kind)
    }

    @Synchronized
    fun remember(slug: String, entry: ApprovalProtocol.AllowEntry) {
        // B4.4 C: a grant always ends; one handed in without an end gets the standard ApprovalProtocol.ALWAYS_TTL_MS.
        // Code review NIT 12: never longer than that either, and grants already ended (pre-4.4 lines with no end
        // included) leave the file instead of staying in it, hidden, for ever.
        if (!mayRemember(slug, entry)) return
        val now = clock()
        val end = now + ApprovalProtocol.ALWAYS_TTL_MS
        val grant = entry.copy(expiresAt = if (entry.expiresAt > 0) minOf(entry.expiresAt, end) else end)
        val current = ApprovalProtocol.live(allowed(slug), now).filterNot { it.tool == entry.tool && it.raw == entry.raw }
        writeAllow(slug, current + grant)
    }

    @Synchronized
    fun forget(slug: String, display: String) {
        writeAllow(slug, ApprovalProtocol.live(allowed(slug), clock()).filterNot { it.display == display })
    }

    private fun writeAllow(slug: String, entries: List<ApprovalProtocol.AllowEntry>) {
        allowDir.mkdirs()
        val target = File(allowDir, "$slug.txt")
        val tmp = File(allowDir, ".$slug.tmp")
        tmp.writeText(entries.joinToString("") { it.line() + "\n" })
        if (!tmp.renameTo(target)) { target.writeText(tmp.readText()); tmp.delete() }
    }

    companion object {
        const val AUTO_RAN_KEEP = 200
        /** F5: the « trop tard » lines kept at once. */
        const val MAX_LATE = 5

        /** The reply reason of a hard-deny (the engine shows it to the agent; the kind names the rule). */
        const val HARD_DENY_REASON = "Refused by Outlaw's hard-deny list (every mode, Libre included): "

        /** The broker of this process while one polls (the notification's actions answer through it). */
        @Volatile var live: ApprovalBroker? = null

        /**
         * 1.0 process death: requests written before this process started belong to a hook whose agy died
         * with the old process. Each is answered "deny" (in case its script still polls), removed, and returned
         * so the app can say what was waiting. Call before [start].
         */
        fun drainOrphans(dir: File, startedBefore: Long): List<ApprovalProtocol.Pending> {
            val files = File(dir, "requests").listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
                .filter { it.lastModified() < startedBefore }.sortedBy { it.lastModified() }
            return files.mapNotNull { f ->
                val id = f.name.removeSuffix(".json")
                val parsed = runCatching { ApprovalProtocol.parseRequest(f.name, f.readText(), f.lastModified()) }.getOrNull()
                val body = runCatching { f.readText() }.getOrNull().orEmpty()
                if (!AndonProtocol.isQuestion(body)) {
                    runCatching { writeReplyFile(dir, id, ApprovalProtocol.denyJson("Outlaw was closed before the user answered.")) }
                }
                f.delete()
                parsed
            }
        }

        /**
         * First-answer-wins answer to request [id]. SEC-P5 (P5): the answer is recorded in-process in
         * [ApprovalDecisions] — the only thing any reader trusts — and then mirrored to replies/<id>.json for the record
         * and for `outlaw-ask` (andon answers carry no allow semantics). A reply file planted by a guest process is
         * neither an answer nor an obstacle: it is overwritten by the mirror. Returns false when an answer is already
         * recorded or [id] is not a request id.
         */
        fun writeReplyFile(dir: File, id: String, json: String): Boolean {
            if (!ApprovalLiveness.isSafeId(id)) return false
            if (!ApprovalDecisions.offer(dir, id, json)) return false
            runCatching {
                val replies = File(dir, "replies")
                replies.mkdirs()
                val target = File(replies, "$id.json")
                val tmp = File(replies, ".$id.${System.nanoTime()}.tmp")
                try {
                    tmp.writeText(json)
                    java.nio.file.Files.move(tmp.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
                } finally {
                    tmp.delete()
                }
            }
            return true
        }
    }
}
