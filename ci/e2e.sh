#!/usr/bin/env bash
# e2e: панель + настоящий xray (бинарь $1) <- sing-box с конфигом из приложения (/tmp/app-config.json).
set -uo pipefail
XRAY=$1
NAME=$(basename "$(dirname "$XRAY")")
pkill -f "uvicorn app.main" ; pkill -f sing-box-cli ; pkill -x xray ; sleep 1
"$XRAY" version | head -1
ADMIN_PASSWORD=ci-admin-pass ADMIN_PATH=admin COOKIE_SECURE=false SERVER_ADDR=127.0.0.1 \
VLESS_PORT=4443 XRAY_BIN="$XRAY" XRAY_LOGLEVEL=debug DATA_DIR=/tmp/panel PANEL_URL=http://127.0.0.1:8000 \
  nohup uvicorn app.main:run --factory --port 8000 > "/tmp/panel-$NAME.log" 2>&1 &
for i in $(seq 30); do curl -fs localhost:8000/healthz | grep -q '"xray":true' && break; sleep 1; done

ok=0
python ci/e2e_config.py /tmp/app-config.json /tmp/socks.json
/tmp/sing-box-cli run -c /tmp/socks.json > "/tmp/sb-$NAME.log" 2>&1 &
SB=$!
for i in $(seq 20); do nc -z 127.0.0.1 2080 && break; sleep 0.5; done
if curl -fsS --max-time 20 -x socks5h://127.0.0.1:2080 https://www.cloudflare.com/cdn-cgi/trace | grep '^ip='; then
  ok=1
fi
kill $SB; sleep 1

bad=0
python ci/e2e_config.py /tmp/app-config.json /tmp/bad.json --break-uuid
/tmp/sing-box-cli run -c /tmp/bad.json > "/tmp/sb-bad-$NAME.log" 2>&1 &
SB=$!
for i in $(seq 20); do nc -z 127.0.0.1 2080 && break; sleep 0.5; done
curl -fsS --max-time 10 -x socks5h://127.0.0.1:2080 https://www.cloudflare.com/cdn-cgi/trace >/dev/null 2>&1 || bad=1
kill $SB

for f in "/tmp/panel-$NAME.log" "/tmp/sb-$NAME.log"; do echo "===== $f"; tail -n 40 "$f"; done
echo "RESULT $NAME: tunnel=$ok reject_foreign_uuid=$bad"
[ $ok = 1 ] && [ $bad = 1 ]
