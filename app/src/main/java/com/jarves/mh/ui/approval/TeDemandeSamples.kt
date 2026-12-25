package com.jarves.mh.ui.approval

/**
 * Fakes for every Te demande state (WORK_BREAKDOWN §3 A), one mission story: « Webhooks Wave » in momo-api, Build
 * preset on Antigravity, Tour 1 at 14:28. Used by this lane's screenshots and by lanes N / F1 against the contract.
 */
object TeDemandeSamples {
    /** 2026-10-15 14:28:10 local-agnostic epoch used by every sample (screens show relative times only). */
    const val T0 = 1_760_538_490_000L

    val agent = AgentIdentity(preset = "Build", engine = "Antigravity", model = "Gemini 3 Flash", mission = "Webhooks Wave")

    val file = TeDemandeUiState.AskFile(
        requestId = "momo-api__f1",
        agent = agent,
        scope = "app/",
        createdAt = T0,
        files = listOf(
            AskFileRow("app/src/webhooks/WaveWebhook.kt", added = 42, removed = 0),
            AskFileRow("app/src/webhooks/Signature.kt", added = 18, removed = 3),
            AskFileRow("app/src/routes/Routes.kt", added = 2, removed = 1),
        ),
        preview = listOf(
            PreviewLine("fun verify(body: ByteArray, sig: String): Boolean {", PreviewLineKind.Added),
            PreviewLine("    val mac = hmacSha256(secret, body)", PreviewLineKind.Added),
            PreviewLine("    return mac.constantTimeEquals(sig)", PreviewLineKind.Added),
            PreviewLine("val secret = System.getenv(\"WAVE_SECRET\")", PreviewLineKind.Removed),
            PreviewLine("val secret = config.waveSecret", PreviewLineKind.Added),
            PreviewLine("}", PreviewLineKind.Added),
        ),
        moreLines = 14,
        alwaysScope = null,
    )

    val shell = TeDemandeUiState.AskShell(
        requestId = "momo-api__s1",
        agent = agent,
        scope = "momo-api",
        createdAt = T0 + 40_000,
        command = "./gradlew test --tests \"*WaveWebhookTest*\"",
        alwaysScope = "./gradlew test --tests \"*WaveWebhookTest*\"",
    )

    val network = TeDemandeUiState.AskNetwork(
        requestId = "momo-api__n1",
        agent = agent,
        scope = "docs.wave.com",
        createdAt = T0 + 20_000,
        site = "docs.wave.com",
        url = "https://docs.wave.com/business/webhooks#signature-verification",
        alwaysScope = "docs.wave.com",
    )

    val trust = TeDemandeUiState.AskTrust(
        requestId = "momo-api__t1",
        agent = agent,
        scope = "momo-api",
        createdAt = T0 - 60_000,
        projectName = "momo-api",
        runsOnItsOwn = listOf(".agents/hooks.json · 1 hook", ".mcp.json · 1 serveur MCP"),
    )

    val mcpData = TeDemandeUiState.AskMcpData(
        requestId = "momo-api__m1",
        agent = agent,
        scope = "github",
        createdAt = T0 + 10_000,
        server = "github",
        tool = "search_code",
    )

    val andon = TeDemandeUiState.AskAndon(
        requestId = "momo-api__q1",
        agent = agent,
        scope = "momo-api",
        createdAt = T0 + 50_000,
        question = "Le secret Wave doit-il venir de la config ou d’une variable d’environnement\u202F?",
        options = listOf("La config", "Variable d’environnement"),
    )

    val expired = TeDemandeUiState.AskExpired(
        requestId = "momo-api__s0",
        agent = agent,
        scope = "momo-api",
        createdAt = T0 - 700_000,
        what = "./gradlew test",
        reason = ExpiredReason.AppKilled,
    )

    /** Every §3 A state, in the order the acceptance lists them. */
    val all: List<TeDemandeUiState> = listOf(file, shell, network, trust, mcpData, andon, expired)
}
