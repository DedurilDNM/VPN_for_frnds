#!/usr/bin/env bash
# e2e: панель + xray-сервер ($1) <- xray-клиент ($2, то же ядро, что в приложении) с конфигом из ConfigBuilder.
set -uo pipefail
SERVER=$1
CLIENT=$2
pkill -f "uvicorn app.main"; pkill -f "$CLIENT run"; sleep 1
echo "server: $("$SERVER" version | head -1)"
echo "client: $("$CLIENT" version | head -1)"
ADMIN_PASSWORD=ci-admin-pass ADMIN_PATH=admin COOKIE_SECURE=false SERVER_ADDR=127.0.0.1 \
VLESS_PORT=4443 XRAY_BIN="$SERVER" XRAY_LOGLEVEL=info DATA_DIR=/tmp/panel PANEL_URL=http://127.0.0.1:8000 \
  nohup uvicorn app.main:run --factory --port 8000 > /tmp/panel-e2e.log 2>&1 &
for i in $(seq 30); do curl -fs localhost:8000/healthz | grep -q '"xray":true' && break; sleep 1; done

probe() {
  python ci/e2e_config.py /tmp/app-config.json /tmp/client.json "$@"
  "$CLIENT" run -c /tmp/client.json > /tmp/client.log 2>&1 &
  local pid=$!
  for i in $(seq 20); do nc -z 127.0.0.1 2080 2>/dev/null && break; sleep 0.5; done
  curl -fsS --max-time 20 -x socks5h://127.0.0.1:2080 https://www.cloudflare.com/cdn-cgi/trace > /tmp/trace 2>&1
  local rc=$?
  kill $pid; wait $pid 2>/dev/null
  return $rc
}

ok=0; probe && grep -q '^ip=' /tmp/trace && ok=1
tail -n 20 /tmp/client.log
# через VPN нельзя достучаться до localhost сервера (localtest.me -> 127.0.0.1, панель на :8000)
loop=0; probe_url=http://localtest.me:8000/healthz
python ci/e2e_config.py /tmp/app-config.json /tmp/client.json
"$CLIENT" run -c /tmp/client.json > /tmp/client-loop.log 2>&1 & LP=$!
for i in $(seq 20); do nc -z 127.0.0.1 2080 2>/dev/null && break; sleep 0.5; done
curl -fsS --max-time 10 -x socks5h://127.0.0.1:2080 "$probe_url" >/dev/null 2>&1 || loop=1
kill $LP; wait $LP 2>/dev/null
bad=0; probe --break-uuid || bad=1
# какие uTLS-отпечатки проходят Reality этого сервера (для FINGERPRINT в .env)
for fp in chrome firefox safari ios edge android randomized; do
  if probe --fp=$fp && grep -q '^ip=' /tmp/trace; then echo "FP $fp: OK"; else echo "FP $fp: FAIL"; fi
done
echo "===== server"; tail -n 20 /tmp/panel-e2e.log
echo "RESULT: tunnel=$ok reject_foreign_uuid=$bad block_server_loopback=$loop"
[ $ok = 1 ] && [ $bad = 1 ] && [ $loop = 1 ]
