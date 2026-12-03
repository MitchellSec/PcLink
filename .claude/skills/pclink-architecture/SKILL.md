---
name: pclink-architecture
description: Architecture rules and contract workflow for PC Link. Use when changing module boundaries, the REST/WebSocket/data-channel protocol, or integrating backend, Windows and Android work.
---
# PC Link architecture
Sources of truth: ARCHITECTURE.md, shared/protocol/PROTOCOL.md, shared/schemas/*.json, docs/architecture/decisions.md.

## Rules
1. Contract first: edit PROTOCOL.md + schema, bump `protocolVersion` only for breaking changes, then update backend → Windows → Android.
2. Backend never relays media; only signaling and small command results.
3. Windows service (Session 0) never captures; SessionHost in the user session does, only during authorized sessions.
4. Permissions checked in backend and agent; local owner policy always wins.
5. Record every non-trivial decision as an ADR (context / decision / consequences / alternatives).

## Validation
- PROTOCOL.md types match backend DTOs (`backend/.../api/dto`), `windows/PCLink.Core/Protocol`, `android/core/model`.
- Integration test or manual check recorded in PROGRESS.md.
