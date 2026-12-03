---
name: pclink-spring-boot
description: Conventions for the PC Link Spring Boot backend (Java 21, Spring Security, JPA, Flyway, PostgreSQL, WebSocket). Use when writing or reviewing code in backend/.
---
# Backend conventions
Packages under `dev.pclink.backend`: `auth`, `user`, `device`, `pairing`, `session`, `command`, `telemetry`, `notification`, `audit`, `ws`, `config`, `common`.
- Controllers thin; services transactional; DTOs as Java records with Bean Validation.
- Owner scoping: `findByIdAndOwnerId(...)`; never `findById` on user resources in controllers.
- Errors: `ApiException(ErrorCode, status)` → `@RestControllerAdvice` → ProblemDetail with `code`.
- Rate limits: in-memory token buckets (Bucket4j-style, custom) keyed by IP and by user for login, register, pairing, forgot-password.
- Config via env: `PCLINK_JWT_SECRET` (≥ 32 bytes), `PCLINK_TURN_SECRET`, `SPRING_DATASOURCE_*`, `PCLINK_MAIL_*`, `PCLINK_FCM_CREDENTIALS`.
- Scheduled cleanup jobs for expired codes/tokens/telemetry/audit retention.
## Validation
`./mvnw verify` green. Tests for auth, isolation between users, pairing, revocation, replay, rate limiting, WebSocket relay.
