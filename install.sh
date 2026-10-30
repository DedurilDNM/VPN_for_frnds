#!/usr/bin/env bash
# Установка на чистый Ubuntu/Debian VPS: sudo ./install.sh
# Свой домен: DOMAIN=vpn.example.com ./install.sh
set -euo pipefail
cd "$(dirname "$0")"
[ "$(id -u)" = 0 ] || { echo "Запусти от root: sudo ./install.sh"; exit 1; }

rand() { tr -dc 'A-Za-z0-9' </dev/urandom | head -c "$1" || true; }

if ! command -v docker >/dev/null; then
  curl -fsSL https://get.docker.com | sh
fi

if [ ! -f .env ]; then
  IP=$(curl -4 -fsS https://api.ipify.org)
  DOMAIN=${DOMAIN:-$(echo "$IP" | tr . -).sslip.io}
  ADMIN_PASSWORD=$(rand 16)
  ADMIN_PATH=admin-$(rand 10)
  cat > .env <<ENV
SERVER_ADDR=$IP
PANEL_DOMAIN=$DOMAIN
PANEL_URL=https://$DOMAIN:8443
ADMIN_USER=admin
ADMIN_PASSWORD=$ADMIN_PASSWORD
ADMIN_PATH=$ADMIN_PATH
SECRET_KEY=$(rand 64)
REALITY_DEST=www.microsoft.com:443
REALITY_SNI=www.microsoft.com
TITLE="VOOZDUH VPN"
ENV
  chmod 600 .env
fi

# BBR — заметно быстрее на плохих каналах
cat > /etc/sysctl.d/99-vpn.conf <<SYS
net.core.default_qdisc=fq
net.ipv4.tcp_congestion_control=bbr
SYS
sysctl --system >/dev/null || true

if command -v ufw >/dev/null && ufw status | grep -q active; then
  ufw allow 22/tcp; ufw allow 80/tcp; ufw allow 443/tcp; ufw allow 8443/tcp
fi

mkdir -p data
docker compose up -d --build

set -a; . ./.env; set +a
echo
echo "Готово."
echo "Админка:  $PANEL_URL/$ADMIN_PATH/"
echo "Логин:    $ADMIN_USER"
echo "Пароль:   $ADMIN_PASSWORD"
echo "Кабинет друзей: $PANEL_URL/"
