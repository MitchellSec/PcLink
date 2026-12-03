# PC Link — Design System

Inspired by the *ergonomics* of One UI (content in the lower, thumb-reachable half; large calm headers;
grouped rounded cards) — not its visuals or branding. Identity: **quiet, precise, technical**. Blue is a
signal, not a decoration.

## Color tokens

| Token | Light | Dark | Use |
|---|---|---|---|
| `background` | `#F5F7FA` | `#09090B` | App canvas |
| `surface` | `#FFFFFF` | `#111827` | Cards, sheets |
| `surfaceVariant` | `#EBEEF3` | `#1A2232` | Grouped rows, inputs |
| `primary` | `#0066FF` | `#3D8BFF` | Primary action, selected state, connection, charts |
| `onPrimary` | `#FFFFFF` | `#FFFFFF` | Text on primary |
| `secondary` | `#334155` | `#CBD5E1` | Secondary buttons/icons |
| `text` | `#0B1220` | `#F5F7FA` | Body text |
| `textMuted` | `#5B6475` | `#94A3B8` | Captions, labels |
| `border` | `#DDE2EA` | `#232C3D` | Hairlines (1 px) |
| `success` | `#12805C` | `#34D399` | Online, healthy |
| `warning` | `#B25E09` | `#FBBF24` | Elevated temperature, low disk |
| `error` | `#C8312B` | `#F87171` | Failure, destructive |

Contrast: every text/background pair ≥ 4.5:1 (checked for `text`, `textMuted`, `onPrimary`/`primary`).
Rules: at most **one** primary-filled element per screen region; no gradients on surfaces, no glass, no
neon glow; elevation via 1 px border + subtle tonal shift, shadows only on floating elements (≤ 8 % alpha).

## Typography
* Android: system default (Roboto / One UI Sans on Samsung) — no bundled font, smaller APK, native feel.
* Windows: Segoe UI Variable (system).
* Website: **Inter Tight** for display, **Inter** for text, **JetBrains Mono** for metrics/code (Google Fonts, OFL).

Scale (sp/px): Display 34/40 semibold · Title 22/28 semibold · Headline 18/24 medium · Body 15/22 regular ·
Label 13/18 medium · Caption 12/16 regular · Metric 28/32 mono medium (tabular figures).

## Shape & spacing
Radius: 8 (inputs, chips) · 16 (cards) · 24 (sheets, large cards) · full (pills, FAB).
Spacing grid 4 dp: 4, 8, 12, 16, 20, 24, 32, 48. Screen gutter 20 dp phone / 32 dp tablet.
Touch targets ≥ 48 dp. Primary actions sit in the bottom 40 % of the screen on phones.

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
