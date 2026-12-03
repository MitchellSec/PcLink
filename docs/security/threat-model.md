# Threat model (STRIDE)

Assets: control of the user's PC; files and screen contents; account credentials; device private keys;
refresh tokens; audit trail.

Trust boundaries: (1) Phone ↔ Internet ↔ Backend; (2) Agent ↔ Backend; (3) Phone ↔ PC peer link
(P2P/TURN/Tailscale); (4) Service (SYSTEM) ↔ SessionHost/Desktop (user) on the PC; (5) Backend ↔ DB.

| # | Threat (STRIDE) | Where | Mitigation | Status |
|---|---|---|---|---|
| S1 | Spoofing a user via stolen password | Backend auth | Argon2id, login rate limit per IP+email, generic errors, security.event NEW_LOGIN notification, session list + revoke | Implemented (backend) |
| S2 | Spoofing a PC (fake agent) | Pairing / device auth | Device key pair; fingerprint shown on PC and phone before confirm; challenge signed with ECDSA | Implemented (backend), Windows in progress |
| S3 | Pairing code guessing | Pairing | 31^8 ≈ 8.5e11 space, 5-min TTL, 5 attempts/code, per-user & per-IP limits | Implemented |
| S4 | Stolen refresh token | Phone storage | Keystore-encrypted, rotation + reuse detection revokes family | Backend implemented; Android in progress |
| T1 | Tampering with signaling (injecting SDP) | WS relay | Relay only between session parties; DTLS fingerprints in SDP authenticate the media path end-to-end over TLS signaling | Implemented |
| T2 | Command tampering / replay | Commands | TLS, nonce uniqueness, expiry, agent replay cache by command id | Backend implemented |
| T3 | Path traversal / junction escape | Files | Canonicalization, allowed roots, reparse checks, user-context ACLs | Windows in progress |
| R1 | User denies having done an action | All | Audit log (actor, action, target, IP, time) — 90 days | Implemented |
| I1 | IDOR on devices/sessions/commands | REST | Queries scoped by owner id; 404 for others' resources; tests | Implemented + tested |
| I2 | Sensitive data in logs / push payloads | Backend, apps | No tokens/passwords/content in logs; generic notification text | Implemented (backend) |
| I3 | Clipboard leaking secrets | Clipboard sync | Opt-in per session, sensitive flag honored, size limits | Planned (stage 6) |
| I4 | Backend sees media | Streaming | Backend never relays media; TURN only relays encrypted DTLS-SRTP | By design |
| D1 | Flooding auth/pairing/WS | Backend | Rate limits, WS message size cap, tickets | Implemented |
| D2 | Agent resource exhaustion | Windows | Capture only during sessions; bounded queues; IPC frame cap 1 MiB | In progress |
| E1 | Local user escalates via named pipe to SYSTEM | Windows IPC | Pipe DACL (SYSTEM, Admins, interactive user), per-launch token, strict message schema, no generic exec | In progress |
| E2 | Remote user escalates beyond the logged-on user | Windows | Input/files run as user; UAC/Secure Desktop not bypassed; protected processes | By design |
| E3 | Phone with only MONITOR permission performs POWER | Backend + agent | Double permission check | Backend implemented |

Review cadence: before each minor release, and for every PR touching auth, pairing, IPC, commands, files.
OWASP references: ASVS 4.0 (L2 target) for backend, MASVS for Android.
