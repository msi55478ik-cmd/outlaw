# OUTLAW — DESIGN LOOP WITH A CRITICAL JUDGE (Guest, Nov 9, 1:47 PM)
Guest's words: « Fais le meilleur design possible, fais le maximum d'itérations avec un juge très critique ; tant que tout n'est pas parfait il reprend, ne vous arrêtez pas tant que tout n'est pas parfait. »

Paths: inspi/ = /home/user/tab/files/inspi ; repo = /home/user/tab/tasks/836e98bb-d049-4b05-aa94-b12c3a0b140f ; worktree = repo/work/v027 (branch v027).
Read first: inspi/BIBLE_REF/BIBLE_REF.md (+ its captures and contact sheets), AND the earlier refs it links (inspi/x-refs/ ~347 images, inspi/{grok,muse,hark,claude-vid,dot}-*.jpg, notes-*.md, DOT_MUSE.md) — OpenAI, Dots, Grok Bot, Muse, Hark, Claude count as much as Buzz/Hermes/DeepSeek; inspi/BIBLE_OUTLAW.md, inspi/HANDOFF-027.md, inspi/DEMANDES_GUEST.md.
Never stash, reset, push or rewrite history. One commit per fix. Update inspi/HANDOFF-DESIGN.md after every commit (the next builder resumes from it).

THE LOOP (repeat until the judge passes every screen two rounds in a row):
1. Render every main screen with Robolectric screenshots, Light + Dark, plus one RTL: home/empty, normal chat (working / done / error / approval), agent chat, agent list, room (Buzz style: threads, reactions, mentions), settings, sessions list, model sheet, image viewer, onboarding.
2. JUDGE: spawn ONE independent worker (tab_start_task, kind "image") that sees only the renders, the matching BIBLE_REF reference captures side by side, and the rules below — not your code or your reasoning. Ask it to score each screen 0–10 against the reference and list every flaw concretely (spacing in dp, type size, hierarchy, alignment, contrast, visible machinery, anything « générique / fait par IA »). Tell it to be harsh: 9+ only if it looks like it shipped from Claude, ChatGPT or Hermes Mobile.
2b. RESEARCH each round (Guest, 1:47 PM: « Fais des recherches, itère »): for every screen under 9, search for 2–3 more real references (App Store/Play screenshots, Mobbin-style galleries, GitHub repos with a permissive licence, design posts) before fixing, and add them to inspi/BIBLE_REF/captures/extra/.
3. Fix the flaws (red test first where the flaw is behavioural). Re-render. Back to step 2 with a fresh judge.
Stop only when every screen scores ≥ 9 two rounds in a row, or at 2 GB free disk.

RULES (Guest > bible > this brief):
- Hide the machinery: no durations, tool names, engine or model names in the chat, mode chips, raw errors, monospace commands or step cards. Work shows as one quiet shimmer line, folded, with plain sentences on tap. « Ce que j'ai fait » carries no duration (Hermes shows « Worked 1m35s · 28 tools »; we do NOT).
- NASA blue #0B3D91 Light (#105BD8 accent text), #8BA6CA Dark; white/grey surfaces, hairlines, sentence-case, Lucide icons, 48 dp targets, AA contrast, 7 locales + RTL.
- No « Bientôt », dead buttons, mascots or starter cards. Copy real reference patterns from the bible; adapt only the palette.
- Every new Regex must pass V0252IcuRegexGuardTest. Edit files with Python string replace.
- Builds go through g.sh plus flock /tmp/outlaw-gradle.lock; every call bounded with timeout -k 5 N, N ≤ 240; delete temp dirs after each run.
- Version stays as is. Do NOT build a release APK. RULE #1: a progress report is never your final answer.

FINAL REPORT (plain French): rounds done; per-screen score history; before/after sheet at inspi/v027/design_loop_avant_apres.jpg (readable at phone size); any remaining flaws.


## BE AMBITIOUS — deeper, not bigger (Guest, 4:02 PM: « Utilise le skill » be-ambitious; skill in inspi/skills/be-ambitious/SKILL.md)
Applied to this loop (field: product UI design for a mobile AI app). Same scope, higher standard:
1. What a top pro does that we don't: fix the SYSTEM before the screens. One token sheet (type scale, spacing 4/8 grid, radii, colour roles light/dark) that every screen uses; most judge flaws (stray colours, dark bubble, invisible field, under-48 dp targets) are token bugs. Real content in the renders (real French conversation, long names, 3-line messages, Arabic), never placeholder text. Every state of each screen, not only the happy one.
2. Rawest material: the reference apps' own CODE where the licence allows (Buzz Apache, OpenClaw/Clawboo MIT, OpenMuse/OpenDots MIT): copy their actual dimensions, font sizes, paddings and component structure from source, not from eyeballing screenshots. Material 3 spec values for anything else.
3. Methods: Roborazzi screenshot diffs per round; computed WCAG contrast for every text/background pair (a test, not a guess); Compose semantics test for 48 dp touch targets; font scale 1.3 and 0.85 renders; pseudo-locale (long strings) plus Arabic RTL; a side-by-side overlay at the same size and the same dp grid against the reference.
4. External check, other than us: a BLIND judge round. Mix 1 of our screens with 2 real reference screens, unlabelled, recoloured to our palette; ask which one is « fait par IA / pas pro ». PASS = the judge can't single ours out on ≥ 10 of 13 screens, plus ≥ 9 in the scored round. Also the automated checks: 0 contrast failures, 0 targets under 48 dp, 0 machinery strings (grep the renders' text for durations, « étape », tool or model names).
