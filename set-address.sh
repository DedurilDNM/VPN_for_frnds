#!/usr/bin/env bash
# Задать, куда подключаются клиенты, и порты (если провайдеры режут стандартные 443/8443):
#   ./set-address.sh <IP> [порт панели=8443] [порт VPN=443]
# IP — этого сервера или моста (relay/relay.sh). Панель: https://<IP>:<порт> по сертификату на IP, без DNS.
set -euo pipefail
cd "$(dirname "$0")"
IP=${1:?"Использование: ./set-address.sh <IP> [порт панели] [порт VPN]"}
PANEL_PORT=${2:-8443}
VLESS_PORT=${3:-443}
[[ $IP =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $IP"; exit 1; }
for p in "$PANEL_PORT" "$VLESS_PORT"; do
  [[ $p =~ ^[0-9]+$ ]] && [ "$p" -ge 1 ] && [ "$p" -le 65535 ] || { echo "Неверный порт: $p"; exit 1; }
done
[ "$PANEL_PORT" != "$VLESS_PORT" ] || { echo "Порты панели и VPN должны различаться"; exit 1; }
[ -f .env ] || { echo "Нет .env — сначала ./install.sh"; exit 1; }

set_kv() { if grep -q "^$1=" .env; then sed -i "s|^$1=.*|$1=$2|" .env; else echo "$1=$2" >> .env; fi; }
set_kv SERVER_ADDR "$IP"
set_kv PANEL_IP "$IP"
set_kv PANEL_PORT "$PANEL_PORT"
set_kv PANEL_URL "https://$IP:$PANEL_PORT"
set_kv VLESS_PORT "$VLESS_PORT"
# маскировка под собственную панель (self-steal) должна смотреть на её порт
if grep -q "^REALITY_DEST=127\.0\.0\.1:" .env; then set_kv REALITY_DEST "127.0.0.1:$PANEL_PORT"; fi

docker compose up -d
set -a; . ./.env; set +a
echo
echo "Готово. Клиенты: $IP, VPN-порт $VLESS_PORT."
echo "Админка:  $PANEL_URL/$ADMIN_PATH/"
echo "Кабинет и «Сервер» в приложении: $PANEL_URL"
echo "Сертификат на IP выпускается 1-2 минуты после запуска."
