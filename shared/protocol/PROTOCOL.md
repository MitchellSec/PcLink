# PC Link Protocol v1

Shared contract between backend, Android and Windows. **Any change here must be versioned**
(`protocolVersion`) and reflected in all three clients. JSON Schemas for the WebSocket envelope and payloads
live in [`../schemas`](../schemas).

Conventions
* JSON, UTF-8, `camelCase`. IDs are UUID v4 strings. Timestamps are ISO-8601 UTC (`2026-12-03T12:00:00Z`).
* REST base path: `/api/v1`. Auth header: `Authorization: Bearer <accessToken>`.
* Errors use RFC 9457 Problem Details:
  `{"type":"https://pclink.dev/errors/<code>","title":"...","status":400,"code":"VALIDATION_FAILED","detail":"...","errors":{"field":"msg"}}`
  Stable `code` values: `VALIDATION_FAILED, UNAUTHORIZED, FORBIDDEN, NOT_FOUND, CONFLICT, RATE_LIMITED,
  INVALID_CREDENTIALS, EMAIL_NOT_VERIFIED, TOKEN_EXPIRED, TOKEN_REUSED, PAIRING_CODE_INVALID,
  PAIRING_CODE_EXPIRED, PAIRING_LOCKED, DEVICE_OFFLINE, PERMISSION_DENIED, REPLAY_DETECTED, INTERNAL`.
* Clients send `X-Client: android/<version>` or `windows/<version>`.

## 1. REST

### Auth (`/auth`) — public unless noted
| Method & path | Body | Response |
|---|---|---|
| `POST /auth/register` | `{email, password, displayName, locale}` | `201 {userId}` — sends verification mail |
| `POST /auth/verify-email` | `{token}` | `204` |
| `POST /auth/resend-verification` | `{email}` | `204` (always, no user enumeration) |
| `POST /auth/login` | `{email, password, deviceName, platform}` | `200 TokenPair` |
| `POST /auth/refresh` | `{refreshToken}` | `200 TokenPair` (rotated) |
| `POST /auth/logout` 🔒 | `{refreshToken}` | `204` |
| `POST /auth/password/forgot` | `{email}` | `204` (always) |
| `POST /auth/password/reset` | `{token, newPassword}` | `204` — revokes all sessions |

`TokenPair = {accessToken, accessTokenExpiresAt, refreshToken, refreshTokenExpiresAt, sessionId, user: UserDto}`
`UserDto = {id, email, displayName, emailVerified, locale, createdAt}`

Password policy: 10–128 chars, not equal to e-mail, checked against a small built-in list of common passwords.

Registration mode (server setting `pclink.auth.registration`): `open` (default) or `first-user-only` — a personal
server that accepts only its owner. In `first-user-only`, `POST /auth/register` returns `403 FORBIDDEN` once one account
exists. Clients show it as "this server does not accept new accounts".
Login requires a verified e-mail **unless** `pclink.auth.require-email-verification=false` (dev only).

### Profile & sessions 🔒
| `GET /me` | → `UserDto` |
| `PATCH /me` | `{displayName?, locale?}` → `UserDto` |
| `POST /me/password` | `{currentPassword, newPassword}` → `204`, revokes other sessions |
| `GET /me/sessions` | → `[{id, deviceName, platform, createdAt, lastUsedAt, current}]` |
| `DELETE /me/sessions/{id}` | → `204` |

### Pairing
| `POST /pairing/codes` (public, rate-limited) | `{publicKey (base64 SPKI DER, P-256), deviceInfo: {hostname, osVersion, manufacturer, model, agentVersion}}` → `201 {pairingId, code, pollSecret, expiresAt, fingerprint}` |
| `GET /pairing/codes/{pairingId}/status` (header `X-Pairing-Secret`) | → `{status: PENDING|CONFIRMED|EXPIRED|LOCKED, deviceId?}` |
| `POST /pairing/preview` 🔒 | `{code}` → `{pairingId, hostname, osVersion, manufacturer, model, fingerprint, expiresAt}` |
| `POST /pairing/confirm` 🔒 | `{code, name, permissions: [Permission], unattendedAccess: bool}` → `201 DeviceDto` |

`fingerprint` = first 16 bytes of SHA-256(SPKI DER), hex, grouped `AB12-CD34-...` (8 groups of 4).

### Device auth (agent)
| `POST /devices/auth/challenge` | `{deviceId}` → `{challenge (base64 32 bytes), expiresAt (60 s)}` |
| `POST /devices/auth/token` | `{deviceId, challenge, signature (base64 DER ECDSA-SHA256 over UTF-8 "pclink-device-auth:v1:{deviceId}:{challenge}")}` → `{accessToken, expiresAt}` |

### Devices 🔒 (owner only — every query is scoped by the authenticated user ⇒ no IDOR)
| `GET /devices` | → `[DeviceDto]` |
| `GET /devices/{id}` | → `DeviceDto` |
| `PATCH /devices/{id}` | `{name}` → `DeviceDto` |
| `DELETE /devices/{id}` | → `204` (revokes credential, closes sessions, agent notified `device.revoked`) |
| `PUT /devices/{id}/permissions` | `{permissions: [Permission], unattendedAccess}` → `DeviceDto` |
| `GET /devices/{id}/telemetry/latest` | → `TelemetrySnapshot` or `404` |
| `GET /devices/{id}/telemetry/history?hours=24` | → `[TelemetrySummary]` |

`DeviceDto = {id, name, hostname, osVersion, manufacturer, model, agentVersion, fingerprint, online, lastSeenAt, pairedAt, permissions: [Permission], unattendedAccess, macAddresses: [string], tailscaleIp?}`
`Permission = MONITOR | REMOTE_CONTROL | FILES | CLIPBOARD | PROCESSES | POWER | MEDIA | SCREENSHOT | GAMEPAD`

### Sessions 🔒
| `POST /sessions` | `{deviceId, kind: DESKTOP|GAME|FILES, connectionMethod: WEBRTC|TAILSCALE}` → `201 RemoteSessionDto` (state `REQUESTED`) |
| `GET /sessions?active=true` | → `[RemoteSessionDto]` |
| `DELETE /sessions/{id}` | → `204` (ends it, both peers notified) |
| `GET /turn/credentials` | → `{iceServers: [{urls: [..], username?, credential?}], ttlSeconds}` |

`RemoteSessionDto = {id, deviceId, kind, connectionMethod, state: REQUESTED|ACCEPTED|ACTIVE|ENDED|REJECTED|FAILED, createdAt, endedAt?, endReason?}`

### Commands 🔒
| `POST /devices/{id}/commands` | `{type: CommandType, params: {}, nonce (16–64 chars, unique per user)}` → `202 CommandDto` |
| `GET /devices/{id}/commands/{commandId}` | → `CommandDto` |
| `POST /devices/{id}/commands/{commandId}/cancel` | → `CommandDto` |

`CommandDto = {id, deviceId, type, params, status: PENDING|RECEIVED|RUNNING|SUCCEEDED|FAILED|EXPIRED|CANCELLED, result?, error?, createdAt, expiresAt, completedAt?}`

| CommandType | Permission | params | result |
|---|---|---|---|
| `POWER_SHUTDOWN`, `POWER_RESTART` | POWER | `{delaySeconds: 0..600}` | `{}` |
| `POWER_SLEEP`, `POWER_LOCK` | POWER | `{}` | `{}` |
| `WAKE_ON_LAN` | POWER | `{relayDeviceId}` — another paired, online PC on the same LAN sends the magic packet | `{sent: true}` |
| `PROCESS_LIST` | PROCESSES | `{}` | `{processes: [{pid, name, cpuPercent, memoryBytes, status, protected}]}` |
| `PROCESS_KILL` | PROCESSES | `{pid, name}` (name must still match) | `{}` |
| `APP_LIST` | PROCESSES | `{}` | `{apps: [{appId, name}]}` |
| `APP_LAUNCH` | PROCESSES | `{appId}` (from APP_LIST only) | `{pid?}` |
| `MEDIA_KEY` | MEDIA | `{key: PLAY_PAUSE|NEXT|PREVIOUS|STOP|VOLUME_UP|VOLUME_DOWN|MUTE}` | `{}` |
| `MEDIA_SET_VOLUME` | MEDIA | `{level: 0..100}` | `{}` |
| `MEDIA_INFO` | MEDIA | `{}` | `{title?, artist?, app?, playing, volume, muted, outputDevices: [..]}` |
| `SCREENSHOT` | SCREENSHOT | `{monitorIndex}` | `{mime: "image/jpeg", dataBase64, width, height}` (≤ 4 MiB, not stored by the backend; relayed then dropped) |
| `MONITOR_LIST` | MONITOR | `{}` | `{monitors: [{index, name, width, height, primary}]}` |

### Notifications & preferences 🔒
| `PUT /push-tokens` | `{token, platform: ANDROID}` → `204` |
| `DELETE /push-tokens/{token}` | → `204` |
| `GET /notification-preferences` / `PUT` | `{enabled, categories: {CONNECTION, DEVICE_STATUS, HARDWARE_ALERT, TRANSFER, UPDATE: bool}, cpuTempThreshold, storageFreePercentThreshold, cpuUsageThreshold, cooldownMinutes}` |

### WebSocket ticket 🔒 (user or device token)
`POST /ws/ticket` → `{ticket, expiresAt}` — single use, 30 s. Connect `wss://host/ws?ticket=<ticket>`.

## 2. WebSocket

Envelope (both directions):
```json
{"v":1,"id":"uuid","type":"signal.offer","ts":"2026-12-03T12:00:00Z","sessionId":"uuid?","deviceId":"uuid?","payload":{}}
```
* `id` is unique; the server drops duplicates seen within 5 min (replay guard) and messages with `ts` more
  than 2 min off.
* Server pings every 25 s; clients must answer pong (standard WS control frames). Max message 64 KiB
  (screenshots use the REST command result path, chunked by the agent into the command result).

| type | direction | payload |
|---|---|---|
| `hello` | server → client | `{protocolVersion:1, principal: "user"|"device", serverTime}` |
| `error` | server → client | `{code, message, refId?}` |
| `device.status` | server → user | `{deviceId, online, lastSeenAt}` |
| `device.revoked` | server → device | `{}` (agent wipes credential, returns to pairing) |
| `device.permissions` | server → device | `{userId, permissions, unattendedAccess}` |
| `telemetry.subscribe` / `telemetry.unsubscribe` | user → server | `{deviceId}` (requires owner + `MONITOR`; else `error` `PERMISSION_DENIED`) |
| `telemetry.subscribe` / `telemetry.unsubscribe` | server → device | `{deviceId}` — sent when the first subscriber joins / the last one leaves (and on device connect if subscribers exist); the agent switches between the 2 s and 60 s sampling intervals |
| `telemetry.sample` | device → server → subscribed users | `TelemetrySample` (the server overwrites `deviceId` with the authenticated device) |
| `session.request` | server → device | `{sessionId, userId, kind, connectionMethod, permissions, iceServers}` |
| `session.accept` / `session.reject` | device → server | `{sessionId, reason?}` |
| `session.accepted` | server → user | `{sessionId, iceServers}` |
| `session.rejected` / `session.ended` | server → both | `{sessionId, reason}` |
| `session.end` | either → server | `{sessionId, reason}` |
| `signal.offer` / `signal.answer` | peer → server → peer | `{sessionId, sdp}` |
| `signal.ice` | peer → server → peer | `{sessionId, candidate, sdpMid, sdpMLineIndex}` |
| `command.execute` | server → device | `CommandDto` |
| `command.update` | device → server, server → user | `{commandId, status, result?, error?}` |
| `security.event` | server → user | `{event: NEW_LOGIN|SESSION_REVOKED|DEVICE_PAIRED|DEVICE_REMOVED, at}` |

Signaling relay rule: the server only forwards `signal.*` when the sender is one of the two parties
(`session.user_id` or `session.device_id`) of a session in state `ACCEPTED|ACTIVE`.

### TelemetrySample
```json
{
  "deviceId":"uuid","ts":"...",
  "cpu":{"name":"Intel Core i5-1135G7","vendor":"GenuineIntel","cores":4,"threads":8,"clockMhz":2400,"usagePercent":12.5,"perCore":[10.1,14.2],"temperatureC":null},
  "gpus":[{"name":"Intel Iris Xe","vendor":"Intel","kind":"INTEGRATED","usagePercent":3.0,"dedicatedMemoryBytes":134217728,"sharedMemoryBytes":8589934592,"dedicatedUsedBytes":null,"temperatureC":null,"clockMhz":null}],
  "memory":{"totalBytes":17179869184,"usedBytes":9000000000,"availableBytes":8179869184,"usagePercent":52.4,"speedMhz":3200,"modules":[{"capacityBytes":8589934592,"speedMhz":3200,"manufacturer":"Samsung"}]},
  "disks":[{"name":"C:","label":"Windows","mediaType":"SSD","totalBytes":512000000000,"freeBytes":200000000000,"readBytesPerSec":1024,"writeBytesPerSec":2048,"temperatureC":null,"health":"OK"|"WARNING"|"UNKNOWN"}],
  "network":[{"name":"Wi-Fi","ipv4":["192.168.0.10"],"up":true,"linkSpeedMbps":866,"rxBytesPerSec":1200,"txBytesPerSec":300}],
  "system":{"hostname":"DESKTOP-1","osVersion":"Windows 11 Pro 24H2 (26100)","uptimeSeconds":3600,"manufacturer":"Dell","model":"Inspiron","motherboard":"...","bios":"...","battery":{"present":true,"chargePercent":80,"charging":true}|null}
}
```
Any value the hardware does not expose is `null` — clients render "Unavailable"/"Indisponível". **Never
fabricate values.**

## 3. Data channel messages (WebRTC, JSON on `control`)
`{"t":"<type>", ...}`
| t | dir | fields |
|---|---|---|
| `mouse.move` | A→W | `x, y` normalized 0..1 (absolute, direct-touch mode) |
| `mouse.delta` | A→W | `dx, dy` pixels (touchpad mode) |
| `mouse.button` | A→W | `button: left|right|middle, down: bool` |
| `mouse.wheel` | A→W | `dx, dy` (wheel units, 120 = notch) |
| `key` | A→W | `vk` (Windows virtual-key), `down`, or `text` (Unicode string via KEYEVENTF_UNICODE) |
| `monitor.select` | A→W | `index` |
| `monitors` | W→A | `list: [{index, name, width, height, primary}], active` |
| `quality.set` | A→W | `mode: DATA_SAVER|BALANCED|PERFORMANCE` |
| `audio.set` | A→W | `enabled: bool` |
| `clipboard` | both | `kind: text|image, data (text or base64 PNG ≤ 2 MiB), hash` |
| `stats` | W→A | `fps, bitrateKbps, encoder, width, height` |
| `notice` | W→A | `code: INPUT_BLOCKED_SECURE_DESKTOP|UAC_PROMPT|PERMISSION_DENIED|..., message` |

Gamepad channel (binary, 16 bytes LE): `u16 buttons, i16 lx, i16 ly, i16 rx, i16 ry, u8 lt, u8 rt, u16 seq, u16 reserved`.

Files channel: JSON control frames `{"t":"list|stat|mkdir|rename|copy|move|delete|download|upload|chunk-ack|cancel|pause|resume", ...}`
plus binary chunks `[16-byte transferId][8-byte offset LE][payload ≤ 256 KiB]`. Final `{"t":"complete", transferId, sha256}`.
Roots are limited to the user's profile folders allowed in agent settings (default: Desktop, Documents,
Downloads, Pictures, Music, Videos). Paths are canonicalized; reparse points outside the root are refused.
