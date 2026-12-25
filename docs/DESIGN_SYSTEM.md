# Outlaw design system — « tout Apple », Liquid Glass (DS-LEAD, 2026-10-17)

Owner: DS-LEAD. Audience: DS-POLISH lanes (apply), the Apple design reviewer DR-* (judge, ≥ 9/10 on sdk-33 goldens).
Source: Apple's PUBLIC Human Interface Guidelines and Liquid Glass guidance, ported to Compose. Original assets only:
Inter (OFL, `res/font/inter_variable.ttf`) for type, Lucide (ISC, `OutlawIcons`, `IosIcons`) for glyphs. NEVER SF Pro,
SF Symbols or any Apple asset. Palette stays Outlaw: Fil / Graphite / Invite + amber accent (`ui/theme/`).

Primary target: Android 13 (API 33, Guest's phone). Every rule below states its Android 13 behaviour.

## 0. Where things live
- Glass engine: `ui/glass/` — `OutlawGlassRoot` (MainActivity, one per app), `GlassController` (tier decision),
  `GlassSurface(kind)` (the ONLY place that branches on the tier), `GlassEffectsRow` (visible status + override).
- iOS components: `ui/design/ios/` — `LargeTitleScaffold`, `OutlawTabBar`, `InsetGroupedSection/Row`, `RowIconTile`,
  `SegmentedControl`, `IosToggle`, `OutlawSheet`/`OutlawSheetSurface`/`SheetGrabber`, `ContinuousCornerShape`,
  `IosType`, `IosMetrics`, `IosIcons`.
- Motion: `ui/motion/OutlawSprings.kt` (+ `motionSpec`, `LocalReducedMotion`). Haptics: `ui/haptics/` (`rememberViewHaptics`).

## 1. Materials — Liquid Glass
| tier | what draws | when (GlassPolicy) | Android 13 |
|---|---|---|---|
| A_LENS | Backdrop blur + lens refraction on bars, composer, sheet, one pill | probe p90 ≤ 12 ms @60 Hz, or « Complet » | yes (API ≥ 33) |
| B_BLUR | Haze blur (RenderEffect) on bars/composer/tab bar | default before the probe, API ≥ 31 | yes — the default |
| C_LOOK | no backdrop read: tint + rim + specular + soft shadow | power saver, thermal SEVERE, sustained jank, API < 31 | only on those triggers |
| TEINTE_SOLID | opaque tint + 1 dp border | « Verre : Teinté », high-contrast text | accessibility only |

Rules: glass is for the NAVIGATION layer only (bars, tab bar, composer, sheets, floating pills, menus). Content (cards,
messages, approval cards, lists) stays opaque — Apple's rule « don't put glass on glass / on content ». Each screen
scaffold owns ONE backdrop: its scrolling content carries `glassSource`, the glass bars are siblings drawn above it
(never children of the source). Content scrolls edge to edge UNDER the bars. Tint alpha ramps with what is under it
(`GlassContrast`). Degrade only on SUSTAINED real jank: p90 > 2 frame budgets (33.2 ms @60 Hz, 16.6 @120) in two
consecutive 3 s windows; one spike never degrades. Every reduction is VISIBLE in Réglages (« Effets de verre :
Réduits · raison ») with the manual override « Complet » (beats the governor; never beats power saver/thermal/Teinté).

## 2. Type (Inter, HIG ramp) — `IosType`
largeTitle 34/41 W700 · title1 28/34 W700 · title2 22/28 W700 · title3 20/25 W600 · headline 17/22 W600 · body 17/22 ·
callout 16/21 · subheadline 15/20 · footnote 13/18 · caption1 12/16 · caption2 11/13 W500. Negative tracking as HIG.
Dynamic type: sizes are sp; layouts must survive fontScale 1.5 (rows grow, titles wrap to 2 lines, never clip).
Chat/markdown/code keep `OutlawType` (reading density); chrome and lists use `IosType`.

## 3. Layout — `IosMetrics`
8-pt grid; layout margin 16 dp; nav bar 44 dp + status bar; minimum touch 44 dp; inset-grouped radius 16 dp
(continuous); control radius 9 dp; sheet top radius 28 dp; floating tab bar 62 dp tall, 20 dp side inset, 31 dp
radius, content bottom clearance 96 dp. Edge-to-edge always (`enableEdgeToEdge`, insets from WindowInsets) — Android 13
draws under the status and gesture bars like iOS.

## 4. Shapes
`ContinuousCornerShape(r)` everywhere a corner is visible (squircle: curve starts 1.4 r from the corner). Capsules =
`CircleShape`/50 %. No sharp Material 4 dp corners.

## 5. Navigation patterns
- Floating Liquid Glass tab bar (`OutlawTabBar`) for top-level destinations (Poste, Missions, Logiciels, Réglages);
  selected tab = amber-tinted lens capsule + amber glyph; one haptic tick per change.
- Large titles (`LargeTitleScaffold`): 34 sp title scrolls away; past 60 % of its height the inline 17 sp title fades
  in on a glass bar (collapse spring). Back = chevron-left + previous title, top-left.
- Sheets (`OutlawSheet`): grabber 36×5, detents medium/large, thick material, 28 dp corners, dimmed scrim 32 %.
- Settings-style lists (`InsetGroupedSection`/`Row`): sentence-case footnote header, rows ≥ 44 dp, 29 dp icon tiles,
  inset 0.5 dp hairlines, chevron for drill-in, iOS press highlight (no ripple).
- Controls: `SegmentedControl` (sliding raised thumb), `IosToggle` (51×31, amber when on). Menus = context menus on
  long-press (next DS lane), swipe actions on list rows (next DS lane).
- Banned in finished screens: Material `TopAppBar`, `AlertDialog` (use sheet or centered glass alert), ripple
  indications, `Switch`, `RadioButton`, `Checkbox`, `OutlinedTextField` (use iOS rounded field), `Card` elevation
  shadows on content.

## 6. Motion — `OutlawSprings`
Springs only (no linear/easing tweens) via `motionSpec(token, reduced)`: press, select, segment, collapse, sheet,
materialize, pop… Reduced motion (`LocalReducedMotion`, system animator scale 0 or the in-app switch) → cross-fades
only. Enter/exit: materialize (fade + 0.85 scale), sheets slide on the sheet spring, lists insert with enter.
Loading = shimmer on placeholders, never a bare spinner on a blank screen.

## 7. Haptics — `rememberViewHaptics()`
Tick on selection changes (tab, segment, toggle, detent), Confirm on approve, Reject on refuse/error. Respects the
haptics setting; Android 13 uses the API 30+ constants (`HapticFeedbackConstants.CONFIRM/REJECT`).

## 8. Colour, dark mode, accessibility
Graphite light/dark from `outlawColors`; amber accent for selection and primary actions only. Text on glass must pass
the legibility gate (4.5:1 body, 3:1 large) — GlassContrast ramps the tint when content is busy. High-contrast text
(Android setting) forces Teinté. TalkBack: headings marked, toggles `Role.Switch`, tabs `Role.Tab`, rows `Role.Button`.

## 9. Review checklist (DR-*)
1. glass only on navigation layer, real blur visible on sdk-33 goldens; 2. large title + inline collapse; 3. inset-
grouped lists; 4. continuous corners; 5. Inter ramp; 6. no Material leftovers from §5; 7. springs + reduced-motion
path; 8. haptics on selection; 9. dark + light + fontScale 1.5 goldens; 10. Effets de verre row present in Réglages.

## Colour tokens (DS-LEADc, DR-DSLEAD MUST-2 / NICE-3) — `IosColors` in ui/design/ios/IosTokens.kt
| Token | Light | Dark |
|---|---|---|
| groupedBackground (page behind inset-grouped lists; `LargeTitleScaffold(grouped = true)`) | #F2F2F7 | #000000 |
| groupedCell (inset-grouped card) | #FFFFFF | #1C1C1E |
| groupedCellElevated (grouped content inside sheets; selected by `LocalIosElevated`) | #FFFFFF | #2C2C2E |
| groupedSheetBackground (OutlawSheet / OutlawSheetSurface behind grouped cards) | #F2F2F7 | #1C1C1E |
| segmentTrack | #E3E3E8 | #3A3A3C |
| segmentThumb (always lighter than the track) | #FFFFFF | #636366 |
| switchOn (bright brand amber; dark amber #8A5A00 stays for text) | #F5B941 | #F5B941 |
| switchOff | #E9E9EA | #39393D |

Blur proof: `DsLeadShots.largeTitleCollapsedUnderGlass` scrolls red|blue stripes under the inline nav bar AND the
floating tab bar and asserts, for EACH bar, edge energy under the bar < 8 % of the open stripes AND the red/blue hue
difference > 10 % of the open one (a flat fill of alpha a keeps (1 - a) of both, so no flat fill passes both: only real
blur does). Regions (dp, 360-wide): nav bar side strips x 20-76 / 284-340, y 6-38; tab bar side strips x 22-40 /
320-338, 32-46 dp above the bottom edge; open stripes y 330-380. The guard decodes the committed golden, so it is
meaningful in record or verify mode (the gates run verify, where Roborazzi has just proven render == golden).

Sheets (DR-DSLEAD MUST-A): `OutlawSheet` / `OutlawSheetSurface` paint groupedSheetBackground and provide
`LocalIosElevated = true`; `InsetGroupedSection` then paints groupedCellElevated. Guard: `IosContrast.cardVisible`
(card vs background mean luminance >= 8 levels), unit-tested on the tokens and measured on the `ds_sheet` goldens.

The « Effets de verre » row (`GlassEffectsRow`) reads the person's choice from `GlassController.prefsState`
(observable), so its thumb moves on every tap even when the glass decision does not change. It is not yet hosted by
any app screen at this branch: placing it in Réglages is a DS-POLISH acceptance item.
Scope: this branch is the FOUNDATION (components, tokens, glass wiring root, governor fix). Wiring the four top-level
roots onto OutlawTabBar + LargeTitleScaffold, and placing the « Effets de verre » row in Réglages, is DS-POLISH's job.
