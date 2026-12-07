# Progress

Live status for [ROADMAP.md](ROADMAP.md). Legend: ✅ done & tested · 🟡 implemented, needs manual/hardware
validation · 🚧 in progress · ⏳ not started.

_Last updated: 2026-12-06._

## Stage status

| Stage | Status | Notes |
|---|---|---|
| 0 — Preparation | ✅ | Architecture, protocol v1, security model, agents/skills (commit `1528988`). |
| 1 — Foundation | 🚧 | Backend, Windows libs + Agent build. Android app builds. **Distribution model (2026-12-04):** the website publishes the source code (ZIP of HEAD), the signed Android APK and the step-by-step; each person builds the Windows installer and runs a personal server on their own PC. The phone connects with only the **connection code** shown in the PC window. |
| 2 — Auth & devices | 🚧 | **Backend ✅**, **Windows agent pairing/auth ✅ (manual e2e)**. **Android app ✅ (emulator e2e, published APK)**. Website account pages not done. |
| 3 — Agent & monitoring | 🚧 | Real telemetry over WebSocket ✅ (manual e2e). Snapshot history + retention ✅ (0.5.0). SessionHost, IPC server, tray, Desktop app not done. |
| 4–5, 7–10 | ⏳ | — |
| 6 — Remote management | 🚧 | **Power commands** (lock, sleep, restart, shutdown) ✅ in tests end to end (backend + agent + app); not yet run on real hardware. **0.4.0 quick controls** (media keys + volume + now playing, screenshot + monitor list, processes list / end task) ✅ in tests end to end; agent side run read-only on the dev PC. Files, clipboard, WoL not done. |

## Component status

### Backend (`backend/`) — builds, `./mvnw test` green (7 test classes, H2, no Docker needed)
* ✅ Connect by code (personal servers only, else 403): `POST /connect/preview|confirm` (public) accept a pending
  pairing code (creates the owner + pairs the PC) or a link code (`POST /agent/link-code`, device token; in-memory,
  single use, 10 min) that signs the phone in as the owner; `device.linkCodeUsed` → agent shows a new one.
  Covered by `ConnectByCodeTest`.
* ✅ Registration mode `pclink.auth.registration` (`PCLINK_REGISTRATION`): `open` (default) or `first-user-only`
  (personal server: once the owner exists, `register` → 403 `FORBIDDEN`). Covered by `FirstUserOnlyRegistrationTest`.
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
* ✅ 2026-12-05 `GET /agent/owner-sessions` (device token): the owner's signed-in apps (name, platform, online,
  watching; no ids/IPs/tokens) so the PC can show which phone is connected. Covered by `ConnectByCodeTest`.
* ✅ 2026-12-05 Commands (`command/`): `POST|GET /devices/{id}/commands[/{id}]`, `.../cancel`; owner + permission +
  strict params + per-user nonce + online check (never queued), 60 s expiry job, `command.execute` (with `userId`) to
  the agent, `command.update` back from the executing PC only, results in `command_results`, audit events. Power types
  only for now (others 400). The agent gets the owner's `device.permissions` snapshot on every connect.
  Covered by `PowerCommandsTest`.
* ✅ 2026-12-05 v0.5.0 telemetry history: the server stores one `telemetry.sample` per PC every 5 min
  (`TelemetryService`, columns for the charts + the full JSON), `GET .../telemetry/latest|history?hours=1..168`
  (owner + MONITOR), hourly retention job (7 days). Pause: `device.state {paused}` from the agent (live connection only),
  `DeviceDto.paused`, `device.status.paused`, commands → `409 DEVICE_PAUSED`, audited. Covered by `MonitoringTest`.
* ✅ 2026-12-05 v0.4.0 command types: `PROCESS_LIST`, `PROCESS_KILL` (pid + name), `MEDIA_KEY` (7 keys), `MEDIA_SET_VOLUME`
  (0..100), `MEDIA_INFO`, `SCREENSHOT` (monitorIndex 0..31), `MONITOR_LIST` with strict params. Screenshot image path:
  `PUT /agent/commands/{id}/screenshot` (executing PC only, JPEG magic checked, ≤ 4 MiB, else 413) into a memory-only
  `ScreenshotStore` (2 min, max 16), `GET /devices/{id}/commands/{id}/screenshot` hands it out once (audited).
  Covered by `QuickControlsTest`.
* ⏳ Sessions + signaling, TURN credentials, other command types, telemetry snapshots/history, notifications/FCM,
  retention jobs, Testcontainers (PostgreSQL) test.

### Windows (`windows/`) — `dotnet build windows/PCLink.sln -c Release`: 0 warnings · `dotnet test`: 250 green
* ✅ PC Link page (`StatusPageServer` + `StatusPage/`): loopback-only page (random port, per-run token, Host check,
  strict CSP, read-only) with the connection code(s), countdown and fingerprint, "Signal Room" design, pt-BR + en.
  Opened in an Edge app window (own profile); the console now only points to it. Covered by `StatusPageServerTests`.
* ✅ Connection code (`ConnectionCode`, 15 symbols = IPv4 + code) shown in the PC Link window for each LAN /
  Tailscale address; link code refreshed every 9 min or after use. Covered by `ConnectionCodeTests`.
* ✅ (manual e2e) Agent worker `BackendConnection`: pairing → device token → WebSocket → telemetry at
  2 s (watched) / 60 s (idle) → `device.revoked` wipes key and returns to pairing; reconnect with backoff.
* ✅ `PCLink.Tests` (xUnit, in CI via the solution): Security — ReplayCache, DeviceAuth (DER, message format),
  Fingerprint, DeviceKeyStore (DPAPI round-trip, tamper, delete), PathSandbox (traversal, UNC/device, ADS,
  reserved names, junction escape), CommandValidator (allow-list, params schema, expiry, replay, permissions),
  ProtectedProcesses; Agent — `BackendConnection.Handle` (subscribe/unsubscribe cadence, permissions upsert,
  revoke wipes key + config, unknown types) and backoff.
* 🐛 Fixed: a malformed payload in an inbound message threw out of `Handle` and dropped the WebSocket; now ignored.
* 🟡 Libraries: Core (protocol/IPC DTOs), Hardware (PDH/DXGI/WMI/LHM), Input — compiled, not unit-tested yet.
* ✅ Per-user Inno Setup installer (see below). Agent exe carries the PC Link icon.
* ✅ 2026-12-05 windowless launcher: the installed `PCLink.Agent.exe` is the launcher (no PowerShell console).
  `LocalServer` starts the bundled Java backend hidden (per-install JWT secret, `first-user-only`, 365 d refresh)
  and kills it on stop; single instance per user (opening again shows the page); `--background` for the HKCU Run
  value. `TrayIcon` = visible indicator next to the clock (click → page; menu Open / Stop; tooltip with phones
  online). The page lists the owner's phones (online / watching) from `/agent/owner-sessions`.
* ✅ 2026-12-05 `CommandExecutor`: re-validates with `CommandValidator` against the issuing user's own permission
  snapshot (none → denied), runs lock (`LockWorkStation`), sleep (`SetSuspendState`, reported first), restart /
  shutdown (`InitiateShutdown`, no force flags, at least 10 s visible notice, abort with `shutdown /a`); reports
  RUNNING → SUCCEEDED/FAILED/EXPIRED. Covered by `CommandExecutorTests` (fake power) + a `BackendConnection` test.
  🟡 Win32 calls not yet exercised on the dev PC.
* ✅ 2026-12-05 v0.5.0 tray item "Pausar acesso remoto" (checked while paused, saved in agent.json, tooltip says
  so, Windows notice on each change); the agent sends `device.state` after every connect and on change and refuses
  every command with `DEVICE_PAUSED` while paused (`PauseStateTests`). 🟡 tray click not yet done by hand.
* ✅ 2026-12-05 v0.4.0 `WindowsQuickActions`: media keys (`SendInput`, media VKs only), volume / mute / output devices
  (Core Audio COM), now playing (`GlobalSystemMediaTransportControlsSessionManager`), process list / end task
  (console session only, protected list), monitor list + capture (`EnumDisplayMonitors`, per-monitor DPI on the capture
  thread, JPEG ≤ 1920 px, ≤ 4 MiB). Every screenshot shows a Windows notification (`UserNotifier` → tray balloon) and
  is uploaded to the screenshot path; the result carries only mime / width / height. `QuickCommandExecutorTests`,
  `QuickActionsHelpersTests`.
* ⏳ SessionHost, Desktop (WinUI 3), IPC server, other command types.

### Android (`android/`) — `./gradlew assembleRelease` ✅ (1.7 MB signed APK, R8) · `./gradlew testDebugUnitTest`: 35 green
* ✅ (emulator e2e) Start screen **Connect**: type the PC's code → fingerprint card → Connect (no address, no
  account). "Advanced" keeps the server/sign-in flow. `ConnectionCodeTest` shares the Windows vectors.
* ✅ core: model, network (RealtimeClient, SessionManager, `ServerEndpoint` runtime server URL), security, data,
  designsystem — compiled; unit tests green (data 4, network 9, security 1). All modules on compileSdk 37.2
  (Compose 1.13 requires it).
* ✅ (emulator e2e) app module (single module for now): server → sign in / create account → my PCs → pair (code +
  fingerprint) → live dashboard → remove PC; pt-BR + en. Asks for the server address on first run (`pclink.apiBaseUrl` empty); shows "only accepts its owner's account" on a 403 register.
  Release signing: local preview key in `%USERPROFILE%.pclink-signing` (outside git; `android/keystore.properties`
  points to it — back it up, updates need the same key). R8 rules in `app/proguard-rules.pro`. Cleartext HTTP allowed for the LAN-hosted preview backend (the app
  warns on non-HTTPS servers) — tighten once a hosted HTTPS backend exists.
* ✅ 2026-12-05 v0.2.0: in-app updates (`AppUpdater`): reads `/dl/android-update.json` (written by
  `deploy-website.ps1`), accepts only a higher versionCode, an HTTPS APK on the same host and a 64-hex SHA-256;
  downloads, verifies the hash and hands the APK to the system installer (FileProvider). `AppUpdaterTest`.
  My PCs: "PC unavailable" vs "no network" notices; retries every 10 s while the PC is off.
* ✅ 2026-12-05 v0.3.0: PC screen "Energia" card: owner turns POWER on/off (PUT permissions), Lock / Sleep / Restart /
  Shut down with a confirmation dialog each, waits for the result (WS `command.update` + polling), clear outcome
  (done, offline, not allowed, no answer, failed). `PowerOutcomeTest`. 🟡 Not yet tried on a real phone.
* ✅ 2026-12-05 v0.3.1 (code only, not published yet): the window theme follows the system (light `Theme.PcLink` +
  `values-night`, `windowSplashScreenBackground`), and `MainActivity` re-applies `SystemBarStyle` from the Compose
  theme. Checked on the API 36 emulator: light mode → light splash and app with dark status-bar icons; dark mode →
  dark splash and app with light icons (before: dark splash and white icons in light mode).
* ✅ 2026-12-06 v0.11.1 (Android only): the VPN switch next to "Atualizar" on the PC list can be hidden. Touching "VPN"
  asks once ("Esconder o botão VPN?"); after confirming it stays hidden on this phone without asking again, until
  Perfil → "Botão VPN na lista de PCs" turns it back on. Test: `VpnSwitchStoreTest` (Robolectric; hidden survives a new
  store, Perfil brings it back); all 16 app test classes green. Emulator: list and Perfil open normally; the switch
  itself needs Tailscale on the phone, so the dialog was not seen on the emulator.
  Published: update.json 31 / 0.11.1, APK sha256 `dddc05b7…4343e307`, signer `d3132916…b58efc64`.
* ✅ 2026-12-06 v0.11.0 "Celular no PC". The reverse of the live view: the phone shows its own screen on one of its
  PCs, view only (PROTOCOL.md, additive: Sessions → Phone screen on the PC; WS `phone.screen.started` / `.ended`).
  The phone captures only after Android's own screen-capture consent, inside a `mediaProjection` foreground service
  with a visible notification and a Stop action; JPEG frames (short side ≤ 720, quality 60, ≤ ~12 fps, the same
  picture again every 3 s when nothing changes) go to the server, which keeps only the newest one in memory with one
  frame in flight and never stores them. The PC long-polls them and shows them in a new "Celular" tab of the PC Link
  page (opens by itself if the page is not open, Windows notice on start and end, Full screen and Stop buttons; the
  page's only POST is `phone/stop`, behind the token and the loopback Host check; CSP allows `blob:` images only).
  Either side can stop it; the server also ends it when the PC goes offline or pauses, after 15 s without frames or
  20 s without the PC fetching. Tests: backend `PhoneScreenTest` (owner only, sizes, back-pressure, stop both ways,
  replace), Windows 281 green (receiver, page routes; a test no longer opens a real page window), Android
  `PhoneScreenTest` (capture size, error mapping). Checked on the emulator with installer 0.11.0: the phone screen
  appeared in the Celular tab and followed scrolling; rotating to landscape switched to 1600x720; Parar on the PC page
  stopped it and the phone said "O PC parou de mostrar o celular."; Parar on the phone cleared the tab; a still screen
  kept the session alive past 25 s.
  Not done: the PC controlling the phone (would need an accessibility service; not planned); sound.
  Published: update.json 30 / 0.11.0, APK sha256 `8a5bc4d5…e345f09d`, signer `d3132916…b58efc64`; installer 0.11.0
  installed on the dev PC.
* ✅ 2026-12-06 v0.10.1 "Arquivos++" (pastas e imagens). PROTOCOL.md, additive: `FILE_WRITE` takes an optional `dir`
  (1..8 safe folder names inside Downloads\PC Link; the agent creates them, never through a junction, never
  overwriting); a phone folder is sent file by file with its relative `dir`, and a PC folder is downloaded by walking
  it with `FILE_LIST` (at most 8 levels, 1000 files) into a folder picked on the phone. Clipboard pictures travel as
  files: `CLIPBOARD_SET {imageFile}` puts a picture the phone just sent on the PC's clipboard (png/jpg/bmp/gif ≤ 20 MiB,
  ≤ 7680 px; HEIC/WebP are turned into JPEG on the phone), `CLIPBOARD_GET {image: true}` saves a copied picture as
  `clipboard-…png` in Downloads\PC Link and the phone reads it, saves it in Pictures/PC Link and copies it. Both need
  FILES as well as CLIPBOARD (server and agent check). The server keeps only a well-formed `imageFile` name in the
  result. Chunks are now 4 MiB (half the round trips). Tests: Windows 277 green (folders, junction refused, pictures,
  permissions), backend `FoldersAndImagesTest` + `FileTransferTest` + `ClipboardTest` green, Android unit tests green
  (folder walk limits, picture rules, chunk size). Checked on the emulator with installer 0.10.1: a phone folder with a
  9 MiB file in a subfolder arrived in Downloads\PC Link\PastaTeste\Sub with the same SHA-256; the same folder saved
  back on the phone (Documents/PastaTeste) with the same SHA-256; a picture copied on the PC arrived in the gallery
  byte for byte; a phone photo went onto the PC clipboard (1920x1080). The first try of "Buscar imagem do PC" said
  "no picture": the server dropped `imageFile` from the result, fixed and covered by a test before release.
  Not done: transfers over a WebRTC data channel (needs the direct path).
  Published: update.json 29 / 0.10.1, APK sha256 `5576d9f3…507add3c`, signer `d3132916…b58efc64`; installer 0.10.1
  installed on the dev PC.
* ✅ 2026-12-06 v0.10.0 "Arquivos+". File transfers check and resume (PROTOCOL.md, additive): `FILE_READ` results carry
  the chunk's `sha256` and the app compares it; `FILE_WRITE` takes an optional `sha256` that the agent checks before
  writing (`CHECKSUM_MISMATCH`, nothing written; also re-checked by `CommandValidator` and the server). A repeated
  chunk (same upload, last offset, same hash) is answered again without writing twice, also for `last` (10 min), so a
  retry after a lost answer is safe. The app retries a failed chunk (network, timeout, PC offline, damaged) up to 3
  times, 2/4/8 s apart, from the same offset; older servers that refuse `sha256` get chunks without it. Several files
  can be picked at once and are sent one after another ("Arquivo 1 de 2", then "Enviados: 2 arquivos…"); a network
  error now says "Sem conexão com o PC agora". Tests: Windows 263 green (checksum, repeated chunk, validator), backend
  `FileTransferTest` (sha256 accepted, bad ones refused), Android 80 green (retries, damaged chunk, limits).
  Checked on the emulator with installer 0.10.0: two files (5 MB + 25 B) picked together arrived in DownloadsPC Link
  with the 5 MB file's SHA-256 identical; downloading it back gave the same SHA-256. The first try failed on the PC's
  own parameter check (`Unexpected parameter 'sha256'`), fixed before release. Not built yet from the 0.10.0 list:
  folders, clipboard images, transfers over a data channel.
  Published: update.json 28 / 0.10.0 (also carries 0.9.12, whose own deploy Vercel blocked), APK sha256
  `beecc6c9…34da0f91`, signer `d3132916…b58efc64`; installer 0.10.0 installed on the dev PC.
* ✅ 2026-12-06 v0.9.12 "Encerrar". Fix: the app closed on "Encerrar" in the live view (`IllegalStateException:
  Unbalanced enter/exit` from okio: closing the stream body read the rest of the response while the reader thread was
  still reading). The stream is now a Retrofit `Call` that is cancelled to stop (the socket closes, nothing is read),
  then closed. Clipboard card: space under the text field and "Colar do celular" / "Enviar ao PC" as two pills of the
  same shape ("Enviar ao PC" touched the field). Checked on the emulator: crash reproduced before the fix, then Ver tela
  → Encerrar three times with no crash; Controles screenshot aligned. Android unit tests green.
* ✅ 2026-12-06 v0.9.11 "Privacidade". Perfil no longer shows the server address, the PC name, its Tailscale address or
  the Tailscale account: only the PC's Tailscale state ("Ligado no PC", "Sem login"…) and a note to sign in to
  Tailscale on the phone with the same account used on the PC. The agent no longer reads or sends the Tailscale account
  and tailnet, and the server drops them even from 0.9.9 agents (PROTOCOL.md). Test data and PROGRESS no longer carry
  the owner's Tailscale address, LAN address or PC name. Tests: backend `MonitoringTest` (3, account/tailnet null),
  Windows 259 green (`RunningTailscaleGivesIpv4ButNeverTheAccount`), Android unit tests green.
  Published: update.json 26 / 0.9.11, APK sha256 `1efb4bd4…c85cf381`, signer `d3132916…b58efc64`; installer 0.9.11
  installed on the dev PC (started by itself, health UP); emulator Perfil shows only "Ligado no PC" and the note.
* ✅ 2026-12-06 v0.9.10 "VPN na tela inicial". The "VPN do Tailscale" switch is also at the top of the PC list, next to
  "Atualizar" (shown when Tailscale is on the phone; same behaviour as in Perfil, then the list refreshes). Real phone
  (0.9.9): on 4.5G with the Tailscale VPN on, the app reached the PC at its Tailscale address and Perfil said so. Layout checked
  on the emulator with the switch forced visible (no Tailscale there).
  Published: update.json 25 / 0.9.10, APK sha256 `fe818b6c…f196e10ace`, signer `d3132916…b58efc64`.
* ✅ 2026-12-06 v0.9.9 "Perfil e Tailscale". The PC reports more in `device.state` (additive, PROTOCOL.md): lock
  screen (WTS session flags), its LAN IPv4 addresses and its Tailscale (`tailscale status --json`: state, IP, account,
  tailnet); the server keeps them per live connection and shows them in `DeviceDto` (`locked`, `addresses`,
  `tailscale`) and `device.status.locked`. Phone: the Tela tab says when the PC is on the lock screen (unlock stays at
  the PC); "Atualizar" drops old connections, restarts realtime now and, when the saved address does not answer,
  tries the PC's Tailscale and LAN addresses and switches to the one that answers (also on every network change);
  new Perfil screen (server, version, the PC's Tailscale state and account, install/open Tailscale on the phone, a
  "VPN do Tailscale" switch that asks the Tailscale app through its CONNECT_VPN/DISCONNECT_VPN broadcasts and opens it
  when they are not taken, a reach check of the PC's Tailscale address, Sair). Installer: PC Link starts right after
  installing (silent updates too), still the visible tray app, plus the HKCU Run value at sign-in.
  Tests: backend `MonitoringTest.lockScreenAddressesAndTailscaleReachTheOwner`, Windows `PcFactsTests` (259 green),
  Android `ServerCandidatesTest` (75 green). Checked: silent install of installer 0.9.9 started the agent with no
  manual start (health UP); emulator Perfil showed the dev PC as "Ligado" with its Tailscale address and account (no longer shown since 0.9.11); Atualizar
  works with no crash. Not checked: a real network change, the lock notice on a real lock, the VPN switch (no Tailscale
  on the emulator).
  Published: update.json 24 / 0.9.9, APK sha256 `3b27b44b…1dfd3ad9e8`, signer `d3132916…b58efc64`, source zip current;
  installer 0.9.9 installed on the dev PC.
* ✅ 2026-12-06 v0.9.8 "Ajustes". Alert choices (CPU temperature, free disk) now share the row in equal widths, one
  line each: "95°C" was squeezed on the phone (checked on the emulator at font scale 1.0 and 1.3). Shutdown from the
  phone: on the dev PC it reached "Desligando" and never finished (1074 from the agent at 04:18:30, the session ended
  at 04:18:41, Windows kept installing Store apps until 04:21, then hung until power was cut; this PC had two earlier
  unclean shutdowns PC Link did not start). The agent asked for a full shutdown while Start → Desligar uses fast
  startup; it now adds SHUTDOWN_HYBRID when HiberbootEnabled = 1 (restart stays full, still no FORCE flags).
  `ShutdownFlagsTests`; Windows 250 green. Not tested by really shutting the dev PC down from the phone yet.
  Unlocking a locked PC from the phone was asked for and not built: it needs the Windows password typed on the secure
  desktop, which the non-negotiable rules exclude (no Secure Desktop bypass).
  Published: update.json 23 / 0.9.8, APK sha256 `ece919e0…d39a2e03`, signer `d3132916…b58efc64`, source zip current;
  installer 0.9.8 installed on the dev PC.
* ✅ 2026-12-06 v0.9.7 "Abas". Fix: the app closed when the phone turned to landscape during a live view (0.9.6
  closed the stream's response on the main thread when the picture surface changed: NetworkOnMainThreadException);
  the stream is now always closed on an IO thread. The PC page has a bar at the bottom with five tabs (Resumo, Tela,
  Controles, Energia, Ajustes) instead of one long scroll; the tab is kept across rotation and the live view, each tab
  keeps its scroll position. The stale "files and clipboard are coming" note is gone. Emulator: five rotations during a
  live view with no crash (before: crash on the first one), every tab in portrait and landscape, back from the live view
  lands on Tela; Android 71 green.
  Published: update.json 22 / 0.9.7, APK sha256 `3142bb02…289336d3`, signer `d3132916…b58efc64`, source zip current.
* ✅ 2026-12-06 v0.9.6 "Streaming contínuo". The phone reads one long response,
  `GET /api/v1/sessions/{id}/stream`, that carries H.264 units and sound as the PC sends them (records
  `[length][type][payload]`: hello, video, audio, keep-alive every 2 s, end), so there is no request per unit; the server
  still keeps nothing on disk and the same back-pressure applies. Sound is AAC (~128 kbit/s ADTS from the Windows Media
  Foundation encoder, 44.1/48 kHz, 1–2 channels) instead of ~1.5 Mbit/s PCM when the phone offers it; PCs without
  the encoder (Windows N) send PCM16 as before. The phone decodes AAC with MediaCodec; an older server (404) gets the
  polled requests, JPEG sessions poll frames beside the stream. WebRTC stays for later (it only adds reach once there
  is a cloud server). Tests: backend `LiveStreamTest` (+ LiveAudio/LiveView), Windows 244 green (`AacEncoderTests`
  with the real encoder, AAC/PCM choice in `LiveViewHostTests`), Android 71 green (`LiveStreamTest`: records, ADTS,
  AudioSpecificConfig). Emulator against the dev PC (installer 0.9.6): H.264 at ~23 fps through the stream, the AAC
  decoder opened at 48000 Hz stereo and AudioTrack played it; ending the session stopped the PC's capture.
  Published: update.json 21 / 0.9.6, APK sha256 `c0fde0c4…b0e30e2f` (2.1 MB), signer `d3132916…b58efc64`, source zip
  current; installer 0.9.6 installed on the dev PC.
* ✅ 2026-12-06 v0.9.5 "Arquivos". New commands `FILE_LIST`, `FILE_READ`, `FILE_WRITE` (FILES permission, checked by the
  backend and again by the agent). Chunks of 2 MiB (protocol: ≤ 4 MiB) travel through in-memory hand-offs
  (`FileChunkStore`, `UploadChunkStore`, 4 entries each, 2 min, taken once); the phone hands a chunk over first
  (`PUT /devices/{id}/file-chunks/{chunkId}`) and the FILE_WRITE command claims it, so no file byte or chunk id is
  stored. The agent keeps to the user's six folders, canonicalizes paths, refuses `..`, links and junctions, hides
  hidden/system entries, caps a listing at 56 KiB, writes received files to Downloads\PC Link through a `.pclink-part`
  file and never overwrites (`name (2).ext`), checks free space, and shows a notice when a download starts and when a
  file starts arriving / is saved. Phone: "Arquivos do PC" screen (folders, save with the system picker, "Enviar
  arquivo ao PC", progress, cancel; stops if the file changes mid-download). Tests: backend `FileTransferTest`, Windows
  240 green (`FileCommandsTests`: roots, `..`, junction, chunks, offsets, unique names, disk full, notices), Android 62
  green (`FileTransferTest`). Emulator against the dev PC (installer 0.9.5): a 5 MB file from Documents saved on the
  phone with the same SHA-256; a 3.5 MB file from the phone arrived in Downloads\PC Link with the same SHA-256;
  agent log "Running FileList/FileRead/FileWrite" and "Saved a file from the owner's phone (3500000 bytes)". A first
  build showed "DownloadsPC Link" (unescaped backslash in strings.xml); fixed. Test files removed afterwards.
  Published: update.json 20 / 0.9.5, APK sha256 `cc5cccbd…a3b57d8f`, signer `d3132916…b58efc64`, source zip current;
  installer 0.9.5 installed on the dev PC.
* ✅ 2026-12-06 v0.9.4 "Área de transferência". New commands `CLIPBOARD_SET` (text 1..10000 chars, phone → PC) and
  `CLIPBOARD_GET` (PC → phone, up to 262144 chars), Clipboard permission checked by the backend and again by the agent,
  a notice on the PC every time. The text never reaches the database: SET params are stored as `{length}` and the text
  only travels in the `command.execute` payload; GET goes through an in-memory hand-off (`ClipboardStore`, 1 MiB,
  2 min, read once by the owner), the result kept is `{length, truncated}`. Tests: backend `ClipboardTest` (incl. the
  DB not holding the text), Windows 222 green (`QuickCommandExecutorTests` clipboard cases), Android 54 green.
  Emulator against the dev PC (installer 0.9.4): "Enviar ao PC" put "Teste do PC Link 0.9.4" on the PC clipboard;
  "Pegar o que está copiado no PC" showed "Copiado no PC: café ☕ ok" and "Copiado também neste celular."; agent log
  "Running ClipboardSet/ClipboardGet requested from the owner's phone".
  Published: update.json 19 / 0.9.4, APK sha256 `61563bd6…c047bf6d`, signer `d3132916…b58efc64`, source zip current.
* ✅ 2026-12-06 v0.9.3 "Blocos móveis" (Android only). On the PC page, touch and hold a tile, drag it onto another and
  they swap places (the others stay, so pairs like CPU | GPU are not broken). The order is kept per PC on this phone
  (`TileLayoutStore`, SharedPreferences); new tiles (a new disk) come last; "Restaurar ordem dos blocos" goes back to
  the default rows; a hint shows while the default is in use; TalkBack gets "Mover para antes / depois". Tests:
  `TileLayoutTest` (default rows, saved order, new tiles last, swap), Android 54 green. Emulator against the dev PC:
  `input draganddrop` RAM → CPU and RAM → Disco D swapped them, the order survived closing the app, restore brought
  the default back. A first cut shifted the other tiles (insert) and broke the pairs; swapping fixed it.
  Published: update.json 18 / 0.9.3, APK sha256 `bdd72dbb…ac75aa5a`, signer `d3132916…b58efc64`, source zip current.
* ✅ 2026-12-06 v0.9.2 "CPU e GPU lado a lado" (Android only). The PC page pairs CPU % with GPU % and CPU temperature
  with GPU temperature; the GPU beside the CPU is the first with a temperature sensor (`mainGpuIndex`, unit-tested),
  other GPUs follow RAM. Checked on the emulator against the dev PC: CPU 50 % | GTX 1050 2 %, Temp. CPU 71 °C |
  Temp. GPU 43 °C, RAM | Intel UHD 630, Disco C: | Disco D:, Rede. Android 51 unit tests green.
  Published: update.json 17 / 0.9.2, APK sha256 `9d7cb532…730e8321`, signer `d3132916…b58efc64`, source zip current.
* ✅ 2026-12-06 v0.9.1 "Som do PC" (RELAY). The phone asks `audio: ["PCM16"]`; the PC accepts with `audio: "PCM16"`
  when it can capture its default playback device (WASAPI loopback, raw COM; never the microphone) and PUTs ~40 ms
  chunks of 16-bit PCM (`/agent/sessions/{id}/audio`, at most 2 channels, silence not sent); the server keeps ~1 s and
  never makes the PC wait; the phone long-polls (`/sessions/{id}/audio`, only the newest ~250 ms when behind) and plays
  with a low-latency AudioTrack (≤ 250 ms queued, the rest dropped). "Som ligado / Sem som" chip (muted = nothing
  fetched). The PC notice says the phone also hears the sound. Sound errors never end the picture. Tests: backend
  `LiveAudioTest`, Windows 219 (sound host fakes, PCM conversion; `PCLINK_HW_TESTS=1` checks real loopback: 3.2 s of a
  Windows sound at 48 kHz stereo), Android `audioRecordsAreSplitIntoChunks`. Emulator against the dev PC: track active,
  10.4 s played in 10 s with no new underruns, video still ~38 fps, mute removes the track and unmute brings it back.
  Found there: Android only starts a track once its buffer is full, so 0.9.1 starts after 40 ms (API 31+) and keeps the
  buffer (200 ms) under the queue limit. Not tried on a real phone yet.
  Published: `/dl/android-update.json` = 16 / 0.9.1, APK sha256 `9bb16a54…63b2dae7`, signer `d3132916…b58efc64`;
  source zip has the sound files. Installer 0.9.1 installed on the dev PC.
* ✅ 2026-12-06 v0.9.0 "Vídeo 60 fps" (still RELAY: same session, input and quality messages). The phone asks
  `video: ["H264"]`; the PC accepts with `video: "H264"` when it has a hardware encoder and PUTs Annex B access units
  (`/agent/sessions/{id}/video`); the phone long-polls batches (`/sessions/{id}/video`, from the newest key unit when
  behind), up to 8 units in flight; `409 VIDEO_UNAVAILABLE` sends the phone back to JPEG frames (older PC, no encoder,
  encoder failure). PC: DXGI → GPU video processor (scale + NV12) → hardware encoder MFT on the same GPU (Media
  Foundation: Quick Sync here, NVENC / AMF elsewhere), pipelined, 1 ms timer during the session; AUTO 1920 px 10 Mbps
  stepping to 1600 / 1280 when the phone lags, Nítida 1920 px 16 Mbps, Rápida 1280 px 5 Mbps; a still screen is
  re-encoded twice to sharpen it. Phone: MediaCodec on a fitted TextureView (same zoom, pan, touch mapping). Server
  also ends sessions of a PC that reconnects (an agent restart left an orphan session). Tests: backend
  `LiveViewTest.videoUnitsFlow…` (back-pressure, key-unit restart, JPEG fallback, orphan), Windows 215 (VideoTuner,
  AnnexB, video host fakes; `PCLINK_HW_TESTS=1` runs the real GPU encoder), Android `videoRecordsAreSplitIntoUnits`.
  Measured on the dev PC (Intel UHD 630 Quick Sync, 75 Hz monitor, test window drawing 63 fps): encoder alone 52 fps at
  1080p, 59 at 720p (first cut 21 fps: 15.6 ms timer and waiting for each unit); capture + encode ~5 ms per frame.
  Emulator (software decoder) shows 22–27 fps at 1080p and 25–30 at 720p — it is the limit there; the PC sent up to
  48 fps when the emulator kept up. Not measured on a real phone yet (hardware decoders should keep up with 60 fps).
* ✅ 2026-12-05 v0.8.1 "Mais fps" (agent only; Android stays 0.8.0, no protocol change). The PC captures with DXGI
  Desktop Duplication (`DxgiFrameSource`, Vortice.Direct3D11): the GPU hands over only changed frames, then a staging
  copy, a parallel box downscale (`BoxScaler`) and JPEG. Falls back to GDI (rotated monitor, no driver support).
  Measured on the dev PC at 1080p: ~100 ms per frame with GDI (CopyFromScreen 46 ms + bicubic resize 49 ms) → ~11 ms.
  Pace cap 20 → 30 fps; AUTO now 800–1600 px (1920 only in Nítida: bigger frames cost the phone more to decode than
  they show). The agent log names the source and the sent rate every 10 s. `BoxScalerTests` (2), `FrameTunerTests`
  updated, 206 Windows tests green. Emulator against the dev PC (installer 0.8.1): log "captures with
  DxgiFrameSource", ~15 frames/s sent in AUTO (1080p, 139 KB) and Rápida (960x540, 30 KB) — the rate the test screen
  changed, so capture is no longer the limit; shown on the emulator: Auto 9–10, Nítida 7–10, Rápida 13–16 fps (its
  software JPEG decode limits it). Known gap: a mode change on a still screen applies at the next screen change.
  Not measured on a real phone yet.
* ✅ 2026-12-05 v0.8.0 "Tela mais fluida" (still RELAY). Server: the frame PUT returns once the phone has the
  *previous* frame (one frame in flight; newest wins) — `LiveViewTest` checks frame 2 is taken at once and frame 3
  waits, and `session.quality` relaying (owner only, AUTO|SHARP|FAST). Agent: `FrameTuner` (AUTO 800–1920 px by
  measured frame time: 3 quick frames step up, 2 slow step down; SHARP 1920; FAST 960; ≤ ~20 fps), identical frames
  are not re-sent — `FrameTunerTests` (2), 2 new `LiveViewHostTests`, 204 Windows tests green. Android: decoding runs
  beside the next fetch (conflated), Auto / Nítida / Rápida chips (top in portrait, rail in landscape), the choice is
  re-sent when a new session starts. Emulator against the dev PC (installer 0.8.0), screen changing constantly:
  Auto 9–10 fps, Nítida 9–11 fps, Rápida 12–14 fps (0.7.x: ~8 fps at 1280 px); landscape rail shows the chips.
  Not measured on a real phone over Wi-Fi/Tailscale yet (the 0.7.1 screenshot from the phone showed 2 fps there).
* ✅ 2026-12-05 v0.7.2 live screen fits both orientations and zooms while controlling. Portrait: bar / picture / keys
  stacked (nothing overlays the picture); landscape: full-height picture with a side rail (badge, Encerrar, Controlar,
  keys). Two fingers pinch-zoom and pan around the fingers' centroid in view and control mode (clamped to the picture,
  1x–6x, double tap resets in view mode); one finger stays the mouse (tap, two taps = double click, hold = right click,
  drag), the button is released if a drag is cancelled. `LiveZoom` math — `LiveViewTest.pinchZoomKeeps…` (zoom agrees
  with `touchToScreen`). Emulator-verified against the dev PC: portrait and landscape layouts; a landscape tap put the
  PC cursor at the mapped point (144, 834). Pinch itself not tried by hand (adb has no multi-touch): unit test only.
* ✅ 2026-12-05 v0.7.1 dashboard shows every real reading, aligned. Cause of "GPU Indisponível": the DXGI → long
  memory conversion went through uint and threw with > 4 GB shared memory, so all adapters fell back to WMI (no LUID,
  no usage) — fixed (`GpuAdapters`). Without elevation the agent now reads NVIDIA temperature/clock through NVML and the
  CPU temperature from the ACPI thermal zone (`cpu.temperatureSource: "ACPI"`, shown as "Zona térmica da placa");
  `TemperatureSourceTests` (3), 200 Windows tests green. Android: equal-height tile grid built from what the PC reports
  (one tile per GPU and disk, GPU temperature only when a sensor exists, network tile) — `DashboardFormatTest` (2).
  Emulator-verified against the dev PC (installer 0.7.1): CPU 73 °C (ACPI), Intel UHD 630 19 %, GTX 1050 2 % / 46 °C,
  disks C: and D:, network. The Intel iGPU has no sensor of its own, so it gets no temperature tile.
* ✅ 2026-12-05 v0.7.0 "Controlar" (mouse + keyboard over the RELAY live screen). Protocol: `session.input` (additive,
  user → server → PC). Backend `LiveViewService.relayInput` (only the session's user, ACCEPTED/ACTIVE, ≤ 60/s) —
  `LiveViewTest.phoneInputIsRelayedOnlyForItsOpenSession`; agent `LiveViewHost.OnInput` re-checks session, pause and
  REMOTE_CONTROL for that user, whitelists keys, injects with SendInput in physical pixels and releases held buttons on
  stop — `RemoteInputTests` (4), 197 Windows tests green; Android control mode (tap / double tap / long press = right
  click / drag, wheel, keyboard, special keys, Ctrl+C/V) — `LiveViewTest.touchesMapOntoThePcMonitor`. Manual e2e on the
  dev PC (installer 0.7.0) with the API 36 emulator: "Ver tela" → "Controlar" → a tap on a blank sidebar spot put the PC
  cursor at exactly the mapped point (142, 806); the PC notice now says the phone can use mouse and keyboard; the control
  bar scrolls to show all keys; "Encerrar" ended it with the end notice. REMOTE_CONTROL turned off again afterwards.
  Keyboard injection was not tried on the dev PC (it would type into the active window); covered by tests only.
* ✅ 2026-12-05 v0.6.0 "Tela ao vivo" (view-only live screen). Protocol: Sessions → Live screen view (RELAY, additive,
  `SESSION_ENDED`). Backend `LiveViewService` (memory only, long-poll frames, back-pressure, reaper) — `LiveViewTest`;
  agent `LiveViewHost` + `SessionPolicy.DecideView` + tray item — `LiveViewHostTests` (6); Android `LiveScreen` —
  `LiveViewTest` (3). Manual e2e on the dev PC (installer 0.6.0) with the API 36 emulator: allow → "Ver tela" → live
  at 8 fps; screen 2; landscape keeps the session; "Encerrar" and leaving the app end it; the PC showed the start and
  end notices each time. Not yet tried by hand: the tray "Parar de mostrar a tela" click, a real phone, Tailscale.
* ✅ 2026-12-05 v0.5.2: full-screen screenshot has "Salvar no celular" (MediaStore → Pictures/PC Link on Android 10+,
  WRITE_EXTERNAL_STORAGE only up to API 28). Emulator-verified against the dev PC: capture → full screen → save →
  `PCLink_MIT_20261205_190414.jpg` in Pictures/PC Link and "Salva na galeria" shown; `ScreenshotSaverTest` (2).
* ✅ 2026-12-05 v0.5.1: five quick taps on "Versão" open "Créditos" (Mayck Mitchell C. Da Silva); emulator-verified,
  `CreditsTest` (3). Website footer: "Criado e desenvolvido por Mayck Mitchell C. Da Silva" (test in `App.test.tsx`).
* ✅ 2026-12-05 v0.5.0 (emulator-verified against the dev PC): "Histórico" card (24 h / 7 dias; CPU, RAM, CPU
  temperature, lowest free disk; average and peak; gaps stay gaps), "Alertas" card (asks for the notification
  permission; PC offline/unreachable, CPU temperature and free disk thresholds) checked every 15 min by WorkManager as
  local notifications, paused notice on the PC screen, `DEVICE_PAUSED` messages. `MonitoringTest` (8).
* ✅ 2026-12-05 v0.4.0: PC screen cards "Mídia" (previous / play-pause / next, volume slider, mute, now playing), "Captura
  de tela" (monitor chips, capture, tap to zoom; the PC announces every capture) and "Processos" (own screen: search,
  busiest first, End with confirmation, protected ones cannot be ended). Each asks to turn its permission on first.
  `QuickControlsTest` (outcome mapping, process search, agent result decoding). 🟡 Not yet tried on a real phone.
* ⏳ `features/*` modules still empty (their test tasks are allowed to discover no tests).

### Website (`website/`) — live at https://pclink-gamma.vercel.app (Vercel team Mayck Mitchell, project `pclink`)
* ✅ 2026-12-04 (later): `/downloads` = "Get PC Link": source ZIP (`git archive` HEAD), Android APK and SHA256SUMS in
  `/dl` (git-ignored, written by `deploy-website.ps1`), 5 steps ending in "connect with the code". Verified in
  production: all three files 200, ZIP has no keystore/.env. Docs + README describe connect-by-code.
* (superseded) 2026-12-04: no hosted binaries. `/downloads` is now "Get the code" (requirements, clone, build installer + APK,
  connect, Tailscale); manifest code and `write-downloads-manifest.ps1` / `package-windows-preview.ps1` removed;
  `deploy-website.ps1` refuses to deploy if `public/dl` exists and sets `VITE_GITHUB_REPO`. `npm test`: 9 green.
* ✅ Pages: home, features, downloads, docs (bundled from `docs/`), about, privacy, 404; pt-BR + en; light/dark.
  `npm test`: 32 green (manifest validation incl. off-site URL rejection, downloads states, i18n key parity).
  Deploy: `scripts/deploy-website.ps1` (Vercel CLI login). Binaries are git-ignored.
* ✅ Polished with /impeccable + /frontend-design: hairline lists instead of card walls, quieter unavailable
  platform, no one-sided bars, themed selection/scrollbar/caret, mobile header fix.
* ✅ Download cards show the app icon, platform glyph and install steps (pt-BR + en); `npm test` 32 green
  (the docs test now waits up to 5 s for the lazily loaded Docs chunk — it timed out at 1 s on this PC).
* ✅ 2026-12-06 deployed 0.9.0 (versionCode 15, sha256 `e66b28d8…3224b712b`, signer `d3132916…efc64`): manifest, served APK
  hash, signer and source zip checked in production (first try). The dev PC runs installer 0.9.0 (needed: agent + server).
* ✅ 2026-12-05 deployed 0.8.1 source (APK unchanged: 0.8.0, versionCode 14). The dev PC runs installer 0.8.1.
* ✅ 2026-12-05 deployed 0.8.0 (versionCode 14, sha256 `a0bfdf0b…7dca6e1e`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production. The dev PC runs installer 0.8.0 (it is needed: the agent changed).
* ✅ 2026-12-05 deployed 0.7.2 (versionCode 13, sha256 `aa6f1777…bcf37c6`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production. Android-only release; the dev PC stays on installer 0.7.1.
* ✅ 2026-12-05 deployed 0.7.1 (versionCode 12, sha256 `14cd989f…ba47de3`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production (first try). The dev PC runs installer 0.7.1.
* ✅ 2026-12-05 deployed 0.7.0 (versionCode 11, sha256 `15639117…caf597`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production. One "TEAM_ACCESS_REQUIRED" refusal first; the retry 3 min later worked.
  The dev PC runs installer 0.7.0.
* ✅ 2026-12-05 deployed 0.6.0 (versionCode 10, sha256 `e78ab515…4dde09`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production. The first try hit Vercel "TEAM_ACCESS_REQUIRED" again; a retry minutes later worked.
  The dev PC runs installer 0.6.0.
* ✅ 2026-12-05 deployed 0.5.2 (versionCode 9, sha256 `1f218c16…eef317`, signer `d3132916…efc64`): manifest, served APK
  hash and signer checked in production.
* ✅ 2026-12-05 deployed 0.5.1 (versionCode 8, sha256 `8e16d743…bca769`) with the footer credit; manifest and APK hash
  checked in production.
* ✅ 2026-12-05 deployed 0.5.0 (versionCode 7, sha256 `489c3e5f…0bef22`, same signer `d3132916…efc64`): manifest, served
  APK and signer checked in production; source ZIP has only `.env.example` files.
* ✅ 2026-12-05 deployed 0.4.0 (versionCode 6, sha256 `498ecb2d…ba6719`, same signer): manifest, served APK and signer
  checked in production; source ZIP has no keystore/.env.
* ✅ 2026-12-05 deployed 0.3.0 (versionCode 4, sha256 `c9c057b3…09616`, same signer `d3132916…efc64`): the
  served APK and `/dl/android-update.json` checked in production.
* ✅ 2026-12-05 deployed 0.2.1 (versionCode 3, sha256 `98f0a4da…0e312`, same signer) as a test update. Before it:
  `/dl/android-update.json` (versionCode 2, 0.2.0) live; the served APK's SHA-256 matches
  the manifest (`d015df3c…49f33`) and it is signed with the same certificate as 0.1.0 (`d3132916…efc64`). ZIP, APK,
  SHA256SUMS 200. `deploy-website.ps1` no longer aborts on npx stderr under Windows PowerShell 5.1.
* ⏳ verify-email / reset-password pages (needs the backend's public URL).

### Database — Supabase project `pclink` (ref `gkxhmftcrhachaqgsmyc`, sa-east-1, free)
* ✅ Dedicated schema `pclink` (not exposed by the Data API; anon/authenticated revoked). V1 migration verified on
  its PostgreSQL 17 in a rolled-back transaction; security advisor clean. Setup: [docs/installation/supabase.md](docs/installation/supabase.md).
* ⏳ Backend not connected yet: needs the DB password (reset in the dashboard, kept out of git) and a host for the backend.
* The previous Supabase project "cursor" was paused on request (2026-12-03).

### Windows developer preview (`scripts/package-windows-preview.ps1`)
* ✅ Self-contained agent zip (43 MB) + `install-service.ps1` / `uninstall-service.ps1` + README, SHA-256 and manifest.
  Labelled "developer preview" everywhere. Superseded by the installer below.

### Windows installer (`scripts/build-installer.ps1`, `windows/Installer/`)
* ✅ 2026-12-05: shortcuts, the post-install run and the HKCU `Run` value (`--background`) start
  `Agent\PCLink.Agent.exe` directly; `PCLink.ps1` removed (deleted on upgrade). The tray icon replaces the console
  window as the on-screen indicator. (Entries below that mention the launcher/console are history.)
* ✅ 2026-12-04 personal-server mode: launcher sets `PCLINK_REGISTRATION=first-user-only`, keeps the server in the
  same console (closing the window stops server + agent — verified), shows LAN and Tailscale (`100.x`) addresses.
  Optional task **Start PC Link with Windows** = HKCU `Run` value "PC Link" (it replaced a Startup-folder
  shortcut, which the installer deletes; the real cause of the missing autostart is in the 1.0.1 notes), minimized (visible window,
  removed on uninstall). No `-Publish` any more: the installer stays local.
* ✅ `PCLink-Setup-<version>.exe` (140 MB, Inno Setup 6, per-user, no admin, no service): self-contained agent,
  local backend jar, trimmed Java 21 runtime (jlink), launcher `PCLink.ps1` (per-install JWT secret, starts the
  backend hidden, runs the agent in a visible window = on-screen indicator), Start-menu/desktop shortcuts, pt-BR + en.
  `-Publish` copies it to `website/public/dl` and rewrites the manifest (`scripts/write-downloads-manifest.ps1`).
* ✅ Live on the website (`/dl/PCLink-Setup-0.1.0-preview.1.exe`, sha256 `584a1a6e…87f2b4`); the old zip is gone and
  docs/installation/windows-preview.md now describes the installer. `deploy-website.ps1` uploads with
  `--archive=tgz` (Vercel rejects plain uploads of files over 100 MB).
* ⏳ CI (`windows.yml`, `release.yml`) calls the script but has not run it.

## Manual verifications

### 2026-12-06 — 1.0.1 starts with Windows, clean page window, steady FPS (dev PC)
* Autostart: the earlier "Windows skipped the Startup entry" was wrong. The installer had been run from a packaged
  (MSIX) app, whose registry and new AppData files are private, so the real HKCU `Run` value was never written. Installed
  from outside that app: Explorer started `PCLink.Agent.exe --background` after two real restarts (20:39 and 20:43).
  Always install and start PC Link outside packaged terminals. No code change was needed for this.
* Page window: Edge synced the user's extensions into the page's own profile (MetaMask opened). Now
  `--disable-extensions --disable-sync`; on the real install the page runs with 0 extension processes.
* Live screen PC → phone: the last picture is encoded again while the screen is still, and the encoder uses
  peak-constrained VBR with a QP floor of 22. `GpuEncoderRate` (`PCLINK_HW_TESTS=1`, Quick Sync, 1920 px) with only 15–18
  screen changes a second: 54–59 units/s on both monitors, 0.4–3 Mbps (about 10 Mbps before the rate control), 9–30 % of a core.
  Not yet watched on the real phone; NVENC / AMF not measured (they may refuse the rate values and keep their defaults).
* Started with Windows, the page now also opens by itself when a phone starts showing its screen (unit test only).
* Published on the website: update.json 33 / 1.0.1, APK sha256 `adce9515…ee89d71e`, ZIP, manual and signer checked.
* Installer 1.0.1 installed, server ready in 27 s, same device key, connected. (Started from a scheduled task with the
  default low priority it took 134 s.) Tests: Windows 293 green, website 11 green.

### 2026-12-06 — 1.0.0 phone screen on the PC (installer 1.0.0 on the dev PC + emulator)
* Installer 1.0.0 built (149.2 MB) and installed silently; agent + server UP.
* App 1.0.0 (versionCode 32) on the emulator: Tela → Mostrar o celular no PC → Android consent (tela inteira) →
  the PC Link page shows the phone in the Celular tab, 720x1600 (sizes are multiples of 16 now).
* FPS overlay on the page: 14–18 FPS while scrolling on the x86 emulator (PC CPU at 100 %, RAM 87 %); a still screen
  sends almost nothing (newest frame only, resend every 3 s). A real phone is expected to be faster; not measured yet.
* Parar on the phone ends the session on the PC (`phoneScreen.active=false`).
* Not verified on the emulator: the lock → "O celular bloqueou" notice → resume path (needs a real phone lock).
* Release bundle (`scripts/release-bundle.ps1 -Version 1.0.0`): installer, APK, PDF manual
  (`docs/manual/manual-pt-BR.html`, 14 pages, screenshots with the PC name, codes and addresses replaced), SHA256SUMS.

### 2026-12-05 — 0.5.0 history and alerts (dev PC + emulator); different networks through Tailscale
Installer 0.5.0 installed silently on the dev PC; `/actuator/health` UP. The Android 0.5.0 debug build on the emulator
connected with the LAN code: the "Histórico" card showed the first stored point from the real PC (CPU 61 %, RAM 93 %,
lowest free disk 43 %, CPU temperature "Indisponível" because this PC does not expose it); the "Alertas" card asked for
the Android notification permission and showed the thresholds. The emulator then signed out. Not yet seen: an alert
notification firing, the tray pause click. Tailscale: the notebook is in the user's tailnet (its Tailscale address, Private
profile, the `Tailscale-In` firewall rule covers it); the PC Link page shows a second code for that address, and
`/actuator/health` answers on it. The phone joins the same tailnet to connect from another Wi-Fi or mobile data.

### 2026-12-05 — 0.4.0 quick controls on the dev PC (read-only)
A throwaway program ran `WindowsQuickActions` on the dev PC (2 monitors, 1920x1080 each): monitor list correct (primary
first), now playing / volume read (67 %, 1 output device), volume set back to the same value, capture of monitor 0 =
1920x1080 JPEG of 186 KiB, process list 122 (17 protected). It caught a bug before shipping: `CopyFromScreen` rejects
`SourceCopy | CaptureBlt` (now `SourceCopy`). Media keys and end task were not pressed on the real PC. Installer
rebuilt and installed silently; the new agent and backend start, `/actuator/health` UP.

### 2026-12-05 — Windowless launcher on the dev PC
Installer rebuilt and installed silently over the previous version (data kept): `PCLink.ps1` gone, desktop shortcut
and HKCU `Run` (`--background`) point at `Agent\PCLink.Agent.exe`. Launching from the shortcut started the bundled
backend hidden (healthy in 9 s, no console window) and opened the page with the code for the PC's LAN address; a second
launch kept a single agent process. 🐛 Fixed: the empty "Connected phones" card showed because `.phones-card`
overrode `[hidden]` (global `[hidden] { display: none !important }`). Not checked: the tray icon visually, and the
phone list with a real phone. A force-killed agent leaves the Java server running (the next start reuses it).

### 2026-12-04 — PC Link page on the dev PC
Installed build: launching from the icon opened the "PC Link" Edge app window with the code for 192.168.1.20, the
countdown and the fingerprint (screenshot checked). Run key now passes `-Background` (no page at sign-in); a second
click on the icon only reopens the page. The dev PC's Wi-Fi ("Ser Wi-Fi") isolates clients and its Fortinet
firewall blocks Tailscale's control server: phone tests need another network (home Wi-Fi or the phone's hotspot).

### 2026-12-04 — Connect by code (installer launcher + Android emulator)
Isolated launcher (temp `LOCALAPPDATA`) + release APK on the Pixel 6 AVD, code carrying the PC's LAN IP.
1. Unpaired PC: typed only the window's code → fingerprint matched → Connect → "1 PC · 1 ONLINE", live dashboard.
2. Signed out → typed the new (link) code shown in the window → signed in as the owner; the window showed a fresh
   code right after.
3. New installer on the dev PC (`/TASKS=desktopicon,startup`): HKCU Run value present, old Startup `.lnk` gone,
   Desktop only gained "PC Link"; launched → health UP, window shows the code. Autostart after a reboot: to confirm.

### 2026-12-04 — Personal server mode (installer + Android emulator)
Isolated run of the new launcher (`LOCALAPPDATA` pointed at a temp folder) + fresh release APK on the Pixel 6 AVD.
1. App asked for the server, `http://10.0.2.2:18080` → create account "Dono" → account created (the first request hit
   the app's 30 s read timeout once on the cold emulator; the account existed on the server).
2. Second "Criar conta" → "Este servidor só aceita a conta do dono. Entre com ela." (403). Sign in → "Meus PCs".
3. Pair with code `C37TAWTE`; fingerprint `14A8 9798 … 9A25` matched the agent log → dashboard "AO VIVO", CPU 57 %.
4. WM_CLOSE on the launcher window → launcher, java and agent all exited; `/actuator/health` down.
5. Installed on the dev PC with tasks `desktopicon,startup`: Startup shortcut present; launching it → health UP in
   21 s, agent running from `%LOCALAPPDATA%ProgramsPC Link`. The owner DB was empty (first account = owner).

### 2026-12-04 — Android app end to end on an emulator, APK published
Emulator: Pixel 6 AVD, Android 36 (google_apis x86_64, WHPX). Isolated backend (installer's jlink runtime, `dev`,
port 18090) + agent with a temp `PCLINK_DATA_DIR`; the release APK (R8, signed) installed with adb.
1. Server `http://10.0.2.2:18090` → HTTP warning shown → connected. Created an account in the app → "My PCs" empty.
2. Pair: code from the agent → fingerprint on the phone matched the agent's → confirmed → dashboard "Online",
   "Live · every 2 s": CPU 41 % / 1.2 GHz, RAM 13.4/15.8 GB, disk C: 54 %; GPU load and temperatures "Unavailable"
   (agent not elevated — no fabricated values).
3. App restart keeps the session and lists the PC online. "Remove this PC" → list empty; the agent wiped its key and
   issued a code with a new fingerprint; re-paired with it.
4. 🐛 Found and fixed: the list stayed "0 PCs" when returning from pairing (now reloads on every resume) and "1 PCS"
   (now a plural resource). Re-verified on the emulator: "1 PC · 1 ONLINE" right after pairing. pt-BR checked.
5. Production: `/dl/PCLink-Android-0.1.0-preview.1.apk` → 200, `application/vnd.android.package-archive`, sha256
   `0b03bd5f…917831` = the APK tested above; `latest.json` lists Windows + Android. Install guide describes the app.
6. The PC's installed PC Link was updated in place with the latest installer (data and desktop shortcut kept; files
   match the new build).

### 2026-12-04 — Windows installer, Android build
1. `scripts/build-installer.ps1` → `PCLink-Setup-0.1.0-preview.1.exe` (140.4 MB). The bundled jlink runtime starts
   the backend jar (`dev`, port 18099): `/actuator/health` UP after 5 s.
2. Silent install to a temp folder (`/VERYSILENT /DIR=…`): exit 0, Agent/backend/runtime/launcher present, Start-menu
   shortcuts created; silent uninstall: exit 0, files removed.
3. Deployed to production: `/`, `/downloads`, `/docs/installation` → 200; `/dl/latest.json` lists only the
   installer; the installer downloaded from production (147 205 320 bytes) hashes to the manifest's SHA-256; the old
   zip URL → 404. Downloads page and installation guide checked in the browser pane.
4. Android: `assembleDebug` + `testDebugUnitTest` green after bumping library modules to compileSdk 37.2 and adding
   the Retrofit serialization converter to `core:data` tests. App not launched on a device.

### 2026-12-04 — Windows preview installed in user mode on the dev PC (no admin)
1. Zip hash matched `latest.json`; extracted with `Expand-Archive` to `%LOCALAPPDATA%\Programs\PCLink` with the backend
   jar (`dev` profile, H2 file DB under `data\backend`, port 18080). Desktop shortcuts "PC Link" (starts backend if
   needed + agent in a visible console) and "Parar PC Link".
2. Agent printed pairing code + fingerprint; `/pairing/preview` showed the same fingerprint; confirm (MONITOR) →
   `online: true`. WebSocket subscribe → real samples at +0.1 s, +2.1 s, +4.2 s (2 GPUs, 2 disks, `cpu.temperatureC = null`
   because not elevated). After stop + relaunch from the shortcut the agent reconnected with its stored key.
3. 🐛 Found: the preview zip stores paths with backslashes (`unzip` warns; non-Windows extractors may flatten them).
   Fixed 2026-12-04: the script writes `/` entries via System.IO.Compression; `unzip` and `Expand-Archive` both extract
   the folder tree (new sha256 `3561de4b…40f8f92`, not deployed yet).

### 2026-12-03 — Visual redesign "Signal Room" (website + Android design system)
1. Website restyled (tokens, Geist fonts, home hero with PC + phone scene, steps, capability grid, features/about as
   indexed lists, footer). `tsc` clean, `npm test` 32 green. Checked in the browser pane at 1440 px and 800 px,
   dark and light; mobile layout hides the PC window and keeps the phone.
2. Android `core/designsystem`: new colour tokens (+ `primarySoft`, `borderStrong`), radii, `overline` type style;
   MetricTile uses mono overline labels, ConnectionBadge is outlined. **Not compiled here** (no Android SDK).
3. Android screens previewed as static HTML in docs/design/android-preview.html (Meus PCs, painel, pareamento,
   energia), dark and light.

### 2026-12-03 — Website + Windows preview download on Vercel
1. Extracted the zip and started `PCLink.Agent.exe` with a temp `PCLINK_DATA_DIR`: process alive after 8 s
   (retrying an unreachable backend, as expected).
2. Production: `/`, `/downloads`, `/docs/installation`, `/features` → 200 (SPA rewrite); `/dl/latest.json` → 200 JSON;
   `/.env.local` → 404. The zip downloaded from production hashes to the manifest's SHA-256
   (`0e416608…7731f4`) and is served with `Content-Disposition: attachment`. Security headers (CSP, XFO) present.
3. Visual check (impeccable shots, 1440 and 390 px, dark): home and downloads; no console errors locally.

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
* 2026-12-05 (v1, additive, 0.5.0): device → server `device.state {paused}`; `DeviceDto.paused`, `device.status.paused`;
  error `DEVICE_PAUSED`; telemetry history/latest documented (5-min snapshots, hours 1..168).
* 2026-12-06 (v1, additive, 0.9.0 / 0.9.1): live screen `video` / `audio` negotiation, video and audio paths, errors
  `VIDEO_UNAVAILABLE` / `AUDIO_UNAVAILABLE`.

## Next actions
Working versions: **0.3.0 — Power**, **0.4.0 — Quick controls** (phone tests pending) and **0.5.0 — Reliable monitoring**
(code + tests done, emulator-verified) (plan in ROADMAP.md → Release plan).
1. ✅ 0.4.0 published (it includes the 0.3.1 status-bar fix). Update the phone in-app. Note: Vercel blocked two deploys
   for ~1 h ("commit author doesn't have access to this team"); the same script worked again later, nothing changed here.
2. Real phone: connect with the code on the PC Link page, allow power control, try Lock, then Sleep/Restart; record it.
3. ✅ HKCU Run autostart confirmed after two restarts (1.0.1). Check the tray icon (click, menu, tooltip).
4. ✅ Android status-bar icons on the light theme (0.3.1, emulator-verified).
5. Real phone 0.4.0: media keys + volume, screenshot of each monitor (the PC must show the notice), end a harmless app.
6. ✅ 0.5.0 published (see Website). Real phone: turn on Alertas, check the Histórico card after ~15 min; on the PC use
   the tray "Pausar acesso remoto" and check the phone shows the paused notice and refuses commands.
7. From another network: install Tailscale on the phone (same account), then use the PC Link page's Tailscale code.
8. ✅ 0.6.0 published (view-only live screen). Real phone: allow "Tela ao vivo", watch, then stop it from the PC tray
   item; try it over Tailscale too.
9. ✅ 0.7.0 published (mouse + keyboard control). Real phone: "Controlar", tap, drag, type with "Teclado".
10. ✅ 0.8.0 published (smoother relay). Real phone: compare fps with Auto / Nítida / Rápida on Wi-Fi and Tailscale.
    0.8.1 (DXGI capture, ≤ 30 fps): on the real phone, compare with 0.8.0 (the PC needs installer 0.8.1).
11. ✅ 0.9.0 published (H.264 video, ~60 fps). Real phone: compare fps and latency with 0.8.x on Wi-Fi and Tailscale,
    try Nítida / Rápida, check the picture after rotating and coming back to the app.
12. ✅ 0.9.1 published (PC sound on the phone). Real phone: play a video on the PC, check the sound follows the picture
    on Wi-Fi and Tailscale, try "Sem som"; the PC needs installer 0.9.1.
13. ✅ 0.9.2 published (CPU and GPU side by side on the PC page).
14. ✅ 0.9.3 published (movable tiles on the PC page). Real phone: hold and drag a tile, close the app, check the order.
15. ✅ 0.9.4 published (clipboard text both ways). Real phone: send a text, copy something on the PC and fetch it.
16. ✅ 0.9.5 published (PC files on the phone). Real phone: browse, save a photo, send a file to the PC.
17. ✅ 0.9.6 published (one stream for video and sound, AAC). Real phone: compare smoothness and sound with 0.9.5
    on Wi-Fi and Tailscale; the PC needs installer 0.9.6.
18. ✅ 0.9.7 published (landscape crash fixed, tabs on the PC page). Real phone: turn it during a live view, try each tab.
19. ✅ 0.9.8 published (alert choices aligned, shutdown like the Start menu). Real phone + PC (installer 0.9.8): shut down
    from Energia and check the PC really turns off.
20. ✅ 0.9.9 (Perfil, Tailscale, Atualizar, PC bloqueado, start after install). Real phone + PC (installer 0.9.9): Perfil,
    VPN switch, leave home Wi-Fi with Tailscale on and tap Atualizar, lock the PC and open Tela.
21. ✅ 0.9.10 (VPN switch on the PC list). Real phone: switch it from the first screen.
22. ✅ 0.9.11 (privacy: no account, PC name or addresses in Perfil; the PC stops sending the Tailscale account).
    Real phone + PC (installer 0.9.11): Perfil shows only states and the same-account note.
23. ✅ 0.9.12 (Encerrar no longer closes the app, clipboard buttons aligned). Real phone: Ver tela → Encerrar.
24. ✅ 0.10.0 (file checks, retries, several files at once). Real phone + PC (installer 0.10.0): send several photos,
    turn Wi-Fi off and on in the middle of a big file.
25. ✅ 0.10.1 (folders both ways, clipboard pictures, 4 MiB chunks). Real phone + PC (installer 0.10.1): send a folder,
    save a PC folder, copy a picture each way.
26. ✅ 0.11.0 (phone screen on the PC). Real phone + PC (installer 0.11.0): Mostrar o celular no PC, rotate, Parar
    on the PC page and on the phone.
27. ✅ 0.11.1 (hide the VPN switch). Real phone with Tailscale: touch "VPN" on the PC list → Esconder; reopen the
    app (still hidden); Perfil → turn "Botão VPN na lista de PCs" back on.
28. ✅ 1.0.0 (threat model review, phone screen stays on + resume after lock, up to 60 fps, FPS on the PC page,
    release ZIP with installer + APK + PDF manual). Real phone + PC (installer 1.0.0): share the phone screen, watch the
    FPS, lock the phone and tap the "O celular bloqueou" notice to continue. Gamer mode cancelled (2026-12-06).
29. Still open: Authenticode-signed installer (needs a certificate), AAB for the Play Store.
Blocked / outside versions: GitHub push needs `gh auth refresh -h github.com -s workflow`.
