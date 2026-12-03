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
