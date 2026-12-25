package com.jarves.mh.ui.approval

import androidx.compose.runtime.Immutable

/**
 * Immutable UI state of the Te demande card (DESIGN_DOC §3 « Te demande card », POLISH_CRITIC_v2 C1–C3).
 * One state per ask kind; the card is the same on the mission rail (lane F1), on Poste (lane N) and in the
 * notification (text only). Header = Invite mark + « Outlaw te demande »; title = the question; then the named
 * scope and the agent identity line; no letter avatar.
 */
enum class AskKind(val stateName: String) {
    FILE("ask_file"),
    SHELL("ask_shell"),
    NETWORK("ask_network"),
    TRUST("ask_trust"),
    MCP_DATA("ask_mcp_data"),
    ANDON("ask_andon"),
    EXPIRED("ask_expired"),
}

/** « Build · Antigravity · Gemini 3 Flash · Webhooks Wave » — preset · engine · model · mission, blanks skipped. */
@Immutable
data class AgentIdentity(val preset: String, val engine: String, val model: String, val mission: String) {
    fun line(): String = listOf(preset, engine, model, mission).filter { it.isNotBlank() }.joinToString(" · ")
}

/** Where the card is in its life: waiting for the person, the answer being delivered, or answered (collapsed row, MI-11). */
sealed interface AskPhase {
    data object Waiting : AskPhase
    data object Sending : AskPhase
    data class Answered(val allowed: Boolean) : AskPhase
}

enum class PreviewLineKind { Added, Removed, Context }

@Immutable
data class PreviewLine(val text: String, val kind: PreviewLineKind)

/** One 48 dp file row: path (mono, LTR) and its +/− counts. */
@Immutable
data class AskFileRow(val path: String, val added: Int, val removed: Int)

enum class ExpiredReason {
    /** The agent CLI stopped (or timed out at 600 s) before an answer: the request was denied. */
    AgentStopped,

    /** Outlaw was closed (process killed) while the agent waited (ADR 0007 §6). */
    AppKilled,
}

sealed interface TeDemandeUiState {
    /** `<slug>__<id>` of the request file. */
    val requestId: String
    val kind: AskKind
    val agent: AgentIdentity
    /** Named scope shown under the title: a folder (« app/ »), a site (« registry.npmjs.org »), a project (« momo-api »). */
    val scope: String
    val createdAt: Long
    val phase: AskPhase

    /** Edit / create / delete files. [preview] holds at most [PREVIEW_LINES] lines; [moreLines] feeds « ⋯ N lignes de plus · Voir tout ». */
    @Immutable
    data class AskFile(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val files: List<AskFileRow>,
        val preview: List<PreviewLine>,
        val moreLines: Int,
        val delete: Boolean = false,
        /** Non-null only when « Toujours autoriser » may be offered (I5 guard: `canAlwaysAllow`). */
        val alwaysScope: String? = null,
        /** H8: the hunks of a multi-hunk edit, offered as checkboxes (empty = whole change only). */
        val hunks: List<HunkChoice> = emptyList(),
        override val phase: AskPhase = AskPhase.Waiting,
        /** Approvals rework: the classifier's kind (« L’agent veut … », « Toujours pour ce projet »); null = the classic card. */
        val wants: com.jarves.mh.hooks.ActionKind? = null,
    ) : TeDemandeUiState { override val kind get() = AskKind.FILE }

    /** A shell command, full, mono, wrapped, selectable. */
    @Immutable
    data class AskShell(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val command: String,
        val alwaysScope: String? = null,
        override val phase: AskPhase = AskPhase.Waiting,
        /** Approvals rework: the classifier's kind (« L’agent veut … », « Toujours pour ce projet »); null = the classic card. */
        val wants: com.jarves.mh.hooks.ActionKind? = null,
        /** Design critic B1 R2 M3: the family « Toujours pour ce projet » would cover (« npm »); null = this exact command. */
        val family: String? = null,
    ) : TeDemandeUiState { override val kind get() = AskKind.SHELL }

    /** A network access: the site first, then the whole URL. */
    @Immutable
    data class AskNetwork(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val site: String,
        val url: String,
        val alwaysScope: String? = null,
        override val phase: AskPhase = AskPhase.Waiting,
        /** Approvals rework: the classifier's kind (« L’agent veut … », « Toujours pour ce projet »); null = the classic card. */
        val wants: com.jarves.mh.hooks.ActionKind? = null,
    ) : TeDemandeUiState { override val kind get() = AskKind.NETWORK }

    /** « Faire confiance à ce projet ? » (I5 project trust, before the first run in an imported project). */
    @Immutable
    data class AskTrust(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val projectName: String,
        /** What the project would run on its own (hooks, MCP servers, scripts), one per line; may be empty. */
        val runsOnItsOwn: List<String>,
        override val phase: AskPhase = AskPhase.Waiting,
    ) : TeDemandeUiState { override val kind get() = AskKind.TRUST }

    /** An MCP server would use mobile data (I5 warning). */
    @Immutable
    data class AskMcpData(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val server: String,
        val tool: String,
        override val phase: AskPhase = AskPhase.Waiting,
    ) : TeDemandeUiState { override val kind get() = AskKind.MCP_DATA }

    /** Andon: the agent asks a question (`outlaw-ask`); free-text answer, up to 4 suggested options. */
    @Immutable
    data class AskAndon(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val question: String,
        val options: List<String>,
        override val phase: AskPhase = AskPhase.Waiting,
        /** 0.2.1: the agent's recommended answer, first in [options] and picked in advance. */
        val recommended: String? = null,
        /** 0.2.5 (CopilotKit / AG-UI human in the loop): [options] are plan steps the person ticks (all ticked first). */
        val multiple: Boolean = false,
    ) : TeDemandeUiState { override val kind get() = AskKind.ANDON }

    /** « Demande expirée » + Reprendre (re-runs the turn; the agent asks again). [what] = the command / file / question. */
    @Immutable
    data class AskExpired(
        override val requestId: String,
        override val agent: AgentIdentity,
        override val scope: String,
        override val createdAt: Long,
        val what: String,
        val reason: ExpiredReason,
        override val phase: AskPhase = AskPhase.Waiting,
    ) : TeDemandeUiState { override val kind get() = AskKind.EXPIRED }

    companion object {
        /** Preview lines shown in the card before the fold row (DESIGN_DOC §3: 3-line preview per file, C2). */
        const val PREVIEW_LINES = 6
    }
}

/** True while the card still asks something of the person (Waiting or Sending, not expired). */
val TeDemandeUiState.isOpen: Boolean
    get() = kind != AskKind.EXPIRED && phase !is AskPhase.Answered

/** Approvals rework: what the agent wants, when the level's classifier named it (Auto/Libre); null = the classic card. */
val TeDemandeUiState.wantsOrNull: com.jarves.mh.hooks.ActionKind?
    get() = when (this) {
        is TeDemandeUiState.AskFile -> wants
        is TeDemandeUiState.AskShell -> wants
        is TeDemandeUiState.AskNetwork -> wants
        else -> null
    }

/**
 * Design critic B1 R2 M3: the family (« npm ») a « Toujours pour ce projet » from this card would cover — set by the
 * broker for a plain command whose kind stays inside the project (its SAFE family rule); null = exact match.
 */
val TeDemandeUiState.alwaysFamilyOrNull: String?
    get() = (this as? TeDemandeUiState.AskShell)?.family?.takeIf { alwaysScope != null }

/** « Toujours autoriser » scope when the I5 guard allows offering it, else null. */
val TeDemandeUiState.alwaysScopeOrNull: String?
    get() = when (this) {
        is TeDemandeUiState.AskFile -> alwaysScope.takeUnless { delete }
        // 0.2 (Guest's rule, design audit C3): never for the network, a push, a secret or a path elsewhere.
        is TeDemandeUiState.AskShell -> alwaysScope.takeIf { wants == null || com.jarves.mh.hooks.ApprovalPolicy.rememberable(wants) }
        is TeDemandeUiState.AskNetwork -> null
        else -> null
    }

/** H8: one hunk of a multi-hunk edit (id from HunkReview.parse of the request's diff), a checkbox on the card. */
@Immutable
data class HunkChoice(val id: String, val path: String, val header: String, val added: Int, val removed: Int)
