---
name: pclink-design-system
description: PC Link design tokens, components, typography and motion rules shared by Android, Windows and the website. Use when building or reviewing any UI.
---
# Design system
Follow DESIGN.md exactly: tokens (background, surface, surfaceVariant, primary, secondary, text, textMuted, border, success, warning, error) for light and dark.
- Blue only for primary actions, connection state, charts and selection.
- No gradients on surfaces, no glassmorphism, no neon, minimal shadow.
- Thumb-zone layout on phones; large calm titles; grouped rounded cards (16/24 radius).
- Motion 120/220/320 ms; honor reduced motion; never animate over the remote video.
- States for every data view: loading (skeleton), empty, error with retry, content.
## Validation
Contrast checked; screenshots of light/dark in PR; TalkBack/Narrator labels present.
