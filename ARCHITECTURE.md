# PC Link — Architecture

> Source of truth for module boundaries and contracts. Protocol details live in
> [`shared/protocol/PROTOCOL.md`](shared/protocol/PROTOCOL.md); security model in [SECURITY.md](SECURITY.md)
> and [`docs/security/threat-model.md`](docs/security/threat-model.md). Decisions are logged in
> [`docs/architecture/decisions.md`](docs/architecture/decisions.md).

## 1. Components

```mermaid
flowchart LR
  subgraph Phone[Android app]
    UI[Compose UI] --> VM[ViewModels]
    VM --> Repo[Repositories]
    Repo --> REST1[Retrofit/OkHttp]
    Repo --> WS1[WebSocket client]
    Repo --> RTC1[WebRTC peer]
  end
  subgraph Cloud[Backend - Spring Boot]
    API[REST /api/v1] --> DB[(PostgreSQL)]
    WSS[WebSocket /ws\nsignaling + events] --> DB
    API --> FCM[FCM sender]
  end
  subgraph PC[Windows PC]
    SVC[PCLink.Agent\nWindows Service - LocalSystem] -- named pipe, ACL + token --> HOST[PCLink.SessionHost\nuser session]
    SVC -- named pipe --> DESK[PCLink.Desktop\nWinUI 3 + tray]
    HOST --> CAP[Capture DXGI/WGC]
    HOST --> ENC[H.264 encoder QSV/NVENC/AMF/SW]
    HOST --> AUD[WASAPI loopback -> Opus]
    HOST --> INP[SendInput]
  end
  REST1 -- HTTPS --> API
  WS1 -- WSS --> WSS
  SVC -- WSS --> WSS
  RTC1 <-. DTLS-SRTP P2P / TURN / Tailscale .-> HOST
  TURN[(coturn)] -.-> RTC1
  TURN -.-> HOST
```

| Component | Tech | Responsibility |
|---|---|---|
| `backend/` | Java 21, Spring Boot 4.1, Spring Security, JPA, Flyway, PostgreSQL, raw WebSocket | Accounts, tokens, devices, pairing, permissions, session brokering, WebRTC signaling relay, authorized command routing, telemetry fan-out, push notifications, audit |
| `windows/PCLink.Agent` | .NET 10 Worker Service (LocalSystem) | Device identity, backend connection, telemetry, power actions, launches SessionHost into the active console session, local policy (pause remote access) |
| `windows/PCLink.SessionHost` | .NET 10, runs as the logged-on user | Screen/audio capture, encoding, WebRTC peer, input injection, clipboard, files, processes, media — always *as the user*, so Windows ACLs apply |
| `windows/PCLink.Desktop` | WinUI 3 (Windows App SDK) | Dashboard, pairing QR/code, permissions, sessions, tray icon with "stop session" |
| `windows/PCLink.Core` | .NET 10 class library | Shared protocol DTOs, IPC framing, configuration |
| `windows/PCLink.Hardware` | .NET 10 + LibreHardwareMonitorLib + perf counters/WMI | Real telemetry; returns `null` (→ "Unavailable") when a sensor is not exposed |
| `windows/PCLink.Security` | .NET 10 | ECDSA P-256 device key (DPAPI machine scope), path sandboxing, command validation, replay cache |
| `windows/PCLink.Input` / `PCLink.Streaming` | .NET 10 | SendInput wrappers; capture/encode/WebRTC pipeline |
| `android/` | Kotlin, Compose, Material 3, Hilt, Retrofit, Room, DataStore, WorkManager, WebRTC | Phone/tablet client |
| `website/` | React + TypeScript + Vite, hosted on Vercel | Marketing, downloads, docs |
| `infrastructure/` | Docker Compose, coturn | Self-hosted backend + TURN |

### Why the Windows side is split
Windows services run in **Session 0**, which has no access to the interactive desktop. The service therefore
never captures the screen. It launches `PCLink.SessionHost` inside the active console session
(`WTSGetActiveConsoleSessionId` → `WTSQueryUserToken` → `CreateProcessAsUser`) and talks to it over a named
pipe whose DACL only allows `SYSTEM` and the logged-on user's SID; every connection must also present a
random 256-bit token handed to the child at launch. Capture and encoding run **only while an authorized
session exists**.

## 2. Identity & trust model

* **Users** authenticate with e-mail + password (Argon2id). Access token: JWT HS256, 15 min. Refresh token:
  opaque 256-bit random, stored as SHA-256 hash, **rotated on every use**, reuse of a rotated token revokes
  the whole family (session).
* **Devices (PCs)** own an **ECDSA P-256** key pair generated locally and protected with DPAPI
  (LocalMachine scope, file ACL SYSTEM + Administrators). The public key is registered during pairing.
  The agent obtains a device access token (JWT, 15 min, `typ=device`) by signing a server challenge.
* **Phones** are represented by user sessions (`user_sessions`), each with its own refresh-token family,
  listable and revocable.
* **Permissions** are per (device, user): `MONITOR`, `REMOTE_CONTROL`, `FILES`, `CLIPBOARD`, `PROCESSES`,
  `POWER`, `MEDIA`, `SCREENSHOT`, `GAMEPAD`, plus `unattendedAccess`. Checked in the backend **and again**
  in the agent (which also applies the local owner's policy — e.g. "pause remote access").

## 3. Pairing

```mermaid
sequenceDiagram
  participant W as Windows agent
  participant B as Backend
  participant A as Android (logged in)
  W->>B: POST /pairing/codes {publicKey, deviceInfo}
  B-->>W: {pairingId, code (8 chars), pollSecret, expiresAt (5 min), fingerprint}
  W->>W: Show QR (pclink://pair?code=..&fp=..) + code + fingerprint
  A->>B: POST /pairing/preview {code}
  B-->>A: {deviceName, os, fingerprint}
  A->>A: User compares fingerprint, picks permissions + unattended
  A->>B: POST /pairing/confirm {code, name, permissions, unattendedAccess}
  B->>B: create Device + DeviceCredential + DevicePermissions, code consumed
  W->>B: GET /pairing/codes/{id}/status (X-Pairing-Secret)
  B-->>W: {status: CONFIRMED, deviceId}
  W->>B: POST /devices/auth/challenge -> sign -> /devices/auth/token
```

Codes: 8 chars from a 31-symbol alphabet (no 0/O/1/I/L), single use, 5-minute TTL, max 5 failed
attempts per code, per-user and per-IP rate limits.

## 4. Remote session & connection methods

```mermaid
sequenceDiagram
  participant A as Android
  participant B as Backend
  participant W as Agent/SessionHost
  A->>B: POST /sessions {deviceId, kind, connectionMethod}
  B->>B: check owner + REMOTE_CONTROL + device online
  B->>W: WS session.request {sessionId, permissions, iceServers}
  W->>W: local policy check (paused? unattended?) -> start SessionHost
  W->>B: WS session.accept
  B->>A: WS session.accepted {iceServers}
  A->>B: WS signal.offer -> relayed to W
  W->>B: WS signal.answer -> relayed to A
  A-->>W: ICE candidates (relayed), then DTLS-SRTP media + data channels P2P or via TURN
```

* **Method A – WebRTC**: STUN + TURN (coturn, `use-auth-secret`, credentials valid 1 h, issued by
  `GET /api/v1/turn/credentials`). P2P preferred; the client reports whether the selected candidate pair is
  `host/srflx` (direct) or `relay` (TURN).
* **Method B – Tailscale**: same signaling, but both peers restrict ICE candidates to Tailscale ranges
  (`100.64.0.0/10`, `fd7a:115c:a1e0::/48`) and skip TURN. No ports are opened to the internet and no
  Tailscale credentials ever enter this codebase — the user installs and logs into Tailscale themselves.
* The backend **never relays media**. It relays only signaling messages between the two parties of a session.

### Data channels (inside the WebRTC connection)
| Label | Ordered | Purpose |
|---|---|---|
| `control` | yes | input events, monitor switch, quality mode, clipboard, metrics |
| `files` | yes | chunked transfer (256 KiB), SHA-256 per file, resume by offset |
| `gamepad` | no, maxRetransmits 0 | gamepad state at up to 120 Hz |

## 5. Commands (out-of-session actions)

Power, process, app launch, media and screenshot can be run without an open video session:
`POST /api/v1/devices/{id}/commands {type, params, nonce}` → backend validates owner, permission, schema and
nonce uniqueness → stores `command_requests` (PENDING) → pushes over the agent's WebSocket →
agent re-validates (type allow-list, local policy, expiry 60 s, replay cache by id) → returns states
`RECEIVED → RUNNING → SUCCEEDED | FAILED`; the backend expires stale ones (`EXPIRED`), the user may `CANCEL`.
**There is no "run arbitrary command" type.**

## 6. Telemetry
The agent samples cheaply every 2 s while any client is subscribed (`telemetry.subscribe`), every 60 s
otherwise, and stores one snapshot every 5 min in `telemetry_snapshots` (retained 7 days). Live samples are
fanned out by the backend over WebSocket and never persisted.

## 7. Data minimization
No screenshots, files, audio, video or clipboard content are stored by the backend. Audit logs keep
90 days, telemetry 7 days, expired pairing codes 1 day.

## 8. Deployment (free-tier oriented)
See [`docs/installation/free-deployment.md`](docs/installation/free-deployment.md). Summary: backend +
PostgreSQL + coturn via Docker Compose on a free VM (e.g. Oracle Cloud Always Free) or the user's own
always-on machine; website on Vercel; push via FCM; Tailscale as a zero-infra alternative for personal use.
