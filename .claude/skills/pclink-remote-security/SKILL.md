---
name: pclink-remote-security
description: Security rules for every PC Link remote-access feature (auth, pairing, permissions, commands, files, IPC, logging). Use when implementing or reviewing anything that can act on a remote PC.
---
# Remote security checklist
- AuthN on every REST endpoint and WS connection; AuthZ by owner + permission on every action.
- Re-check permission and local policy in the Windows agent; reject when paused.
- Replay: unique ids/nonces + timestamp window; command expiry 60 s.
- Files: canonicalize, require path under an allowed root, reject reparse points escaping the root, run as the user (ACLs apply), size and free-space checks, SHA-256 verification.
- Processes: allow-list operations; protected process list; confirm data-loss risk on the phone.
- Clipboard: opt-in per session, size limits, skip content flagged sensitive (`ClipDescription.EXTRA_IS_SENSITIVE`, Windows `ExcludeClipboardContentFromMonitorProcessing` / `CanIncludeInClipboardHistory=0`).
- Logging: never log tokens, passwords, clipboard, file contents, key material.
- Forbidden: arbitrary command execution, UAC/Secure Desktop bypass, hidden capture/persistence, keylogging, AV tampering, credential extraction.
## Validation
Negative tests for each rule (other user's device → 404, missing permission → 403, replayed nonce → 409, traversal → rejected).
