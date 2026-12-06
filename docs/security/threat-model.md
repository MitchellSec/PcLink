# Threat model (STRIDE)

Reviewed for 1.0.0 (2026-12-06). Assets: control of the user's PC; files, clipboard and screen contents (PC and
phone); account credentials; device private keys; refresh tokens; audit trail.

Trust boundaries: (1) Phone ↔ network ↔ personal server (Spring Boot on the user's PC, port 18080); (2) Agent ↔
server (device token over HTTP + WebSocket); (3) local PC Link page (loopback HTTP) ↔ the PC's other local processes
and web pages; (4) Server ↔ embedded database. There is no Windows service ↔ desktop IPC any more: the agent runs in
the signed-in user's session (tray + PC Link page).

| # | Threat (STRIDE) | Where | Mitigation | Status |
|---|---|---|---|---|
| S1 | Spoofing a user via stolen password | Server auth | Argon2id, login rate limit per IP+email, generic errors, `security.event` NEW_LOGIN, session list + revoke | Implemented + tested |
| S2 | Spoofing a PC (fake agent) | Pairing / device auth | Device key pair (ECDSA P-256); fingerprint shown on the PC page and the phone before Connect; signed challenge for every token | Implemented + tested |
| S3 | Connection / pairing code guessing | Pairing, connect by code | 31^8 space, short TTL, attempts per code, per-IP limits; connect-by-code only on personal servers (first user) | Implemented + tested |
| S4 | Stolen refresh token | Phone storage | Android Keystore-encrypted store; rotation + reuse detection revokes the family | Implemented + tested |
| S5 | Another local web page or process drives the PC Link page | Loopback page (trust boundary 3) | 127.0.0.1 only, random port, random 192-bit token in every path, Host must be the loopback address (no DNS rebinding), strict CSP, read-only except `POST phone/stop` | Implemented + tested |
| T1 | Tampering with signaling | WS relay | Relay only between the session's own user and PC | Implemented + tested |
| T2 | Command tampering / replay | Commands | Nonce uniqueness, expiry, agent replay cache by command id, server + agent validation of every parameter | Implemented + tested |
| T3 | Path traversal / junction escape | Files | Fixed roots, canonical paths, reparse points refused, uploads only inside Downloads\PC Link, never overwrite, SHA-256 per chunk | Implemented + tested |
| R1 | User denies having done an action | All | Audit log (actor, action, target, IP, time), including live view and phone-screen sessions | Implemented |
| I1 | IDOR on devices/sessions/commands/phone screen | REST | Queries scoped by owner; 404 for others' resources; a PC sees only its own sessions | Implemented + tested |
| I2 | Sensitive data in logs / UI | Server, apps | No tokens, passwords or content in logs; the app shows no PC name, address or Tailscale account where not needed | Implemented |
| I3 | Clipboard / files leaking | Clipboard, files | Off until allowed per PC (CLIPBOARD, FILES); pictures need both; size limits; the PC shows a notice each time | Implemented + tested |
| I4 | Server sees screen content | Live view (PC → phone), phone screen (phone → PC) | Frames pass through the user's own server in memory only, newest frame only, never stored or logged; HTTPS when a public server is used | Accepted (personal server is the user's own PC) |
| I5 | Hidden capture | Live view, phone screen | PC: tray indicator + notices for every session; phone: Android's own capture consent, foreground-service notification with Stop, status-bar chip | By design |
| D1 | Flooding auth/pairing/WS/uploads | Server | Rate limits, WS message cap 64 KiB, frame caps (2 MiB PC, 1 MiB phone), one frame in flight, idle sessions reaped | Implemented + tested |
| D2 | Agent resource exhaustion | Windows | Capture only during sessions; bounded queues; back-pressure on every upload | Implemented |
| E1 | Local user escalates through the agent | Windows | No IPC endpoint, no generic exec; the agent runs as the signed-in user | Not applicable |
| E2 | Remote user escalates beyond the signed-in user | Windows | Input via SendInput only (no Secure Desktop, no UAC bypass); files in the user's own folders | By design |
| E3 | Phone with only MONITOR performs POWER/FILES/… | Server + agent | Double permission check (server, then agent snapshot) | Implemented + tested |
| E4 | PC controls the phone | Phone screen | View only: no input path from PC to phone exists | By design |

Known limits (1.0.0):
* The device key is protected with DPAPI LocalMachine scope: another account on the same PC could use it. Single-user
  PCs are the target; documented.
* The Windows installer is not Authenticode-signed (no code-signing certificate). SHA-256 checksums are published with
  every release; SmartScreen may warn on first run.
* The personal server speaks HTTP on the LAN; the app warns, and Tailscale (WireGuard) is recommended outside home.

Review cadence: before each minor release, and for every change touching auth, pairing, commands, files, capture.
OWASP references: ASVS 4.0 (L2 target) for the server, MASVS for Android.
