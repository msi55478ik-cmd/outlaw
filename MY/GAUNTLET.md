# v2k gauntlet (warm sessions for every CLI engine)

Branch v2k (base v2 7d31356f). Builder = me (task fc177c49); critics = independent read-only code+security reviewers
(R1 → MY/CRITIC_R1.md, R2 → MY/CRITIC_R2.md, R3 → MY/CRITIC_R3.md). Target ≥ 9 everywhere, ≤ 4 rounds.
Nothing here has run on a real phone or against the real Claude Code / dsh / ACP CLIs.

| Criterion | R1 critic | R2 critic | R3 critic (c5b5d1c3) | Builder after R3 fixes (a1d44c52) |
|---|---|---|---|---|
| Correctness | 7 | 6 | 8.5 | 9 |
| Guest's spec | 7 | 8 | 9 | 9 |
| Robustness | 6 | 7 | 8 | 8.5 |
| Code quality | 7.5 | 6.5 | 8 | 8.5 |
| Honesty | 7 | 7.5 | 8.5 | 9 |
| SECURITY | 6 | 7.5 | 9 | 9 |
| Design / copy | n/a | n/a | n/a | n/a: v2k adds no screen, no string and no copy, so no golden can change |

Below 9 after round 3: robustness and code quality (R3 critic 8). The gap is one item, the missing bridge-level warm-turn
test (R3 S4, see Open). I am not claiming 9 for those without that test.

## Round 1 → b681b58b
- M1: a warm session outlived a key delete, sign-out or engine switch that landed mid-turn. Fixed with a pool epoch: a
  turn that saw a shutdown never parks.
- M2: the Coffre, connector and MCP screens wrote keys without the view model. Every ApiKeyVault write now ends the warm
  CLIs.
- M3: « Vider le cache » deleted the output file of a parked CLI. It now ends the warm CLIs first.
- S1: the warm answer is the replay of this message, and the turn reads from past it. S2: cold first event 90 s. S3: async
  warm write. S4: a silent kept-alive turn closes stdin. S5: max-turns guard. S6 rejected: AcpPermissionGate only picks
  allow_once. S7: runtimes with no warm process shut nothing. S8: +5 tests. S9: agy is never ended by another engine.
  Also N2, N4, N5, N6, N7.

## Round 2 → c5b5d1c3
- M1: restored ApiKeyInfo and ApiKeyCredential (my edit had cut them).
- S1: a taken session that is not parked again is shut with its gateway (holds the key) and its log. S2: the epoch is read
  before any secret. S3: dsh cast warning removed. S4: retire only on evidence. S5: silence limit 10 min. S6: the cache
  clear ends agy too, through agy's own shutdown. Also N2, N3, N4, N5.

## Round 3 → a1d44c52 (R3: no MUST)
- S1: monotonic idle clock, reschedule capped at the timeout.
- S2: the taken session is tracked before its liveness check, as a turn-local (N1).
- S3: subagent round-trips ignored; error_max_turns counted as cross-message evidence.
- N2: cancelled idle tasks leave the queue. N3: comment added.

## Open
- No test drives ClaudeRuntimeBridge, DshRuntimeBridge or AcpRuntimeBridge through a real warm turn (R3 S4). A small
  spawn-override seam inside freshUnlessStopped would allow it. Proposed for 2.1, not done. The park/no-park branches are
  covered at pool level only.
- R1 N1 (gateway started then dropped on a warm turn), R1 N3 (version read per turn), R1 N8 (an ACP token change ends
  every CLI) and R2 N1 (every vault write ends the warm CLI). All safe: they cost warm hits, not security.
- Real CLI behaviour is unverified: Claude stream-json replay and EOF mid-turn were read from its binary and SDK types,
  dsh from its SDK README.
