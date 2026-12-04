#!/usr/bin/env bash
# Runs ON the server (Ubuntu 24.04), called by scripts/deploy-server.ps1 from /opt/pclink.
# Installs Docker, opens 80/443 in the host firewall, creates .env with fresh secrets on first run (they never
# leave this machine), then builds and starts backend + PostgreSQL + Caddy (automatic HTTPS).
# Usage: sudo bash scripts/server/setup.sh <domain>
set -euo pipefail
DOMAIN="${1:?usage: setup.sh <domain>}"
ROOT=/opt/pclink
ENV_FILE="$ROOT/infrastructure/docker/.env"

if ! command -v docker >/dev/null || ! docker compose version >/dev/null 2>&1; then
  echo "== installing Docker"
  apt-get update -qq
  DEBIAN_FRONTEND=noninteractive apt-get install -y -qq docker.io docker-compose-v2 >/dev/null
  systemctl enable --now docker
fi

# Oracle's Ubuntu images ship an iptables INPUT chain that rejects everything but SSH.
for port in 80 443; do
  if ! iptables -C INPUT -p tcp --dport "$port" -m state --state NEW -j ACCEPT 2>/dev/null; then
    echo "== opening TCP $port"
    iptables -I INPUT 5 -p tcp --dport "$port" -m state --state NEW -j ACCEPT
  fi
done
if command -v netfilter-persistent >/dev/null; then netfilter-persistent save >/dev/null 2>&1 || true; fi

if [ ! -f "$ENV_FILE" ]; then
  echo "== creating $ENV_FILE with new secrets"
  umask 077
  cat > "$ENV_FILE" <<EOF
POSTGRES_PASSWORD=$(openssl rand -hex 32)
PCLINK_JWT_SECRET=$(openssl rand -base64 48 | tr -d '\n')
PCLINK_DOMAIN=$DOMAIN
PCLINK_PUBLIC_BASE_URL=https://$DOMAIN
PCLINK_CORS_ALLOWED_ORIGINS=https://pclink-gamma.vercel.app
# No SMTP yet: accounts work without e-mail verification. Anyone who can reach the server can register;
# every account only sees its own PCs.
PCLINK_REQUIRE_EMAIL_VERIFICATION=false
EOF
fi
chmod 600 "$ENV_FILE"
sed -i "s|^PCLINK_DOMAIN=.*|PCLINK_DOMAIN=$DOMAIN|; s|^PCLINK_PUBLIC_BASE_URL=.*|PCLINK_PUBLIC_BASE_URL=https://$DOMAIN|" "$ENV_FILE"

echo "== building and starting (first build takes a few minutes)"
cd "$ROOT/infrastructure/docker"
docker compose --profile tls up -d --build --remove-orphans
docker image prune -f >/dev/null

echo "== waiting for https://$DOMAIN"
for i in $(seq 1 60); do
  if curl -fsS "https://$DOMAIN/actuator/health" 2>/dev/null | grep -q UP; then echo "UP: https://$DOMAIN"; exit 0; fi
  sleep 5
done
echo "Server did not become healthy. Logs:"; docker compose logs --tail 60 backend caddy; exit 1
