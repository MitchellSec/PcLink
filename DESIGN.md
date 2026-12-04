# PC Link — Design System

Direction **"Signal Room"** (redefined 2026-12-03): an instrument panel for your own PCs. Graphite neutrals,
a single **ember** signal colour, monospace readouts and labels. Ergonomics keep the One UI lesson (content and
primary actions in the thumb-reachable lower half; large calm headers) — not its visuals. Ember marks the one
thing that matters in a region: the primary action, the active session, the live line in a chart.

Signature elements: mono uppercase **overline** labels (`01 — HOW IT WORKS`, `CPU`), a short 2 px ember tick on
top of the active item (steps, nav, download card), hairline grids instead of card walls, the dashed
**session link** joining PC and phone in illustrations.

## Color tokens

| Token | Light | Dark | Use |
|---|---|---|---|
| `background` | `#F3F3EF` | `#0C0D0F` | Canvas (warm paper / graphite) |
| `surface` | `#FFFFFF` | `#141619` | Cards, sheets |
| `surfaceVariant` | `#E9E9E3` | `#1C1F23` | Tiles, inputs, code |
| `primary` (ember) | `#C2430E` | `#FF7A3D` | Primary action, active session, chart line |
| `onPrimary` | `#FFFFFF` | `#160903` | Text on primary (dark ink on ember in dark) |
| `primarySoft` | ember 12 % | ember 14 % | Selected chip, tray pill, chart area |
| `secondary` | `#3A3D42` | `#C9CCD1` | Secondary text/icons |
| `text` | `#121314` | `#EDEEF0` | Body text |
| `textMuted` | `#5C5F66` | `#8D929B` | Captions, overlines |
| `border` | `#D9D9D1` | `#25282D` | Hairlines (1 px) |
| `borderStrong` | `#C3C3BA` | `#33373D` | Outlined buttons, focused frames |
| `success` | `#1A7F4E` | `#3ECF8E` | Online, healthy |
| `warning` | `#9A6A00` | `#F2C14E` | Preview, elevated temperature, relay |
| `error` | `#C0322B` | `#FF6B63` | Failure, destructive (dark ink on it in dark) |

Contrast: text/background pairs ≥ 4.5:1 (`onPrimary` on `primary` both themes; white on ember `#C2430E` ≈ 5:1).
Rules: one ember-filled element per region; ember is never decoration; no gradients on surfaces, no glow, no glass
(the sticky web header may blur). Elevation = 1 px border + tonal step; shadows only on floating elements.

## Typography
* Android: system sans (Roboto / One UI Sans) + system monospace for metrics and overlines — no bundled font.
* Windows: Segoe UI Variable + Cascadia Mono.
* Website: **Geist** (display and text) and **Geist Mono** (metrics, overlines, code) — Google Fonts, OFL.

Scale (sp/px): Display 34/38 semibold −0.8 tracking (web hero up to 76 px, −0.045 em) · Title 22/28 semibold ·
Headline 18/24 medium · Body 15/22 · Label 13/18 medium · Caption 12/16 · **Overline 11/14 mono medium, uppercase,
+0.6 tracking** · Metric 28/32 mono medium, tabular, −0.6 tracking.

## Shape & spacing
Radius: 6 (tiny) · 10 (inputs, chips, tiles, buttons) · 14 (cards) · 22 (sheets, phone-sized panels) · full (pills).
Spacing grid 4 dp: 4, 8, 12, 16, 20, 24, 32, 48. Screen gutter 16–20 dp phone / 32 dp tablet / 40 px web.
Touch targets ≥ 48 dp. Primary actions sit in the bottom 40 % of the screen on phones.

Previews: [docs/design/android-preview.html](docs/design/android-preview.html) (Android screens, simulated values).

## Motion
Durations: 120 ms (micro), 220 ms (component), 320 ms (screen). Easing: emphasized decelerate
`cubic-bezier(0.05, 0.7, 0.1, 1)` for enter, standard `cubic-bezier(0.2, 0, 0, 1)` otherwise.
* Connection indicator: 1.6 s soft pulse **only while connecting**; steady when connected.
* Metric values animate (number tween ≤ 300 ms); charts slide, never re-draw from zero.
* Reduced motion (Android `ANIMATOR_DURATION_SCALE == 0`, Windows "Animation effects off",
  `prefers-reduced-motion`): replace motion with instant state changes / fades ≤ 100 ms.
* No animation runs on the remote-desktop surface while streaming.

## Components (implemented per platform)
Buttons (filled, tonal, outlined, text, destructive) · Cards (static, expandable) · Connection badge
(online / connecting / offline / relay / tailscale) · Metric tile · Sparkline & area chart · Linear/circular
progress · Bottom sheet · Dialog (confirm / destructive) · Menus · Text fields · Skeleton · Empty state ·
Error banner with retry.

## Logo
Mark: a rounded laptop outline and a phone outline offset to its lower right, joined by a single
electric-blue link segment. Assets in [`assets/branding`](assets/branding).
