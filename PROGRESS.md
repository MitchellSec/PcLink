# Progress

Live status for [ROADMAP.md](ROADMAP.md). Legend: ✅ done & tested · 🟡 implemented, needs manual/hardware
validation · 🚧 in progress · ⏳ not started.

_Last updated: 2026-12-03._

## Stage status

| Stage | Status | Notes |
|---|---|---|
| 0 — Preparation | ✅ | Architecture, protocol v1, security model, agents/skills (commit `1528988`). |
| 1 — Foundation | 🚧 | Backend, Windows libs + Agent build. Android modules scaffolded (features empty). Website partial (no pages/entry). |
| 2 — Auth & devices | 🚧 | **Backend ✅**, **Windows agent pairing/auth ✅ (manual e2e)**. Android and website UI not done. |
| 3 — Agent & monitoring | 🚧 | Real telemetry over WebSocket ✅ (manual e2e). Snapshot persistence/history, SessionHost, IPC server, tray, Desktop app not done. |
| 4–10 | ⏳ | — |

## Component status

### Backend (`backend/`) — builds, `./mvnw test` green (2 end-to-end tests, H2, no Docker needed)
* ✅ Auth: register / verify / login / refresh (rotation + reuse detection) / logout / forgot / reset.
* ✅ `/me`: profile, password change (revokes other sessions), session list/revoke.
* ✅ Pairing: create code (P-256 SPKI validated, 8-char/31-symbol alphabet, 5 min TTL), status with poll
  secret, preview, confirm (single use, row lock, failure lockout, rate limits).
* ✅ Device auth: single-use 60 s challenge, ECDSA signature (DER or P1363), device JWT; revoked devices
  lose access immediately (JWT validator checks the credential).
* ✅ Devices: list/get/rename/delete/permissions, owner-scoped (IDOR covered by test), `device.revoked` +
  `device.permissions` pushed to the agent.
* ✅ WebSocket: single-use ticket, hello, replay guard (id + ts skew), ping/idle reap, presence
  (`device.status`), telemetry subscribe (owner + MONITOR) / fan-out with server-stamped `deviceId`.
* ⏳ Sessions + signaling, TURN credentials, commands, telemetry snapshots/history, notifications/FCM,
  retention jobs, Testcontainers (PostgreSQL) test.

### Windows (`windows/`) — `dotnet build windows/PCLink.sln -c Release`: 0 warnings · `dotnet test`: 132 green
* ✅ (manual e2e) Agent worker `BackendConnection`: pairing → device token → WebSocket → telemetry at
  2 s (watched) / 60 s (idle) → `device.revoked` wipes key and returns to pairing; reconnect with backoff.
* ✅ `PCLink.Tests` (xUnit, in CI via the solution): Security — ReplayCache, DeviceAuth (DER, message format),
  Fingerprint, DeviceKeyStore (DPAPI round-trip, tamper, delete), PathSandbox (traversal, UNC/device, ADS,
  reserved names, junction escape), CommandValidator (allow-list, params schema, expiry, replay, permissions),
  ProtectedProcesses; Agent — `BackendConnection.Handle` (subscribe/unsubscribe cadence, permissions upsert,
  revoke wipes key + config, unknown types) and backoff.
* 🐛 Fixed: a malformed payload in an inbound message threw out of `Handle` and dropped the WebSocket; now ignored.
* 🟡 Libraries: Core (protocol/IPC DTOs), Hardware (PDH/DXGI/WMI/LHM), Input — compiled, not unit-tested yet.
* ⏳ SessionHost, Desktop (WinUI 3), IPC server, tray, installer, command execution.

### Android (`android/`) — not built here (no Android SDK platforms on this machine)
* 🟡 core: model, network (RealtimeClient, SessionManager), security, data, designsystem + unit tests (unrun).
* ⏳ app module sources and all `features/*` (only `build.gradle.kts` exist).

### Website (`website/`) — incomplete
* 🟡 i18n, theme, config, storage. ⏳ `index.html`, `main.tsx`, pages, components (folders empty).

## Manual verifications

### 2026-12-03 — Stage 2/3 end-to-end on a real Windows 11 PC (Positivo, no admin)
Backend jar (`dev` profile, H2) on `localhost:18080`; agent console run with `PCLINK_DATA_DIR` in a temp folder.
1. Agent created pairing code `9FA84KXZ` with fingerprint; `/pairing/preview` showed real hostname/OS/model.
2. `/pairing/confirm` (MONITOR) → agent logged "Paired as device …", then "Connected to backend";
   `GET /devices` → `online: true`. Confirms the .NET DER signature verifies in the Java backend.
3. Node WebSocket client subscribed → real samples at +0.1 s, +2.1 s, +4.1 s (cpu 19–38 %, RAM 68 %,
   2 GPUs, 2 disks); `cpu.temperatureC = null` because the agent was not elevated (no fabricated values).
4. `DELETE /devices/{id}` → agent received `device.revoked`, deleted its key, `deviceId` reset, new code with
   a **new** fingerprint.

## Protocol changes
* 2026-12-03 (v1, additive): server → device `telemetry.subscribe` / `telemetry.unsubscribe`; server
  overwrites `deviceId` in `telemetry.sample`. Clients already tolerate both.

## Next actions
1. Backend: telemetry snapshots (every 5 min) + `/telemetry/latest|history`; retention jobs; a Testcontainers
   PostgreSQL run of the e2e test.
2. Windows: named-pipe IPC server + Desktop app (show pairing code/QR, pause remote access), tray indicator.
3. Android: app module + auth/devices/home features (pairing via QR/code, live dashboard). Needs Android SDK.
4. Website: Vite entry, pages (home, download, docs, verify-email/reset-password).
5. Stage 4: sessions, signaling relay, TURN credentials.
