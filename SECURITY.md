# Security Policy

PC Link can control computers remotely. Security is a product requirement, not an option.

## Reporting a vulnerability
Please **do not open public issues** for vulnerabilities. Use GitHub's *Report a vulnerability*
(private security advisory) on this repository. We aim to acknowledge within 7 days. Coordinated disclosure:
90 days or when a fix ships, whichever comes first.

## Supported versions
Only the latest minor release receives security fixes.

## Security model (summary)
| Area | Control |
|---|---|
| Transport | HTTPS/WSS (TLS 1.2+) for API & signaling; WebRTC media/data always DTLS-SRTP |
| Passwords | Argon2id (Spring Security defaults v5.8: m=16 MiB, t=2, p=1, 32-byte hash) |
| User tokens | JWT access 15 min; opaque refresh token, SHA-256 at rest, rotated on use, reuse ⇒ family revoked |
| Device identity | ECDSA P-256 key generated on the PC, DPAPI (LocalMachine) protected; challenge-response auth |
| Pairing | 8-char single-use code, 5 min TTL, 5 attempts then lock, rate limited; fingerprint shown on both sides |
| Authorization | Owner scoping on every query (IDOR → 404); per-device permissions; re-checked by the Windows agent |
| Unattended access | Only if explicitly granted at pairing; the PC owner can pause remote access at any time (tray) |
| Replay | Unique message ids + timestamp window on WS; per-user command nonces; 60 s command expiry |
| Abuse | Rate limits on auth, pairing and device auth; audit log of security events (90 days) |
| Files | Allowed roots only, canonical paths, reparse-point escape rejected, runs as the logged-on user |
| Privilege separation | Service (LocalSystem) never captures; capture/input in the user's session process; authenticated named pipes with restrictive DACLs |
| Secrets | Env vars / CI secrets; Android Keystore; Windows DPAPI; nothing in git |
| Data minimization | No screenshots, files, audio, video or clipboard stored server-side |

## Things PC Link will never do
Arbitrary remote command/script execution · UAC or Secure Desktop bypass · hidden capture or hidden
persistence · keylogging · disabling or evading antivirus/Defender · extracting passwords or credentials ·
silent installation without consent · hiding its tray icon, process or connections from the PC owner.

## Threat model
See [docs/security/threat-model.md](docs/security/threat-model.md) (STRIDE).
