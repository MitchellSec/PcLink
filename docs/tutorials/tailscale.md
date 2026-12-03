# Connecting through Tailscale / Conexão via Tailscale

PC Link never embeds Tailscale credentials. You install Tailscale and sign in yourself; PC Link only uses
the private network that already exists.

## Setup
1. Windows: install Tailscale from https://tailscale.com/download, sign in, confirm the PC shows a `100.x.y.z` address.
2. Android: install Tailscale from Google Play, sign in **with the same account (tailnet)**, enable the VPN.
3. Both devices appear in the Tailscale admin console. Optional: enable MagicDNS.
4. In PC Link (Android) → Settings → Connection method → **Tailscale**.

## How it works
Signaling (session request, SDP offer/answer) still goes through your PC Link backend. During ICE, both
peers keep only candidates in `100.64.0.0/10` and `fd7a:115c:a1e0::/48`, so the WebRTC media and data
flow inside the WireGuard tunnel; no TURN server is used and no port is opened to the internet.

The backend itself may also live on the tailnet (e.g. on a Raspberry Pi), giving a fully private setup.

## Troubleshooting
* "Tailscale route unavailable": the PC has no Tailscale address — check that Tailscale is running and
  logged in on Windows (`tailscale status`).
* Works on Wi-Fi but not mobile data: check that the Tailscale VPN is enabled on Android and not paused by
  battery optimization.
* Tailscale ACLs: allow UDP between your phone and PC (default ACL allows everything within a personal tailnet).
