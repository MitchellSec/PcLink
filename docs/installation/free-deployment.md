# Free deployment guide / Guia de implantação gratuita

> Free tiers change. Numbers below were checked on **2026-12-03**; verify before relying on them.
> PC Link never requires a paid service. If a free option disappears, use another from this page.

## What needs to run where
| Piece | Needs | Free options |
|---|---|---|
| Backend (REST + **persistent WebSocket**) | always-on process, ~512 MB RAM | Oracle Cloud Always Free VM · your own always-on PC / Raspberry Pi / NAS (via Tailscale or a tunnel) |
| PostgreSQL | small DB (< 1 GB) | same VM (Docker) · Neon Free (1 GB/project, 100 CU-h/month, scales to zero after 5 min idle) · Supabase Free (see supabase.md; use the dedicated `pclink` schema) |
| TURN (coturn) | public IP + UDP ports | same Oracle VM · skip it entirely when using Tailscale |
| Website | static hosting | Vercel Hobby (personal, non-commercial) |
| Push notifications | FCM | Firebase Cloud Messaging (no cost) |
| CI/CD + releases | builds | GitHub Actions (free for public repos) + GitHub Releases |

**Do not** use serverless platforms (Vercel functions, etc.) for the backend: the WebSocket must stay open
for every online PC. Platforms that sleep idle services break presence and signaling.

## Option 1 — Oracle Cloud Always Free VM (recommended for internet access without Tailscale)
As of late 2026, the Ampere A1 Always Free allowance was reported reduced to **~2 OCPU / 12 GB RAM**
(1,500 OCPU-h + 9,000 GB-h per month); the 2 AMD micro VMs remain. Instances over the allowance can be
disabled. Check https://docs.oracle.com/iaas/Content/FreeTier/resourceref.htm.

1. Create an Ubuntu 24.04 ARM VM (1 OCPU / 6 GB is plenty). Open ingress TCP 80, 443, 3478, 5349 and UDP 3478,
   49160-49260 in the VCN security list **and** `iptables`/`ufw` on the VM.
2. Install Docker Engine + Compose plugin.
3. `git clone` the repo, `cd infrastructure/docker`, `cp .env.example .env`, fill secrets
   (`openssl rand -base64 48`), set `PCLINK_DOMAIN` to a DNS name pointing to the VM (free: DuckDNS).
4. `docker compose --profile tls --profile turn up -d --build`.
5. Point the apps to `https://<your-domain>` (Android: Settings → Server; Windows: `agent.json` `backendUrl`).

## Option 2 — Tailscale only (zero public infrastructure)
Run the backend on any always-on machine on your tailnet (it can be the PC itself, but then the PC must be on
to log in) and use connection method **Tailscale** in the apps. See [tailscale.md](../tutorials/tailscale.md).
Tailscale's Personal plan is free for personal use; check https://tailscale.com/pricing.

## Option 3 — Neon for the database
Set `SPRING_DATASOURCE_URL=jdbc:postgresql://<neon-host>/pclink?sslmode=require` plus user/password and drop
the `postgres` service. Free plan: 1 GB storage per project; PC Link keeps telemetry 7 days and audit 90 days
to stay small. Compute scales to zero after 5 minutes idle (first query after idle is slower).

## Website on Vercel
Import the repo, root directory `website/`, framework Vite, env `VITE_GITHUB_REPO=<owner>/<repo>`. The Hobby
plan is for personal/non-commercial use.

## Limitations
* Without TURN, connections between two strict/symmetric NATs (some mobile carriers) fail; use TURN or Tailscale.
* E-mail verification needs an SMTP provider. For a single-user personal setup you may set
  `PCLINK_AUTH_REQUIRE_EMAIL_VERIFICATION=false` (documented risk: anyone who can reach the server can register —
  combine with `PCLINK_AUTH_REGISTRATION_OPEN=false` after creating your account if available).
