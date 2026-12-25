#!/usr/bin/env bash
# Step 1 of deploy/vps/README.md: prepare a fresh Ubuntu VPS for the CARTATI backend.
# Run as root:  sudo CI_PUBKEY='ssh-ed25519 ...' ADMIN_PUBKEY='ssh-ed25519 ...' bash 01-setup-server.sh
# Idempotent: safe to run again. It NEVER regenerates an existing .env (card keys must never change).
set -euo pipefail

APP_DIR=/opt/cartati
REPO=https://github.com/cartati-ensam/cartati-platform.git
ENV_FILE=$APP_DIR/platform/deploy/.env
export DEBIAN_FRONTEND=noninteractive

echo "== 1. system packages"
apt-get update -qq
apt-get upgrade -y -qq
apt-get install -y -qq ca-certificates curl git ufw openssl unattended-upgrades >/dev/null

echo "== 2. docker engine + compose plugin"
if ! command -v docker >/dev/null 2>&1; then
  install -m 0755 -d /etc/apt/keyrings
  curl -fsSL https://download.docker.com/linux/ubuntu/gpg -o /etc/apt/keyrings/docker.asc
  chmod a+r /etc/apt/keyrings/docker.asc
  . /etc/os-release
  echo "deb [arch=$(dpkg --print-architecture) signed-by=/etc/apt/keyrings/docker.asc] https://download.docker.com/linux/ubuntu ${VERSION_CODENAME} stable" \
    > /etc/apt/sources.list.d/docker.list
  apt-get update -qq
  apt-get install -y -qq docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin >/dev/null
fi
if [ ! -f /etc/docker/daemon.json ]; then
  # Rotate container logs: 3 files of 10 MB per container, the disk never fills up.
  printf '{\n  "log-driver": "json-file",\n  "log-opts": { "max-size": "10m", "max-file": "3" }\n}\n' > /etc/docker/daemon.json
  systemctl restart docker
fi
systemctl enable --now docker >/dev/null 2>&1
docker --version
docker compose version

echo "== 3. swap (2 GB safety net)"
if ! swapon --show=NAME --noheadings | grep -qx /swapfile; then
  [ -f /swapfile ] || fallocate -l 2G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile >/dev/null
  swapon /swapfile
fi
grep -q '^/swapfile ' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
echo 'vm.swappiness=10' > /etc/sysctl.d/99-cartati.conf
sysctl -q -p /etc/sysctl.d/99-cartati.conf

echo "== 4. users and SSH keys"
id deploy >/dev/null 2>&1 || useradd -m -s /bin/bash deploy
usermod -aG docker deploy
install -d -m 700 -o deploy -g deploy /home/deploy/.ssh
if [ -n "${CI_PUBKEY:-}" ]; then
  # The CI key can run deploy.sh and nothing else: no shell, no forwarding, even if the private key leaked.
  echo "command=\"$APP_DIR/deploy.sh\",restrict $CI_PUBKEY" > /home/deploy/.ssh/authorized_keys
  chown deploy:deploy /home/deploy/.ssh/authorized_keys
  chmod 600 /home/deploy/.ssh/authorized_keys
fi
if [ -n "${ADMIN_PUBKEY:-}" ]; then
  install -d -m 700 -o ubuntu -g ubuntu /home/ubuntu/.ssh
  touch /home/ubuntu/.ssh/authorized_keys
  grep -qF "$ADMIN_PUBKEY" /home/ubuntu/.ssh/authorized_keys || echo "$ADMIN_PUBKEY" >> /home/ubuntu/.ssh/authorized_keys
  chown ubuntu:ubuntu /home/ubuntu/.ssh/authorized_keys
  chmod 600 /home/ubuntu/.ssh/authorized_keys
fi

echo "== 5. code"
install -d -m 755 -o deploy -g deploy "$APP_DIR"
if [ -d "$APP_DIR/platform/.git" ]; then
  sudo -u deploy git -C "$APP_DIR/platform" pull -q --ff-only
else
  sudo -u deploy git clone -q "$REPO" "$APP_DIR/platform"
fi
sudo -u deploy git -C "$APP_DIR/platform" log --oneline -1
# The CI key's forced command (step 2). A copy, not a link: a later git pull does not change it by itself;
# rerun this script to update it.
if [ -f "$APP_DIR/platform/deploy/vps/deploy.sh" ]; then
  install -m 755 -o root -g root "$APP_DIR/platform/deploy/vps/deploy.sh" "$APP_DIR/deploy.sh"
  echo "installed $APP_DIR/deploy.sh"
fi

echo "== 6. secrets (.env)"
if [ -f "$ENV_FILE" ]; then
  echo "kept existing $ENV_FILE (never regenerated)"
else
  b64() { openssl rand -base64 32; }   # 32 random bytes, Base64
  hex() { openssl rand -hex "$1"; }
  umask 077
  cat > "$ENV_FILE" <<EOF
# CARTATI shared environment, generated on the server by 01-setup-server.sh on $(date -u +%F).
# Never copy into Git or GitHub. Formats: deploy/.env.example. NEVER change CARD_PAN_KEY / CARD_HMAC_KEY once cards exist.
GHCR_OWNER=cartati-ensam

POSTGRES_USER=postgres
POSTGRES_PASSWORD=$(hex 24)
SERVICE_DB_PASSWORD=$(hex 24)

RABBITMQ_USER=cartati
RABBITMQ_PASSWORD=$(hex 24)

GRAFANA_ADMIN_PASSWORD=$(hex 16)
GRAFANA_DB_PASSWORD=$(hex 24)

# First administrator (must change the password at first login)
ADMIN_PHONE=0600000000
ADMIN_PASSWORD=Adm-$(hex 6)-Cartati!

JWT_SECRET=$(b64)
CARD_PAN_KEY=$(b64)
CARD_HMAC_KEY=$(b64)
OTP_HMAC_SECRET=$(b64)
OTP_ENCRYPTION_KEY=$(b64)
PAN_HASH_KEY=$(b64)
TOKEN_ENCRYPTION_KEY=$(b64)
CLEARING_ACCESS_TOKEN=$(hex 32)

ISSUER_HOLD_EXPIRY=7d

# Step 5: public HTTPS entry (Caddy). Without a domain, <ip-with-dashes>.sslip.io resolves to this server.
COMPOSE_PROFILES=public
PUBLIC_HOST=$(hostname -I | awk '{print $1}' | tr . -).sslip.io

# Step 5 (frontends): uncomment and add the Vercel domains.
#CORS_ALLOWED_ORIGINS=http://localhost:4200,https://localhost,capacitor://localhost,http://localhost

TAG_DISCOVERY=latest
TAG_GATEWAY=latest
TAG_USER=latest
TAG_ACQUIRER=latest
TAG_SWITCH=latest
TAG_FRAUD=latest
TAG_ISSUER=latest
TAG_CARD=latest
EOF
  echo "created $ENV_FILE"
fi
chown deploy:deploy "$ENV_FILE"
chmod 600 "$ENV_FILE"

echo "== 7. firewall (22, 80, 443 only)"
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw allow OpenSSH >/dev/null
ufw allow 80/tcp >/dev/null
ufw allow 443/tcp >/dev/null
ufw --force enable >/dev/null
ufw status | sed -n '1,10p'

echo "== 8. GHCR access"
if docker pull -q "ghcr.io/cartati-ensam/discovery-service:latest" >/dev/null 2>&1; then
  echo "GHCR: images can be pulled without login"
else
  echo "GHCR: pull REFUSED (packages private): make them public or add a read-only docker login for user deploy"
fi

echo "== done"
