#!/usr/bin/env bash
# Переключить основной сервер на работу через мост (relay/relay.sh на российском VPS):
#   ./use-relay.sh <IP моста>
# Клиенты будут подключаться к мосту, панель — https://<IP моста>:8443 (без домена и DNS).
set -euo pipefail
cd "$(dirname "$0")"
RELAY=${1:?"Укажи IP моста: ./use-relay.sh 1.2.3.4"}
[[ $RELAY =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $RELAY"; exit 1; }
[ -f .env ] || { echo "Нет .env — сначала ./install.sh"; exit 1; }

set_kv() { if grep -q "^$1=" .env; then sed -i "s|^$1=.*|$1=$2|" .env; else echo "$1=$2" >> .env; fi; }
set_kv SERVER_ADDR "$RELAY"
set_kv PANEL_IP "$RELAY"
set_kv PANEL_URL "https://$RELAY:8443"

docker compose up -d
set -a; . ./.env; set +a
echo
echo "Готово. Всё теперь через мост $RELAY."
echo "Админка:  $PANEL_URL/$ADMIN_PATH/"
echo "Кабинет и сервер в приложении: $PANEL_URL"
echo "Сертификат на IP выпускается 1-2 минуты после запуска."
