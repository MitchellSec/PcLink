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
| **0.3.0** | Power | ✅ published 2026-12-05 (0.3.1 with the status-bar fix built, publish blocked by Vercel). Lock / sleep / restart / shut down. Publish, real-phone test, confirm HKCU Run after a reboot, tray icon check, status-bar icons on the light theme. | Finishes what is built; first real "act on the PC" feature. |
| **0.4.0** | Quick controls | ✅ code + tests 2026-12-05 (real-phone test pending). Media keys + volume (`MEDIA_*`), screenshot (`SCREENSHOT`, `MONITOR_LIST`), processes list / end task (`PROCESS_*`, protected list). Reuses the command pipeline from 0.3.0. | High daily value, low cost: no new transport. |
| **0.5.0** | Reliable monitoring | Telemetry history (5-min snapshots, `/telemetry/history`, charts), retention jobs, alerts in the app (PC offline, CPU temp / disk thresholds) as local notifications, "pause remote access" in the tray menu. | Makes the monitor useful over time; pause is required before screen access. |
| **0.6.0** | See the screen | SessionHost in the user session, Desktop Duplication capture, H.264 (HW, SW fallback), sessions + WebRTC signaling + TURN credentials, view-only remote screen on Android, multi-monitor pick. | The core feature; split from control to land it safely. |
| **0.7.0** | Control the screen | Mouse / touchpad / keyboard input, audio (WASAPI → Opus), rotation, adaptive quality, reconnection. | Builds on 0.6.0's session. |
| **0.8.0** | Files & clipboard | Browse allowed folders, download / upload with resume and SHA-256, clipboard sync. | Needs the 0.6.0 data channel. |
| **0.9.0** | Gamer mode | Virtual controls, Bluetooth gamepads, mapping profiles, gamepad forwarding, latency overlay. | Depends on 0.7.0 latency work. |
| **1.0.0** | Release | STRIDE review + fixes, Testcontainers / perf tests, CI green on GitHub (needs the `workflow` scope), signed installer, AAB, website docs. | Hardening before calling it done. |

Not planned yet: Wake-on-LAN (needs an always-on server; the personal server is off with the PC), FCM push
(needs Firebase per install), WinUI Desktop app (the tray + PC Link page cover pairing and pause for now).
