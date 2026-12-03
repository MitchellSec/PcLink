---
name: pclink-webrtc
description: WebRTC rules for PC Link (signaling, ICE/STUN/TURN with coturn, Tailscale mode, data channels, stats, reconnection). Use when touching peer connections on Android or Windows or the signaling relay.
---
# WebRTC
- Signaling only through backend WS (`signal.offer/answer/ice`), relayed only between session parties.
- ICE servers from `GET /turn/credentials` (coturn `use-auth-secret`, username `expiry:userId`, HMAC-SHA1 credential, 1 h TTL).
- Tailscale mode: filter candidates to 100.64.0.0/10 and fd7a:115c:a1e0::/48; no TURN.
- DTLS-SRTP is mandatory (WebRTC default); never disable encryption.
- Data channels: `control` (ordered), `files` (ordered), `gamepad` (unordered, maxRetransmits 0).
- Reconnect: on ICE `disconnected` wait 5 s then ICE restart; on `failed` renegotiate; after 3 failures end session with reason.
- Stats every 1 s: fps, bitrate, RTT, packet loss, jitter, selected candidate type (host/srflx/relay).
## Validation
Tests: direct LAN, TURN-forced (`iceTransportPolicy=relay`), Tailscale; recorded in PROGRESS.md with measured numbers.
