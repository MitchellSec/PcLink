# Architecture Decision Records

## ADR-001 — Monorepo with four components (2026-12-03)
**Decision**: single repo (`backend`, `windows`, `android`, `website`, `shared`). **Why**: one protocol, one
version, atomic contract changes. **Consequence**: CI uses path filters per component.

## ADR-002 — Spring Boot 4.1 on Java 21 bytecode (2026-12-03)
Java 21 is the newest LTS available as a Temurin/Microsoft build on all CI runners; dev machines may run a
newer JDK (`--release 21`). Spring Boot 4.1.3 chosen over 4.2.0 (released days earlier) for stability.

## ADR-003 — Raw WebSocket + JSON envelope instead of STOMP (2026-12-03)
Clients are Kotlin (OkHttp) and .NET (`ClientWebSocket`); both speak raw WS natively, STOMP would add a
client library on each side for no benefit. Auth via one-time tickets so tokens never appear in URLs/logs.

## ADR-004 — ECDSA P-256 device keys (2026-12-03)
Supported natively by .NET (CNG), Java (SunEC) and Android Keystore; Ed25519 support is uneven across
these. Keys are generated on the PC; only the SPKI public key leaves it.

## ADR-005 — Service / SessionHost split on Windows (2026-12-03)
Services run in Session 0 and cannot capture the interactive desktop. The service holds identity and
connectivity; a per-session process running as the user does capture/input/files, so Windows ACLs apply
to remote actions and the service never needs to impersonate.

## ADR-006 — Backend never relays media (2026-12-03)
Media is P2P (DTLS-SRTP) or via TURN (still end-to-end encrypted). Keeps hosting free-tier friendly and
reduces data exposure.

## ADR-007 — Tailscale mode = candidate filtering, not a second protocol (2026-12-03)
Same signaling and WebRTC stack; peers keep only Tailscale-range ICE candidates. Avoids opening a direct
listener on the PC (attack surface) and needs no Tailscale API credentials.

## ADR-008 — Argon2id + rotating opaque refresh tokens (2026-12-03)
Argon2id via Spring Security (BouncyCastle). Refresh tokens are random 256-bit, stored hashed, rotated on
each use; reuse revokes the session family (detects theft).

## ADR-009 — Local tests on H2 (PostgreSQL mode), real PostgreSQL in CI (2026-12-03)
Docker Desktop could not be enabled on the dev machine (WSL2 missing, needs reboot). Flyway migrations are
written portable; Testcontainers PostgreSQL tests are `disabledWithoutDocker` locally and run in GitHub
Actions (ubuntu runners have Docker).

## ADR-010 — Gamepad emulation (2026-12-03)
ViGEmBus, the de-facto signed virtual-gamepad driver, is archived (no longer maintained). PC Link will
support it only as an optional, user-installed component with explicit consent, and always provide a
keyboard/mouse mapping fallback. Re-evaluate alternatives (e.g. Windows `InputInjector` gamepad injection,
which requires a packaged app with a restricted capability) in stage 7.
