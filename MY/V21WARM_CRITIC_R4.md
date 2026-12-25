# CRITIC R4 — v21-warm (code + security), on 4c8db37c (base f3c779b1)

Read-only. I read the R4 diff (d1de1e6e..4c8db37c), the R1–R3 reviews and the gauntlet, then grepped every ApiKeyVault writer and reader on HEAD. The worktree is clean at HEAD.

**Run facts I checked:** green4 has ended. green4.rc = 0. The build/test-results XML shows 96 classes, 434 tests, 0 failures, 0 errors; V21ClaudeWarmTurnTest is 17/17. compileOnlineDebugKotlin and compileOnlineDebugUnitTestKotlin both ran (not UP-TO-DATE) with 0 `w:` lines. The string guards (Ih27/Ih28/UxAFrench*/UxAArabic*/UpstreamName/UxAGlassReasonPlain) were in the same run, on the reworded strings.

## Scores

| Criterion | R1 | R2 | R3 | **R4** |
|---|---|---|---|---|
| Correctness | 8 | 8.5 | 9 | **9.5** |
| Guest's spec | 8.5 | 9 | 9 | **9** |
| Robustness | 7.5 | 8.5 | 9 | **9** |
| Code quality | 8.5 | 9 | 9 | **9** |
| Honesty | 8 | 8.5 | 8.5 | **9** |
| SECURITY | 7.5 | 9.5 | 9.5 | **9.5** |
| UX | n/a | n/a | n/a | n/a |

**Verdict: every score is ≥ 9. No MUST and no SHOULD. Ship the lane.** The three NITs below are optional.

## R3 items

| R3 item | Status | Evidence |
|---|---|---|
| S1: every vault write (outlaw.*, agy's key) moved the credential epoch, so « key changed » could be untrue | **Fixed** | `WarmCliSessions.vaultChanged` (CliWarmPool.kt:441) bumps only when `isCliCredential(ns)`, and still shuts every parked CLI as in v2k. An explicit `shutdownAllCli` (MainViewModel.kt:960/968, AcpAuthController.kt:57/65/73) still bumps. The reason is reworded in 7 locales to « a saved key or sign-in changed », which is now true for every trigger, including the over-inclusive ones (N1). |
| N1: dangling "\n\n" on a refusal after the spawn | **Fixed** | `paragraphPending = answerShown` (ClaudeRuntimeBridge.kt:445) sits after the 2nd check and before the 3rd. `emitAnswer` (:717) is the only place that emits AssistantDelta; both answer paths (text_delta :767, the assistant text block :787) go through it. A refusal or a silent failure never emits the break. |
| N2: third check untested | **Fixed** | `aKeyDeletedRightAfterTheReRunSpawned…` runs `shutdownAllCli()` inside the 2nd spawn, after the pre-spawn check. It asserts the localized reason, no blank paragraph, an empty stdin for the re-run, a dead process, and nothing parked. On 82868132 the old code emitted "\n\n" before the gateways started, so this test was red there (red4 agrees). |
| N3: onStdinClose lock note | **Fixed** | KDoc in FakeCliProcess. |

## The new hunt

**isCliCredential is complete in the direction that matters (security).** Every secret a CLI is launched with comes from these reads:
- Claude and dsh: `secretFor = vault.get(profile.kind.name)` (MainViewModel.kt:494/499). A ProviderKind enum name cannot contain « . » or « - », so it can never start with `outlaw.` or equal `agy-gemini-api-key`.
- `ClaudeRuntimeBridge.hello`: the same `secretFor`.
- ACP: `tokenFor = acpAuth.token`, read from `"ACP_" + engineId.uppercase()` (AcpAuthController.kt:120). Hermes and OpenClaw get OPENROUTER_API_KEY from this namespace too.
- CLI MCP config: `McpEngineServers.writeClaudeConfig` / `acpServers` build it from agy's global file, the approved project `.outlaw/mcp.json` and OutlawFilesMcp. None of them reads the vault (grep finds no Vault, SecretVault or BuiltinMcp in `mcp/`). A token in those files is in the warm key through the config text.
- Agy's key is read only by AgyKeyController and OutlawEngineWiring.sharedGeminiKey (the Outlaw engine). No CLI reads it.
- Every `outlaw.*` writer is Outlaw's own: `outlaw.vault` (KeystoreSecretVault: connectors, custom connectors, MCP OAuth, the Coffre), `outlaw.mcp` (BuiltinMcp), and `outlaw.<id>` (VaultProviderKeyStore).

So no CLI is launched with a secret under « outlaw.* » or agy's key. Every CLI namespace bumps: the ProviderKind names, `ACP_*`, and the explicit screens. The rule is a denylist, so an unknown future namespace bumps too. That is the fail-safe direction, and it is right to keep it.

**Ordering:** the turn reads `credentialEpoch` (ClaudeRuntimeBridge.kt:139) before `secretFor` (:164), and ApiKeyVault calls `changed()` after the write. The key screens' order (shutdownAllCli, then `vault.activate/remove`) leaves a gap: a turn could start between the bump and the write and read the old key with the new epoch. The vault-side bump for CLI namespaces closes that gap. Every race lands on « refused », never on « re-run with a stale key ».

**onChange signature:** there is one setter (MainViewModel.kt:534) and one invoker (ApiKeyVault.kt:19). All six `changed(...)` calls pass their own `providerId`. No test sets `onChange`, and the main and test code compile clean. The namespace string carries no secret.

**emitAnswer:** the flag is set and consumed on the same read-loop coroutine, sequentially (the max-turns branch, then the re-run's lines through `consumeClaudeJsonEvent`). "\n\n" is emitted before the text on the same emitter. There is no cross-thread access, and `@Volatile` is enough. The flag is reset per turn (:161).

**Strings:**
- No placeholders anywhere.
- French: curly ’ twice, « Renvoie » (tutoiement), and a plain space before « : », which matches the rest of strings_runtime.xml. The agreement « l’ancienne » holds.
- es, ar, hi and zh read correctly.
- ru: see N3.

**agy is behaviour-identical.** Before, an agy key write ran shutdownAllCli: epoch bump plus parked CLIs shut, with agy registered `cli = false` and untouched. Now it runs vaultChanged: CLIs shut, no bump. The epoch is read only by Claude's re-run gate. AgyKeyController and the agy bridge are not in the diff.

**SECURITY:** no regression.
- The v2k property (any vault write shuts every parked CLI and moves the pool epoch, so the running turn will not park) is kept.
- The new code logs nothing.
- The denylist is fail-safe.

## MUST
None.

## SHOULD
None.

## NIT
- **N1 — the isCliCredential KDoc overclaims (CliWarmPool.kt:446).** It says « Whether a CLI engine can be launched with a secret of vault [namespace] ». The rule also returns true for namespaces no CLI uses: `github` (DevTools, the Outlaw engine), `GITHUB_APP` (removed at every app start, MainViewModel.kt:796), and another provider's ProviderKind (e.g., an automatic NVIDIA_NIM rotation in VmSessionHost.kt:91 refuses a CLAUDE re-run in another chat). That is harmless: the reason text is still true, and only a rare re-run is refused. **Fix:** reword the KDoc to « Not known to be outside every CLI (fail-safe: an unknown namespace counts) ». If you want precision later, have the gate compare the turn's own namespace (`provider.kind.name`): record it per bump, or keep a per-namespace epoch map. Keep the denylist either way.
- **N2 — the vault hook itself is untested.** No test drives `ApiKeyVault.onChange` with a namespace, or checks that a non-CLI write still shuts a *parked* CLI. In `aVaultWriteNoCli…` the warm session is taken (in use), so nothing is parked. **Fix:** one small test. Park a session, call `WarmCliSessions.vaultChanged("outlaw.mcp")`, then assert `parkedSession() == null` and an unchanged `credentialEpoch()`. Optionally, a Robolectric `ApiKeyVault(ctx).add("outlaw.x", …)` that asserts `onChange` received "outlaw.x".
- **N3 — Russian register (values-ru/strings_runtime.xml:147).** « Отправь » (ты) sits right under « Нажмите » (вы, :146), and this file uses « Проверьте » 8 times. It is carried over from R3's string. **Fix:** « Отправьте сообщение ещё раз. »

## What is not verified
- None of this has run on a phone. The proof is JVM unit tests with FakeCliProcess, not real Claude Code inside PRoot.
- A real `error_max_turns` re-run racing a real key change has never been seen end to end.
