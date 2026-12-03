# Privacy Policy / Política de Privacidade

_Last updated / Atualizado em: 2026-12-03_

PC Link is open-source software. Whoever runs the backend server (often you, self-hosting) is the data
controller for that server. This policy describes what the software itself collects.

## What the backend stores
| Data | Why | Retention |
|---|---|---|
| E-mail, display name, password hash (Argon2id), language | Account | Until you delete the account |
| Sessions (device name, platform, timestamps), hashed refresh tokens | Sign-in & revocation | Until revoked/expired |
| Paired PCs: name, hostname, OS version, manufacturer/model, public key, MAC addresses, permissions | Device management, Wake-on-LAN | Until the PC is removed |
| Telemetry snapshots (CPU/GPU/RAM/disk/network usage, temperatures) | History charts & alerts | 7 days |
| Remote session and command metadata (type, time, result status) | History & audit | 90 days |
| Audit log (security events, IP address) | Security | 90 days |
| FCM push token (only if notifications enabled) | Notifications | Until disabled/logout |

## What is **never** stored on the server
Screen images or video, audio, files you transfer, clipboard contents, keystrokes, screenshots (they are
relayed to your phone and discarded), passwords of your PC.

Remote sessions are end-to-end encrypted (WebRTC DTLS-SRTP) directly between your phone and PC, or through
a TURN relay that cannot decrypt them, or inside your own Tailscale network.

## Third parties
* **Firebase Cloud Messaging** (Google) — only if notifications are configured; notification text is generic.
* **GitHub** — update checks call the public GitHub Releases API.
* **Tailscale** — only if you choose it; governed by Tailscale's own policy.
No analytics, ads or tracking SDKs are included.

## Your rights
You can view devices and sessions in the app, revoke them, remove PCs, and delete your account (removes all
associated rows by cascade). Self-hosters can also delete data directly from the database.

Contact: open a GitHub issue (non-sensitive) or a private security advisory.

---
**Resumo em português:** o servidor guarda apenas conta, sessões, computadores pareados, permissões,
telemetria (7 dias) e auditoria (90 dias). Nunca guarda imagens da tela, vídeo, áudio, arquivos,
área de transferência, teclas digitadas ou capturas de tela. As sessões remotas são criptografadas de ponta
a ponta. Não há anúncios nem rastreamento. Você pode revogar sessões, remover computadores e excluir a conta.
