# Roadmap

Status legend: ✅ done & tested · 🟡 implemented, needs manual/hardware validation · 🚧 in progress · ⏳ not started.
Live status is tracked in [PROGRESS.md](PROGRESS.md).

| Stage | Scope |
|---|---|
| 0 — Preparation | environment analysis, skills, agents, architecture, contracts, initial docs, feasibility notes |
| 1 — Foundation | monorepo, projects for all 4 components, DB + Flyway, Docker, CI, design system |
| 2 — Auth & devices | register/login/verify/reset, rotating tokens, device identity, QR + code pairing, revocation, multiple PCs |
| 3 — Agent & monitoring | Windows service, SessionHost, IPC, tray, real telemetry, Android + Windows dashboards |
| 4 — Connectivity | WebSocket, signaling, STUN/TURN, Tailscale mode, reconnection, session security |
| 5 — Remote control | capture, H.264 HW/SW encode, decode, audio (WASAPI→Opus), mouse, keyboard, touchpad, rotation, multi-monitor, adaptive quality |
| 6 — Remote management | files & transfers, clipboard, processes, apps, power, Wake-on-LAN, media, screenshots |
| 7 — Gamer mode | virtual controls, Bluetooth gamepads, mapping, profiles, overlay, metrics |
| 8 — Experience | visual polish, motion, themes, localization, notifications, accessibility, branding |
| 9 — Security & quality | audit, STRIDE review, integration/perf tests, fixes, dependency review |
| 10 — Distribution | APK, AAB, EXE installer, updater, GitHub Actions releases, website, docs |

## Release plan (decided 2026-12-05)

Work ships in small versions, most important first. A version is done when its features have tests, were tried on a
real phone + the dev PC (recorded in PROGRESS.md), the Android APK is published (in-app update) and the Windows
installer is rebuilt. Android `versionName` follows the version; the next version starts only when the current one is
done. Stages above stay as the long-term map.

| Version | Theme | Scope | Why this order |
|---|---|---|---|
| **0.3.0** | Power | ✅ published 2026-12-05 (status-bar fix shipped inside 0.4.0). Lock / sleep / restart / shut down. Publish, real-phone test, confirm HKCU Run after a reboot, tray icon check, status-bar icons on the light theme. | Finishes what is built; first real "act on the PC" feature. |
| **0.4.0** | Quick controls | ✅ published 2026-12-05 (real-phone test pending). Media keys + volume (`MEDIA_*`), screenshot (`SCREENSHOT`, `MONITOR_LIST`), processes list / end task (`PROCESS_*`, protected list). Reuses the command pipeline from 0.3.0. | High daily value, low cost: no new transport. |
| **0.5.0** | Reliable monitoring | ✅ published 2026-12-05. Telemetry history (5-min snapshots, `/telemetry/history`, charts), retention jobs, alerts in the app (PC offline, CPU temp / disk thresholds) as local notifications, "pause remote access" in the tray menu. | Makes the monitor useful over time; pause is required before screen access. |
| **0.6.0** | See the screen | ✅ published 2026-12-05. View-only live screen: `DESKTOP` sessions with `connectionMethod: RELAY` (JPEG frames PC → personal server → phone, back-pressure, ≤ 8 fps, 1280 px), monitor pick, PC notice + tray "stop" item, ends on pause / permission loss / phone leaving. | The core feature; split from control to land it safely. The relay reuses the screenshot path, so it works on the LAN and over Tailscale with no new transport. |
| **0.7.0** | Control the screen | ✅ published 2026-12-05. Mouse (tap = click, double tap, long press = right click, drag), wheel, keyboard (typing + special keys, Ctrl+C / Ctrl+V) over the 0.6.0 RELAY session: `session.input` WS messages, ≤ 60/s, only the session's user, re-checked by the agent (REMOTE_CONTROL, not paused) and injected with SendInput in physical pixels. | Control was the most asked-for piece; the relay already works on the LAN and over Tailscale. |
| **0.8.0** | Smoother relay | ✅ published 2026-12-05. One frame in flight (the PC captures while the phone downloads), identical frames skipped, AUTO quality that moves between 800 and 1920 px by measured frame time, phone choice Auto / Nítida / Rápida (`session.quality`), up to ~20 fps, phone decodes while fetching the next frame. | Biggest speed-up for the least risk: same transport, works on the LAN and over Tailscale. |
| **0.8.1** | More fps | ✅ published 2026-12-05. DXGI Desktop Duplication capture (~11 ms per 1080p frame against ~100 ms with GDI, only changed frames), GDI fallback, ≤ 30 fps, AUTO 800–1600 px. Agent only. | The PC capture was the bottleneck after 0.8.0. |
| **0.9.0** | Video | ✅ published 2026-12-06. Hardware H.264 (Quick Sync / NVENC / AMF through Media Foundation) over the RELAY session: ~60 fps on the dev PC, phone hardware decoder, JPEG fallback when the PC has no encoder. | The fps the user asked for, on the transport that already works on the LAN and over Tailscale. |
| **0.9.1** | Audio | ✅ published 2026-12-06. The PC's sound on the phone during the live screen: WASAPI loopback of the default playback device, 16-bit PCM over the RELAY session (~1.5 Mbit/s), at most ~250 ms behind, "Som ligado / Sem som" on the phone. | Simple PCM first; Opus comes with the direct path. |
| **0.9.2** | Dashboard pairs | ✅ published 2026-12-06 (Android only). CPU % beside GPU %, CPU temperature beside GPU temperature (the GPU with a sensor, usually the dedicated card); RAM, other GPUs, disks and network after. | User request. |
| **0.9.3** | Movable tiles | ✅ published 2026-12-06 (Android only). Touch and hold a tile on the PC page and drop it on another to swap them; the order is kept per PC on the phone, "Restaurar ordem dos blocos" brings the default back; screen readers get move earlier / later. | User request. |
| **0.9.4** | Clipboard text | ✅ published 2026-12-06. Send text from the phone to the PC's clipboard and fetch what is copied on the PC; needs the Clipboard permission, a notice on the PC each time, the text is never stored on the server (in-memory hand-off, 2 min, read once). | User asked to keep updating; files stay in 0.10.0. |
| **0.9.5** | Files | ✅ published 2026-12-06. Browse Desktop, Documents, Downloads, Pictures, Music and Videos of the PC, save a file on the phone, send a file to Downloads\PC Link (never overwriting); 2 MiB chunks through the command pipeline, held in memory only; FILES permission, a notice on the PC each time, no `..` or links. | Asked to keep updating; works wherever commands work, no data channel needed. |
| **0.9.6** | Streaming contínuo | ✅ 2026-12-06. Video and sound on one long HTTP response (no request per unit), AAC sound at ~128 kbit/s instead of PCM, older servers keep polling. | Chosen over WebRTC: the server runs on the PC, so a peer path adds no reach yet. |
| **0.9.7** | Abas | ✅ 2026-12-06. Landscape crash in the live view fixed; PC page split into five tabs at the bottom (Resumo, Tela, Controles, Energia, Ajustes). | Asked by the user. |
| **0.9.8** | Ajustes | ✅ 2026-12-06. Alert choices aligned; shutdown from the phone uses fast startup like Start → Shut down. Remote unlock declined (secure desktop). | Asked by the user. |
| **0.9.9** | Perfil e Tailscale | ✅ 2026-12-06. Perfil with the PC's Tailscale (state, account) and the phone's Tailscale VPN switch; Atualizar finds the PC at its other addresses; lock-screen notice in Tela; PC Link starts right after installing. | Asked by the user. |
| **0.9.10** | VPN na tela inicial | ✅ 2026-12-06. The Tailscale VPN switch also sits next to Atualizar on the first screen. | Asked by the user. |
| **0.9.11** | Privacidade | ✅ 2026-12-06. No account, PC name or addresses in Perfil; the PC no longer sends its Tailscale account and the server drops it. | Asked by the user. |
| **0.9.12** | Encerrar | ✅ 2026-12-06. "Encerrar" in the live view no longer closes the app; clipboard buttons aligned. | Reported by the user. |
| **Later** | Direct path | WebRTC peer path with TURN, when there is a cloud server. | Same session, input and quality messages. |
| **0.10.0** | Files+ | ✅ 2026-12-06. SHA-256 check of every chunk, automatic retry of a failed chunk (resume from the same offset), several files sent at once. | Builds on 0.9.4 / 0.9.5. |
| **0.10.1** | Files++ | ✅ 2026-12-06. Whole folders both ways, clipboard pictures both ways (as files in Downloads\PC Link), 4 MiB chunks. Data channel waits for the direct path. | Rest of the old 0.10.0 list. |
| ~~—~~ | Gamer mode | Cancelled by the user on 2026-12-06 (not planned). | — |
| **0.11.0** | Phone on the PC | ✅ 2026-12-06. The phone shows its own screen in a new "Celular" tab of the PC Link page, view only, after Android's consent, with a visible notice and Stop on both sides. | Asked by the user. |
| **1.0.0** | Release | ✅ 2026-12-06. STRIDE review (docs/security/threat-model.md), phone screen stays on and resumes after a lock, up to 60 fps with the FPS on the PC page, release ZIP (installer + APK + PDF manual + SHA256SUMS) on GitHub Releases and the website. Still open: Authenticode-signed installer, AAB. | Hardening before calling it done. |
| **1.0.1** | Steady | ✅ 2026-12-06. Starts with Windows (confirmed after real restarts), page window without browser extensions, live screen at a steady ~60 fps that spends data only when the picture needs it. | Reported by the user. |

Not planned yet: Wake-on-LAN (needs an always-on server; the personal server is off with the PC), FCM push
(needs Firebase per install), WinUI Desktop app (the tray + PC Link page cover pairing and pause for now).
