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
  PAIRING_CODE_EXPIRED, PAIRING_LOCKED, DEVICE_OFFLINE, DEVICE_PAUSED (0.5.0), SESSION_ENDED (0.6.0), VIDEO_UNAVAILABLE (0.9.0), AUDIO_UNAVAILABLE (0.9.1), PERMISSION_DENIED, REPLAY_DETECTED, INTERNAL`.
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

### Connect by code (personal servers only — `first-user-only`) — public, rate-limited
Added 2026-12-04 (v1, additive). Lets the phone connect with only the code shown on the PC: no server address and no
e-mail/password. Seeing the code on the PC's screen is the proof of ownership (same trust as pairing), confirmed by
the fingerprint check. On `open` servers every `/connect/*` call returns `403 FORBIDDEN`.

| `POST /connect/preview` | `{code}` → `{hostname, osVersion, manufacturer, model, fingerprint, expiresAt, paired: bool}` |
| `POST /connect/confirm` | `{code, deviceName, platform, locale?}` → `200 TokenPair` (a user session for the server's owner) |
| `POST /agent/link-code` (device token) | → `201 {code, expiresAt}` — a code for an **already paired** PC |
| `GET /agent/owner-sessions` (device token) | → `200 {sessions: [{deviceName, platform, signedInAt, lastActiveAt, online, watching}]}` — the owner's signed-in apps (not revoked), newest activity first, so the PC can show which phone is connected. `online`: has a live WebSocket; `watching`: subscribed to this PC's telemetry. No ids, IPs or tokens. Added 2026-12-04, additive |

`code` is either a PENDING pairing code (PC not paired yet: confirm creates the owner account if the server has none,
pairs the PC to it with `MONITOR`, named after its hostname) or a link code from `/agent/link-code` (PC already paired:
confirm signs in as that PC's owner). Link codes use the pairing alphabet, are single-use, live 10 minutes and are
kept in memory; issuing a new one invalidates the previous one, and using one sends `device.linkCodeUsed` to the agent. Unknown codes count against a per-IP failure budget (`PAIRING_LOCKED` when exhausted); invalid →
`PAIRING_CODE_INVALID`, expired → `PAIRING_CODE_EXPIRED`. An owner created this way has no usable password.

**Connection code** (what the PC window shows; client-side only, the server never sees it): 15 symbols of the pairing
alphabet `ABCDEFGHJKMNPQRSTUVWXYZ23456789`, shown as `XXXXX-XXXXX-XXXXX`. Symbols 1–7 = the PC's IPv4 address as a
big-endian unsigned 32-bit number in base 31 (most significant digit first, zero-padded); symbols 8–15 = the code
above. The server is `http://<ipv4>:18080`. Clients accept the code with or without dashes/spaces, case-insensitive.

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

Telemetry history (0.5.0, 2026-12-05, additive): the server stores one `telemetry.sample` per device every 5 min at
most (the first sample received once the previous stored one is ≥ 5 min old), whether or not anyone is watching; the
agent already samples every 60 s when idle. Both endpoints need owner + `MONITOR` (else `403 PERMISSION_DENIED`).
`latest` returns the newest stored `TelemetrySample` (`404` when none). `history`: `hours` 1..168 (default 24, else
`400`), oldest first, at most 2016 points. `TelemetrySummary = {capturedAt, cpuUsagePercent?, cpuTemperatureC?,
memoryUsagePercent?, gpuUsagePercent?, minDiskFreePercent?}` (a value the sample did not have stays `null`).
Retention: snapshots older than `pclink.retention.telemetry` (default 7 days) are deleted every hour.

`DeviceDto = {id, name, hostname, osVersion, manufacturer, model, agentVersion, fingerprint, online, lastSeenAt, pairedAt, permissions: [Permission], unattendedAccess, macAddresses: [string], tailscaleIp?, paused}`
(`paused`, added 0.5.0: the person at the PC paused remote access from the tray; always `false` while offline.)
`Permission = MONITOR | REMOTE_CONTROL | FILES | CLIPBOARD | PROCESSES | POWER | MEDIA | SCREENSHOT | GAMEPAD`

### Sessions 🔒
| `POST /sessions` | `{deviceId, kind: DESKTOP|GAME|FILES, connectionMethod: WEBRTC|TAILSCALE|RELAY, monitorIndex?}` → `201 RemoteSessionDto` (state `REQUESTED`) |
| `GET /sessions?active=true` | → `[RemoteSessionDto]` |
| `DELETE /sessions/{id}` | → `204` (ends it, both peers notified) |
| `GET /turn/credentials` | → `{iceServers: [{urls: [..], username?, credential?}], ttlSeconds}` |

`RemoteSessionDto = {id, deviceId, kind, connectionMethod, state: REQUESTED|ACCEPTED|ACTIVE|ENDED|REJECTED|FAILED, createdAt, endedAt?, endReason?}`

Live screen view (0.6.0, additive). The first `DESKTOP` sessions (view-only in 0.6.0, mouse and keyboard since 0.7.0) use
`connectionMethod: RELAY`: JPEG frames go PC → personal server → phone over HTTPS, the same path as screenshots
(the server runs on the PC, so this works on the LAN and over Tailscale). Since 0.9.0 the same session can carry H.264
video instead of JPEG frames (see Video below). `WEBRTC`/`TAILSCALE` still answer `400 VALIDATION_FAILED`. Sessions live in server memory only (not stored).
* `POST /sessions` body for this mode: `{deviceId, kind: "DESKTOP", connectionMethod: "RELAY", monitorIndex?: 0..15, video?: ["H264"]}`
  (`video` since 0.9.0: the codecs the phone can play, best first); `audio?: ["PCM16"]` since 0.9.1.
  Owner only; needs `REMOTE_CONTROL`; the PC must be online (`409 DEVICE_OFFLINE`) and not paused
  (`409 DEVICE_PAUSED`). A new session for the same PC ends the previous one (`REPLACED`). Audited
  (`REMOTE_SESSION_REQUESTED` / `REMOTE_SESSION_ENDED`). The server sends `session.request` to the PC with
  `{sessionId, userId, kind, connectionMethod, monitorIndex, permissions, iceServers: [], video?}` (`video` copied from the request).
  An older PC ignores `video` and sends JPEG frames.
* The PC re-checks its own copy of the permissions and its pause state, then answers `session.accept` `{sessionId, video?}` (`video`: the codec it will
  send, since 0.9.0; absent = JPEG frames) (state `ACCEPTED`) or `session.reject` `{sessionId, reason}` (state `REJECTED`). While a session is open the PC shows a
  visible notice and a tray item to stop it.
* Frames: `PUT /agent/sessions/{id}/frame?width=&height=` (device token, `Content-Type: image/jpeg`, ≤ 2 MiB) → `204`
  once the phone has fetched the *previous* frame (since 0.8.0; before, this one) or after 3 s. Back-pressure with one
  frame in flight: the PC captures the next frame while the phone downloads this one; only the newest frame is kept,
  so a slow phone skips frames instead of falling behind. The PC skips frames identical to the last one. The first
  frame moves the session to `ACTIVE`. `410 SESSION_ENDED` when the session is over (the PC stops), `404` when it is
  not this PC's, `413` when too large.
* The phone: `GET /sessions/{id}/frame?after={seq}` (owner) waits up to 8 s for a frame newer than `seq` →
  `200 image/jpeg` with headers `X-Frame-Seq`, `X-Frame-Width`, `X-Frame-Height`; `204` when none arrived;
  `410 SESSION_ENDED` (message = end reason) once ended or rejected; `404` when unknown. Only the newest frame is kept.
* Ends with `DELETE /sessions/{id}` (`USER_ENDED`), `session.end` from the PC (`PC_ENDED`), the PC going offline
  (`DEVICE_OFFLINE`), pausing (`DEVICE_PAUSED`), losing `REMOTE_CONTROL` (`PERMISSION_REVOKED`), no accept within
  20 s (`TIMEOUT`) or no phone poll for 20 s (`VIEWER_GONE`). The PC gets `session.ended` `{sessionId, reason}`.
* Quality (0.8.0, additive): the phone may send `session.quality` `{sessionId, quality: AUTO|SHARP|FAST}` on the
  WebSocket, relayed to the PC like `session.input` (same owner, state and rate rules). `AUTO` (default) adapts size
  and JPEG quality (800–1920 px) to how long each frame takes; `SHARP` = 1920 px, higher quality; `FAST` = 960 px,
  lower quality, more frames. The PC caps frames at ~30 per second (0.8.1; it captures with DXGI Desktop
  Duplication when it can, GDI otherwise).
* Video (0.9.0, additive): when the phone asked for `video: ["H264"]` and the PC answered `session.accept` with
  `video: "H264"`, the session carries H.264 instead of JPEG frames (the PC encodes on its GPU: Intel Quick Sync,
  NVIDIA NVENC or AMD AMF through Media Foundation; up to 60 fps). Same session rules, same input and quality messages.
  * The PC: `PUT /agent/sessions/{id}/video?key=true|false&width=&height=` (device token,
    `Content-Type: application/octet-stream`, ≤ 2 MiB) with one H.264 access unit in Annex B form (start codes; key
    units carry SPS and PPS) → `204` once the phone has fetched all but the last 8 units, or after 3 s (back-pressure:
    a slow phone makes the PC encode fewer frames instead of queueing them). The server numbers units 1, 2, 3… and keeps
    only the units since the newest key unit. `400` when the body does not start with a start code, `410`, `404`,
    `413` as for frames. The first unit moves the session to `ACTIVE`.
  * The phone: `GET /sessions/{id}/video?after={seq}` (owner) waits up to 8 s for units newer than `seq` →
    `200 application/octet-stream`, header `X-Video-Seq` = the last unit included, body = records
    `[length u32][seq u32][flags u8][width u16][height u16][access unit]` (big-endian; `length` counts everything after
    itself; flags bit 0 = key unit), at most 4 MiB per answer. When `seq` is older than the kept units (or 0) the answer
    starts at the newest key unit, so the phone can always decode it; a phone that loses its decoder asks again with
    `after=0`. `204` when nothing arrived; `409 VIDEO_UNAVAILABLE` when the session sends JPEG frames (the PC answered
    without `video`, or switched to JPEG because its encoder failed — the phone then polls `/frame`); `410`/`404` as for
    frames. Before the PC accepts, the call waits.
  * Quality for video: `AUTO` (default) 60 fps up to 1920 px, 10 Mbps, stepping down to 1600 / 1280 px when the phone
    cannot keep up; `SHARP` 1920 px, 16 Mbps; `FAST` 1280 px, 5 Mbps. A size change starts with a key unit.
    1.0.1: the rate is steady. While the screen is still the PC encodes the last picture again (small units), so the phone
    receives about 60 units a second all the time. The Mbps above are ceilings: the encoder spends less when the
    picture needs less. Nothing changes in the messages.
* Audio (0.9.1, additive): the phone may add `audio: ["PCM16"]` to `POST /sessions`; the PC answers `session.accept`
  with `audio: "PCM16"` when it can capture its sound output (WASAPI loopback of the default playback device), and
  `session.accepted` carries it to the phone. Format: signed 16-bit little-endian PCM, interleaved, at the device's
  rate (44100 or 48000 Hz typically), 1 or 2 channels (more are mixed down to 2). About 1.5 Mbit/s at 48 kHz stereo.
  The PC sends nothing while nothing plays. The person at the PC is told the phone can hear the sound.
  * The PC: `PUT /agent/sessions/{id}/audio?rate=&channels=` (device token, `application/octet-stream`, ≤ 256 KiB,
    a whole number of frames) → `204` at once (audio never waits for the phone). The server numbers chunks and keeps
    the last ~1 s. `400` when `rate` is not 8000..192000, `channels` not 1..2 or the length does not fit;
    `409 AUDIO_UNAVAILABLE` when the session has no audio; `410`/`404` as for frames.
  * The phone: `GET /sessions/{id}/audio?after={seq}` (owner) waits up to 8 s for newer chunks → `200
    application/octet-stream`, header `X-Audio-Seq` = the last chunk included, body = records
    `[length u32][seq u32][rate u32][channels u8][pcm]` (big-endian header, `length` counts everything after itself).
    A phone that is behind (or asks with `after=0`) gets only the newest ~250 ms, so sound stays close to the picture.
    `204` when nothing arrived; `409 AUDIO_UNAVAILABLE` when the session has no audio; `410`/`404` as for frames.
* Stream (0.9.6, additive): instead of polling `/video` and `/audio`, the phone may hold one long response that the
  server writes to as units and sound arrive — no request per unit, so a slow link (Tailscale, mobile data) adds about
  half a round trip instead of a whole one, and the picture paces evenly. Polling stays for older phones.
  * `GET /sessions/{id}/stream` (owner) → `200 application/octet-stream` that stays open; `404` when unknown, `410`
    when ended (before anything is written). Body: records `[length u32][type u8][payload]` (big-endian; `length` counts
    `type` and `payload`):
    * `5` hello, once the PC accepted: UTF-8 `"<video>,<audio>"` (e.g. `H264,AAC`; an empty part = JPEG frames / no sound —
      the phone then polls `/frame`).
    * `1` video: `[seq u32][flags u8][width u16][height u16][access unit]` (as one polled record without its length).
      The first one starts at the newest key unit; a phone that falls behind skips to the newest key unit.
    * `2` audio: `[seq u32][codec u8: 0 = PCM16, 1 = AAC][rate u32][channels u8][data]`; the first ~250 ms only, then
      everything that follows.
    * `3` keepalive, after 2 s without anything else (a phone that reads nothing for ~8 s reconnects).
    * `4` end: UTF-8 reason (`USER_ENDED`, `PC_ENDED`, …); the response then closes.
  * The stream counts as the phone being there (no `VIEWER_GONE` while it is open) and gives the PC the same
    back-pressure as polling (units written to the connection count as fetched).
* AAC audio (0.9.6, additive): the phone may offer `audio: ["AAC", "PCM16"]` (best first); `session.request` carries
  the list (unknown codecs dropped) and the PC answers `audio: "AAC"` when Windows has its AAC encoder (Media
  Foundation; 44.1 or 48 kHz — higher rates are halved first —, 1 or 2 channels, ~128 kbit/s). The PC uploads
  `PUT /agent/sessions/{id}/audio?rate=&channels=&codec=AAC` with whole ADTS frames (`400` otherwise; `409` when the
  session agreed on the other codec). AAC is sent on the stream only: `GET /audio` stays PCM16 (`409` for an AAC session).
* Control (0.7.0, additive): while a RELAY session is `ACCEPTED`/`ACTIVE`, its phone may send `session.input` on the
  WebSocket: `{sessionId, t, ...}` with the data-channel input fields of §3, restricted to: `mouse.move {x, y}`
  (normalized 0..1 on the session's monitor), `mouse.button {button: left|right|middle, down}`,
  `mouse.click {x, y, button, double?}`, `mouse.wheel {dy}` (−1200..1200, 120 = notch, positive scrolls up), `key {key, mods?}` with `key`
  one of `ENTER, BACKSPACE, TAB, ESCAPE, DELETE, SPACE, LEFT, RIGHT, UP, DOWN, HOME, END, PAGE_UP, PAGE_DOWN, WIN,
  F1..F12, A..Z, 0..9` and `mods` ⊆ `CTRL, SHIFT, ALT`, and `text {text}` (≤ 256 chars, typed as Unicode). The server
  relays it to the PC only from the session's own user (else `FORBIDDEN` / `SESSION_ENDED`), at most 60 per second
  per session (extra ones are dropped). The PC re-checks that this session is the one it is showing, maps the
  coordinates onto that monitor and injects with `SendInput` only — it cannot reach the secure desktop (UAC, lock
  screen, Ctrl+Alt+Del). Its start notice says the phone can also use the mouse and keyboard.

### Phone screen on the PC 🔒 (0.11.0, additive)
The reverse of the live view: the phone shows its own screen on one of its PCs, view only (the PC never controls the
phone). Memory only on the server: sessions and frames are never stored. One session per PC; a new one replaces it.
* `POST /api/v1/devices/{id}/phone-screen {phoneName}` (owner; `phoneName` 1..64 printable chars, shown on the PC)
  → `201 {sessionId}`. `DEVICE_OFFLINE` / `DEVICE_PAUSED` when the PC is offline or paused. The server sends the PC
  `phone.screen.started {sessionId, phoneName}` over WebSocket.
* `PUT /api/v1/devices/{id}/phone-screen/{sessionId}/frame?width=&height=` (owner, `image/jpeg`, ≤ 1 MiB, 1..4096 px)
  → `204`, returned once the PC took the previous frame or after 2 s (one frame in flight). `SESSION_ENDED`
  (message = reason) once it ended.
* `DELETE /api/v1/devices/{id}/phone-screen/{sessionId}` (owner) → `204`; the PC gets `phone.screen.ended
  {sessionId, reason: PHONE_ENDED}`.
* `GET /api/v1/agent/phone-screen/{sessionId}/frame?after=N` (device token, its own session) waits up to 8 s for a
  frame newer than `N` → `200 image/jpeg` with `X-Frame-Seq`, `X-Frame-Width`, `X-Frame-Height`, or `204`.
* `DELETE /api/v1/agent/phone-screen/{sessionId}` (device token) → `204`: the person stopped it on the PC. The phone's
  next upload gets `SESSION_ENDED` `PC_ENDED`, and the user gets `phone.screen.ended {sessionId, reason}`.
* The server ends a session when the PC goes offline or pauses (`DEVICE_OFFLINE` / `DEVICE_PAUSED`), when no frame
  came for 15 s (`PHONE_GONE`) or the PC stopped fetching for 20 s (`VIEWER_GONE`); both sides get
  `phone.screen.ended`. Audited as `REMOTE_SESSION_REQUESTED` / `REMOTE_SESSION_ENDED` with `kind: PHONE_SCREEN`.
* The phone captures only after Android's own screen-capture consent, inside a foreground service whose notification
  stays visible with a Stop action. The PC shows the picture only in its PC Link page ("Celular" tab), never hidden.

### Commands 🔒
| `POST /devices/{id}/commands` | `{type: CommandType, params: {}, nonce (16–64 chars, unique per user)}` → `202 CommandDto` |
| `GET /devices/{id}/commands/{commandId}` | → `CommandDto` |
| `POST /devices/{id}/commands/{commandId}/cancel` | → `CommandDto` |

`CommandDto = {id, deviceId, type, params, status: PENDING|RECEIVED|RUNNING|SUCCEEDED|FAILED|EXPIRED|CANCELLED, result?, error?, createdAt, expiresAt, completedAt?}`

Rules (2026-12-05): a command is never queued: an offline PC answers `409 DEVICE_OFFLINE`; a PC whose remote access is
paused answers `409 DEVICE_PAUSED` (0.5.0; the agent also refuses with error `DEVICE_PAUSED`). Missing permission →
`403 PERMISSION_DENIED`; reused nonce → `409 REPLAY_DETECTED`; unknown params or out-of-range values → `400`. Types not
implemented by the server yet answer `400 VALIDATION_FAILED` (`type`); implemented today: `POWER_SHUTDOWN`,
`POWER_RESTART`, `POWER_SLEEP`, `POWER_LOCK` (0.3.0) and, since 0.4.0, `PROCESS_LIST`, `PROCESS_KILL`, `MEDIA_KEY`,
`MEDIA_SET_VOLUME`, `MEDIA_INFO`, `SCREENSHOT`, `MONITOR_LIST`, since 0.9.4 `CLIPBOARD_SET`, `CLIPBOARD_GET`, since 0.9.5 `FILE_LIST`, `FILE_READ`, `FILE_WRITE`. Cancel only moves `PENDING`/`RECEIVED` to `CANCELLED` (`409` while
`RUNNING`; a finished command is returned unchanged). `PENDING`/`RECEIVED` past `expiresAt` become `EXPIRED` and the
app gets `command.update`.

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
| `CLIPBOARD_SET` | CLIPBOARD | `{text}` (1..10000 characters) — stored as `{length}` only; or `{imageFile}` (0.10.1, also needs FILES) | `{}` |
| `CLIPBOARD_GET` | CLIPBOARD | `{}` or `{image: true}` (0.10.1, also needs FILES) | `{length, truncated, imageFile?}` (`length: 0` = the PC has no text copied); the text itself goes through the clipboard text path |
| `FILE_LIST` | FILES | `{root, path}` | `{entries: [{name, dir, size?, modified}], truncated}` |
| `FILE_READ` | FILES | `{root, path, offset, length: 1..4194304}` | `{size, length, modified, eof, sha256?}`; the bytes go through the file path |
| `FILE_WRITE` | FILES | `{uploadId, name, offset, chunkId, last, sha256?, dir?}` — stored without `chunkId`, plus `length` | `{written, savedAs?}` |

Screenshot image path (2026-12-05, additive; replaces the "chunked into the command result" note): the image never
travels over the WebSocket (64 KiB limit) and is never written to the database.
1. The agent captures the monitor (JPEG, longest side ≤ 1920 px) and shows a visible Windows notification
   ("a screenshot was sent to your phone").
2. It uploads the bytes: `PUT /agent/commands/{commandId}/screenshot` (device token, `Content-Type: image/jpeg`,
   ≤ 4 MiB) → `204`. Only for a `SCREENSHOT` command that this device executes and that has not finished; else
   `404` / `409` / `413`.
3. It reports `command.update` `SUCCEEDED` with `result: {mime: "image/jpeg", width, height}` (no `dataBase64`).
4. The app downloads it once: `GET /devices/{id}/commands/{commandId}/screenshot` (owner) → `200 image/jpeg`.
   The server keeps it in memory only, deletes it on that download or after 2 min (`404` afterwards).

Clipboard (2026-12-06, additive, 0.9.4): text only. The backend never stores clipboard text (SECURITY.md: data
minimization): `CLIPBOARD_SET` keeps `{length}` as the command's params and hands the text to the PC only in
`command.execute`; `CLIPBOARD_GET` text travels like a screenshot and is held in memory only.
1. `CLIPBOARD_SET`: the PC puts the text on its clipboard and shows a Windows notice ("your phone copied text to this
   PC"). Error `CLIPBOARD_UNAVAILABLE` when another app holds the clipboard.
2. `CLIPBOARD_GET`: the PC reads the clipboard's text (at most 262144 characters; `truncated: true` when cut), shows a
   Windows notice ("your phone read this PC's clipboard"), uploads it — `PUT /agent/commands/{commandId}/clipboard`
   (device token, `Content-Type: text/plain; charset=utf-8`, ≤ 1 MiB) → `204` (same `404` / `409` / `413` rules as the
   screenshot) — and reports `SUCCEEDED` with `{length, truncated}`. No text on the clipboard: no upload, `length: 0`.
3. The app takes it once: `GET /devices/{id}/commands/{commandId}/clipboard` (owner) → `200 text/plain;
   charset=utf-8`; deleted on that download or after 2 min (`404` afterwards).

Files (2026-12-06, additive, 0.9.5): file transfer in chunks of at most 4 MiB through the command pipeline, ahead of
the WebRTC files channel (§3), so it works wherever commands work. The backend never writes file bytes to the database
or to disk (SECURITY.md): each chunk is held in memory, handed over once, and dropped after 2 min.
* `root` is one of `DESKTOP | DOCUMENTS | DOWNLOADS | PICTURES | MUSIC | VIDEOS` (the signed-in user's folders);
  `path` is relative to it (`""` = the root itself), at most 1024 characters, `/` or `` separated, without `..`, `:`,
  a leading separator or control characters. The agent also canonicalizes the path, refuses anything that leaves the
  root or crosses a reparse point (link / junction), and skips hidden and system entries.
* `FILE_LIST`: folders first, then files, by name; at most what fits a 56 KiB result (`truncated: true` beyond).
  `modified` is ISO-8601 UTC; `size` is null for folders. Errors `NOT_FOUND`, `ACCESS_DENIED`.
* `FILE_READ`: the agent reads `length` bytes at `offset` (fewer at the end of the file), uploads them —
  `PUT /agent/commands/{commandId}/file` (device token, `application/octet-stream`, ≤ 4 MiB) → `204` (same
  `404` / `409` / `413` rules as the screenshot) — and reports `{size, length, modified, eof}` (`length: 0`, e.g. an empty file: no upload). The app takes the chunk
  once: `GET /devices/{id}/commands/{commandId}/file` (owner) → `200 application/octet-stream`. The app stops and
  reports "the file changed" when `size` or `modified` differ from the first chunk. The PC shows a notice when a
  download starts (`offset: 0`).
* `FILE_WRITE` (phone → PC): the app first hands the chunk to the server —
  `PUT /devices/{id}/file-chunks/{chunkId}` (owner, FILES permission, PC online, `chunkId` a UUID the app makes,
  `application/octet-stream`, 1 byte..4 MiB) → `204` — then creates the command with that `chunkId`; the server moves
  the chunk to the command (unknown or taken `chunkId` → `400`) and stores its `length` instead of the id. The agent
  takes it with `GET /agent/commands/{commandId}/file` and appends it to `Downloads\PC Link\<name>.pclink-part`;
  `offset` must equal what was written so far for that `uploadId` (`offset: 0` starts over), else `OFFSET_MISMATCH`.
  On `last: true` the part becomes `Downloads\PC Link\<name>` — never overwriting: `name (2).ext`, … — and the result
  carries `savedAs`. `name` is 1..200 characters without ` / : * ? " < > |` or control characters and is not a
  reserved device name. Not enough free space → `DISK_FULL`. The PC shows a notice when a file starts arriving and when
  it is saved. An agent restart forgets unfinished uploads (`OFFSET_MISMATCH`; the app starts over).
* Checks and resume (0.10.0, additive): `FILE_READ` results carry `sha256`, the lowercase hex SHA-256 of that chunk's
  bytes (absent from older agents); the app compares it with what it downloaded. `FILE_WRITE` takes an optional
  `sha256` (64 lowercase hex characters) of the chunk; the agent compares it before writing and fails with
  `CHECKSUM_MISMATCH` (nothing written). A repeated chunk — same `uploadId`, the last `offset` written, same `sha256`
  — is answered with the current `{written, savedAs?}` without writing it again, so a retry after a lost answer is
  safe (also for `last`, for 10 min). The app retries a failed chunk (no network, timeout, PC offline, checksum) up to
  3 times, 2 / 4 / 8 s apart, from the same offset. Several files picked at once are sent one after another.
* Folders and clipboard images (0.10.1, additive):
  * `FILE_WRITE` takes an optional `dir`: a folder inside `Downloads\PC Link`, `/` separated, at most 8 names of the
    same form as `name`, at most 400 characters. The agent creates the folders (never through a link or junction) and
    saves the file there, still never overwriting; `savedAs` stays the file name. The app sends a folder from the phone
    as one file after another, each with its relative folder in `dir`.
  * Downloading a folder needs no new message: the app walks it with `FILE_LIST` (at most 8 levels and 1000 files)
    and reads each file with `FILE_READ` into a folder the person picked on the phone.
  * `CLIPBOARD_SET {imageFile}` (exactly one of `text` and `imageFile`): `imageFile` is the name of a file the app has
    just sent to `Downloads\PC Link` (`savedAs`, no folders), ending in `.png`, `.jpg`, `.jpeg`, `.bmp` or `.gif`, at
    most 20 MiB. The PC puts that picture on its clipboard and shows a notice. Errors `NOT_FOUND`, `NOT_AN_IMAGE`.
    The server stores the params as they are (a file name, no picture bytes).
  * `CLIPBOARD_GET {image: true}`: when the clipboard holds a picture, the PC saves it as PNG in `Downloads\PC Link`
    (`clipboard-yyyyMMdd-HHmmss.png`, never overwriting, at most 7680 × 7680 pixels) and the result carries
    `imageFile`; the app then reads `PC Link/<imageFile>` in `DOWNLOADS` with `FILE_READ`. Text on the clipboard is
    sent as before. Both image variants need FILES as well as CLIPBOARD (checked by the server and the PC).
  * Chunks of 4 MiB (the most the protocol allows) instead of 2 MiB, so a file needs half the round trips.

### Notifications & preferences
 🔒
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
  (screenshots use their own REST path, see Commands → Screenshot image path).

| type | direction | payload |
|---|---|---|
| `hello` | server → client | `{protocolVersion:1, principal: "user"|"device", serverTime}` |
| `error` | server → client | `{code, message, refId?}` |
| `device.status` | server → user | `{deviceId, online, lastSeenAt, paused, locked}` (`paused` added 0.5.0, `locked` added 0.9.9) |
| `device.state` | device → server | `{paused: bool, locked?: bool, addresses?: [string], tailscale?: {state, ip?, account?, tailnet?}}` — 0.9.9 (additive): `locked` = the Windows session shows the lock screen; `addresses` = the PC's LAN IPv4 addresses (≤ 8), `tailscale.state` = `RUNNING` \| `STOPPED` \| `NEEDS_LOGIN` \| `NOT_INSTALLED` with the PC's Tailscale IPv4 when running. `account` and `tailnet` are no longer sent (0.9.11 agents) and the server always drops them (shown as `null`): personal data the phone does not need. The agent sends it again whenever one of these changes; the server keeps all of it for the live connection only, shows it in `DeviceDto` (`locked`, `addresses`, `tailscale`, and `tailscaleIp` from it) and sends `device.status` when `paused` or `locked` changes. The phone uses `addresses` and `tailscale.ip` to find the PC again after changing networks. Sent after every connect and whenever the person at the PC pauses or resumes remote access from the tray. The server keeps it for the live connection only (a new connection starts unpaused until the agent says otherwise), audits each change and sends `device.status` to the owner. While paused, commands answer `409 DEVICE_PAUSED`; telemetry (monitoring) keeps working. Added 0.5.0, additive |
| `device.revoked` | server → device | `{}` (agent wipes credential, returns to pairing) |
| `device.permissions` | server → device | `{userId, permissions, unattendedAccess}` — also sent on every device connect (owner's snapshot; the agent denies commands for a user it has no snapshot for). Added 2026-12-05, additive |
| `device.linkCodeUsed` | server → device | `{}` — a phone just used this PC's link code (agent asks for a new one and shows it). Added 2026-12-04, additive |
| `telemetry.subscribe` / `telemetry.unsubscribe` | user → server | `{deviceId}` (requires owner + `MONITOR`; else `error` `PERMISSION_DENIED`) |
| `telemetry.subscribe` / `telemetry.unsubscribe` | server → device | `{deviceId}` — sent when the first subscriber joins / the last one leaves (and on device connect if subscribers exist); the agent switches between the 2 s and 60 s sampling intervals |
| `telemetry.sample` | device → server → subscribed users | `TelemetrySample` (the server overwrites `deviceId` with the authenticated device) |
| `session.request` | server → device | `{sessionId, userId, kind, connectionMethod, permissions, iceServers, monitorIndex?, video?, audio?}` (`monitorIndex` for RELAY live view, 0.6.0; `video` 0.9.0; `audio` 0.9.1) |
| `session.accept` / `session.reject` | device → server | `{sessionId, reason?, video?, audio?}` (`video` on accept, 0.9.0; `audio` 0.9.1) |
| `session.accepted` | server → user | `{sessionId, iceServers}` |
| `session.rejected` / `session.ended` | server → both | `{sessionId, reason}` |
| `session.end` | either → server | `{sessionId, reason}` |
| `session.input` | user → server → device | `{sessionId, t, ...}` — mouse / keyboard for a RELAY session (0.7.0, see Sessions → Live screen view → Control) |
| `session.quality` | user → server → device | `{sessionId, quality: AUTO|SHARP|FAST}` (0.8.0, RELAY live screen) |
| `phone.screen.started` | server → device | `{sessionId, phoneName}` — the owner's phone started showing its screen on this PC (0.11.0, see Sessions → Phone screen on the PC) |
| `phone.screen.ended` | server → device, server → user | `{sessionId, reason}` (0.11.0) |
| `signal.offer` / `signal.answer` | peer → server → peer | `{sessionId, sdp}` |
| `signal.ice` | peer → server → peer | `{sessionId, candidate, sdpMid, sdpMLineIndex}` |
| `command.execute` | server → device | `CommandDto` plus `userId` (the issuing user, added 2026-12-05) |
| `command.update` | device → server, server → user | `{commandId, status, result?, error?}` |
| `security.event` | server → user | `{event: NEW_LOGIN|SESSION_REVOKED|DEVICE_PAIRED|DEVICE_REMOVED, at}` |

Signaling relay rule: the server only forwards `signal.*` when the sender is one of the two parties
(`session.user_id` or `session.device_id`) of a session in state `ACCEPTED|ACTIVE`.

### TelemetrySample
```json
{
  "deviceId":"uuid","ts":"...",
  "cpu":{"name":"Intel Core i5-1135G7","vendor":"GenuineIntel","cores":4,"threads":8,"clockMhz":2400,"usagePercent":12.5,"perCore":[10.1,14.2],"temperatureC":64.1,"temperatureSource":"ACPI"|"SENSOR"|null},
  "gpus":[{"name":"Intel Iris Xe","vendor":"Intel","kind":"INTEGRATED","usagePercent":3.0,"dedicatedMemoryBytes":134217728,"sharedMemoryBytes":8589934592,"dedicatedUsedBytes":null,"temperatureC":null,"clockMhz":null}],
  "memory":{"totalBytes":17179869184,"usedBytes":9000000000,"availableBytes":8179869184,"usagePercent":52.4,"speedMhz":3200,"modules":[{"capacityBytes":8589934592,"speedMhz":3200,"manufacturer":"Samsung"}]},
  "disks":[{"name":"C:","label":"Windows","mediaType":"SSD","totalBytes":512000000000,"freeBytes":200000000000,"readBytesPerSec":1024,"writeBytesPerSec":2048,"temperatureC":null,"health":"OK"|"WARNING"|"UNKNOWN"}],
  "network":[{"name":"Wi-Fi","ipv4":["192.168.0.10"],"up":true,"linkSpeedMbps":866,"rxBytesPerSec":1200,"txBytesPerSec":300}],
  "system":{"hostname":"DESKTOP-1","osVersion":"Windows 11 Pro 24H2 (26100)","uptimeSeconds":3600,"manufacturer":"Dell","model":"Inspiron","motherboard":"...","bios":"...","battery":{"present":true,"chargePercent":80,"charging":true}|null}
}
```
Any value the hardware does not expose is `null` — clients render "Unavailable"/"Indisponível". **Never
fabricate values.**
`cpu.temperatureSource` (0.7.1, additive): `SENSOR` = the CPU die sensor (needs an elevated agent); `ACPI` = the
motherboard ACPI thermal zone, readable without elevation (a real live reading near the CPU, not the die itself; clients
label it). NVIDIA GPU temperature and clock come from NVML without elevation. Integrated GPUs share the CPU die and have
no sensor of their own: their `temperatureC` stays `null`.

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
