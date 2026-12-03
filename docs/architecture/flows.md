# Flows

Pairing and session-request diagrams are in [ARCHITECTURE.md](../../ARCHITECTURE.md).

## Authentication & token refresh
```mermaid
sequenceDiagram
  participant A as Android
  participant B as Backend
  A->>B: POST /auth/login {email, password}
  B->>B: Argon2id verify, rate limit, email verified?
  B-->>A: access JWT (15 min) + refresh R1 (family F)
  A->>B: API calls with Bearer access
  B-->>A: 401 TOKEN_EXPIRED
  A->>B: POST /auth/refresh {R1}
  B->>B: R1 valid & unused → mark used, issue R2 (family F)
  B-->>A: access' + R2
  Note over A,B: If R1 is presented again (stolen copy) → TOKEN_REUSED, family F revoked
```

## WebRTC connection
```mermaid
sequenceDiagram
  participant A as Android
  participant B as Backend (WSS)
  participant W as SessionHost
  participant T as TURN
  A->>B: GET /turn/credentials
  A->>B: signal.offer (SDP, DTLS fingerprint)
  B->>W: signal.offer
  W->>B: signal.answer
  B->>A: signal.answer
  A-->>W: signal.ice (relayed both ways)
  alt direct path works
    A<<->>W: DTLS-SRTP media + SCTP data channels (P2P)
  else symmetric NAT
    A<<->>T: relayed (still end-to-end encrypted)
    T<<->>W: relayed
  end
```

## File transfer (download PC → phone)
```mermaid
sequenceDiagram
  participant A as Android
  participant W as SessionHost (as user)
  A->>W: files: {t:download, path}
  W->>W: canonicalize, allowed root?, no reparse escape, size limit
  W-->>A: {t:meta, transferId, size, sha256?}
  loop 256 KiB chunks
    W-->>A: [id][offset][bytes]
    A-->>W: {t:chunk-ack, offset}
  end
  W-->>A: {t:complete, sha256}
  A->>A: verify SHA-256, write via SAF; on mismatch → retry/fail
  Note over A,W: pause = stop acking; resume = {t:resume, offset}
```

## Command flow
```mermaid
stateDiagram-v2
  [*] --> PENDING: POST /devices/{id}/commands (owner+permission+nonce ok)
  PENDING --> RECEIVED: agent acks command.execute
  PENDING --> EXPIRED: 60 s without ack
  PENDING --> CANCELLED: user cancels
  RECEIVED --> RUNNING
  RUNNING --> SUCCEEDED
  RUNNING --> FAILED: validation (agent) / OS error
  RECEIVED --> FAILED: local policy denies
```

## Update
```mermaid
flowchart TD
  C[App checks GitHub Releases latest] --> N{newer SemVer?}
  N -- no --> X[done]
  N -- yes --> U[notify user]
  U -->|consent| D[download asset + SHA256SUMS.txt]
  D --> H{SHA-256 matches?}
  H -- no --> F[delete, report]
  H -- yes --> S{Android: signing cert == installed\nWindows: Authenticode valid if signed}
  S -- no --> F
  S -- yes --> I[hand to system installer\nPackageInstaller / installer .exe with UAC]
```

## Session lifecycle
```mermaid
stateDiagram-v2
  [*] --> REQUESTED
  REQUESTED --> ACCEPTED: agent accepts (policy ok)
  REQUESTED --> REJECTED: paused / no unattended / offline
  ACCEPTED --> ACTIVE: ICE connected
  ACTIVE --> ACTIVE: ICE restart (reconnect)
  ACTIVE --> ENDED: user / PC owner (tray) / revoke / timeout
  ACCEPTED --> FAILED: ICE failed x3
  ENDED --> [*]
```
