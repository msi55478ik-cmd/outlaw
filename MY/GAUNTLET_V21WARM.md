# GAUNTLET v21-warm (worker 8df8bfd8)

Base f3c779b1. Commits: edb5bc48 (seam + bridge warm-turn tests + guard + wiring-test sleeps), 9d630e37 (test tidy), 17287fbf (S3 re-run + subagent end_turn guard + test warning).

## Test runs
- red1 @9d630e37: 27 tests, 2 failed (V21ClaudeWarmTurnTest S3 re-run, subagent end_turn: expected red), rc=1, 1 warning (test Unit expr, fixed in 17287fbf).
- green1 @17287fbf: 403 tests / 86 classes, 0 failures, rc=0, 0 warnings (V21* warm-turn x3, agy guard, V2k*, Claude*, Dsh*, Acp*, Agy*, Perf127*, Warm*, Fix128*, ArchH*, NeverAutoApproveInvariantTest).

## Rounds
- R1 (critic f0933783, on 17287fbf): correctness 8, spec 8.5, robustness 7.5, quality 8.5, honesty 8, security 7.5.
  MUST M1 (re-run after a key delete during the warm turn starts a new key-holding process; also found by me independently). SHOULD S1 (--resume on a session the guest may not hold), S2 (subagent text in the answer; two tests accepted it), S3 (re-run gateway + stop during re-run untested). NIT N1-N6.
  Response: red tests f6ee4734 -> red2: 15 tests, 4 failed exactly M1/S1/S2x2 for the stated reasons (rc=1); the S3 coverage tests (gateway, stop during re-run), the seam guard (N2) and the anchored agy regex (N3) passed at once (coverage, no behaviour change).
  Fixes 6451ca1b: M1 epoch check at the max-turns line + check() before the re-run spawn; S1 guestSessionExists; S2 isSubagentLine skips subagent text/thinking/stream_event (tool cards stay as progress); N1 ClaudeCliInvocation.MAX_TURNS; N4 comment; N5 waitFor(2 s) on the retired warm process. N6 (stop through stopAction) not added: both paths set userStopRequested; the abandoned attempt's open tool cards stay on screen (state, not hidden).
- green2 @6451ca1b: 408 tests / 86 classes, 0 failures, rc=0, 0 warnings.
- R2 (critic 92ab6dea, on 6451ca1b): correctness 8.5, spec 9, robustness 8.5, quality 9, honesty 8.5, security 9.5. No MUST. R1 verified closed in code (M1 both windows, S1, S2, N1-N5).
  SHOULD S1: the gate used the pool epoch, also bumped by a trim / « Libérer » / another engine's turn -> re-run refused with a message blaming the key. SHOULD S2: the check() window untested; raw English message. NITs N1 (rely on is_error), N2 (no paragraph break), N3 (spawn race), N4 (argv-list false pass across lines).
  Response: red tests 8e06c549 (+ rt_claude_key_changed_mid_turn in 7 locales, FakeCliProcess.onStdinClose) -> red3: 17 tests, 4 failed exactly (trim re-run, two paragraphs, M1 localized reason, check()-window localized reason), rc=1; guard N4 cases passed (test-side).
  Fixes d1de1e6e: WarmCliSessions.credentialEpoch (bumped only by shutdownAllCli: key delete/change, sign-out); refusal = ProviderSessionException(localized) at the max-turns line, before the re-run spawn, and right after the spawn (destroyForcibly); answerShown -> "\n\n" before the re-run's answer.
- green3 @d1de1e6e: 411 tests / 86 classes, 0 failures, rc=0, 0 warnings (GREEN set + V21TestSeamGuardTest + ApiKeyVault* + AcpAuth*); V21ClaudeWarmTurnTest 14/14.
- str3 (string guards: French apostrophe/tutoiement/guillemets/units, Arabic dot/percent, upstream names, glass reason) on the tree of 82868132: rc=0, 0 warnings.
- R3 (critic 8c019de6, on d1de1e6e): correctness 9, spec 9, robustness 9, quality 9, honesty 8.5, security 9.5. No MUST. All R2 items verified closed in code.
  SHOULD S1: credentialEpoch moved on EVERY vault write (ApiKeyVault.onChange), incl. Outlaw's own engine (MCP OAuth refresh, Coffre) and agy's key -> « key changed » could be untrue. NIT N1 dangling "\n\n" on a refusal after the spawn; N2 third check untested; N3 onStdinClose lock note.
  Response: red 82868132 (+ behaviour-neutral refactor: ApiKeyVault.onChange carries the namespace; WarmCliSessions.vaultChanged(ns) = shutdownAllCli()) -> red4: 17 tests, 2 failed exactly (outlaw.*/agy write cancelled the re-run; blank paragraph after the post-spawn refusal), rc=1; the CLI-key write refusal test passed (coverage); N3 KDoc.
  Fixes 4c8db37c: vaultChanged bumps the epoch only for isCliCredential(ns) (not « outlaw.* », not AgyKeyMode.VAULT_ID; every parked CLI is still shut on every vault write, as in v2k); explicit shutdownAllCli (key screens, ACP sign-in/out) still bumps; reason reworded to « a saved key or sign-in changed » (7 locales); paragraphPending -> "\n\n" emitted with the re-run's first answer text (emitAnswer).
- green4 @4c8db37c: 434 tests / 96 classes, 0 failures, rc=0, 0 warnings (GREEN set + seam guard + ApiKeyVault* + AcpAuth* + string guards Ih27/Ih28/UxAFrench*/UxAArabic*/UpstreamName/UxAGlassReasonPlain).
- R4 (critic 52d37182, on 4c8db37c), last round: correctness 9.5, spec 9, robustness 9, quality 9, honesty 9, security 9.5. No MUST, no SHOULD. Verdict: ship.
  Open NITs (optional, not done): N1 isCliCredential KDoc overclaims (the denylist also counts github/GITHUB_APP/another provider's kind: fail-safe, only a rare re-run refused); N2 no test drives ApiKeyVault.onChange itself nor a parked CLI shut on a non-CLI write; N3 Russian string uses « Отправь » (ты) where the file uses вы.

## Score table
| Round | Correctness | Spec | Robustness | Quality | Honesty | Security |
|---|---|---|---|---|---|---|
| R1 | 8 | 8.5 | 7.5 | 8.5 | 8 | 7.5 |
| R2 | 8.5 | 9 | 8.5 | 9 | 8.5 | 9.5 |
| R3 | 9 | 9 | 9 | 9 | 8.5 | 9.5 |
| R4 | 9.5 | 9 | 9 | 9 | 9 | 9.5 |

## Not verified on a phone
All proof is JVM unit tests with FakeCliProcess (bridge-level, real bridges, fake CLI); no real Claude Code / dsh / ACP inside PRoot, no real error_max_turns re-run, no real key change racing a re-run, no real gateway on the itel. The agy guard is a source scan plus parser proofs, not a live network restart.
