#!/usr/bin/env bash
# Тест mask.sh на настоящих контейнерах: проверка ничего не меняет, включение, откат при занятом порте, выключение.
set -euo pipefail
cd "$(dirname "$0")/.."
export MASK_SNI=www.microsoft.com MASK_PORT=4443
cat > .env <<E
SERVER_ADDR=127.0.0.1
PANEL_DOMAIN=127-0-0-1.sslip.io
PANEL_URL=https://127.0.0.1:8443
ADMIN_PASSWORD=ci-admin-pass
SECRET_KEY=ci-secret
VLESS_PORT=47443
E
trap 'docker compose down >/dev/null 2>&1 || true; kill $(jobs -p) 2>/dev/null || true' EXIT
wait_result() { for _ in $(seq 60); do grep -q РЕЗУЛЬТАТ data/mask.log && break; sleep 2; done; cat data/mask.log; ./mask.sh status | tee /tmp/st; }
fail() { echo "FAIL: $*"; docker compose logs --tail 40 panel; exit 1; }

docker compose up -d --build panel
for _ in $(seq 30); do curl -fs localhost:8000/healthz | grep '"xray":true' && break; sleep 1; done
curl -fs -o /dev/null localhost:8000/healthz || fail "panel"

id=$(docker compose ps -q panel); before=$(md5sum .env)
./mask.sh check || fail "check"
[ "$(docker compose ps -q panel)" = "$id" ] && [ "$(md5sum .env)" = "$before" ] || fail "check что-то изменил"

./mask.sh on; wait_result
grep -q "вход-маска.*: работает" /tmp/st && grep -q "основной вход.*: работает" /tmp/st || fail "on"

./mask.sh off; sleep 1; wait_result
grep -q "вход-маска: выключен" /tmp/st && grep -q "основной вход.*: работает" /tmp/st || fail "off"

# порт занят другой программой: check отказывает, а включение в обход проверки само откатывается
python3 -m http.server 4443 >/dev/null 2>&1 & sleep 1
if ./mask.sh on; then fail "check пропустил занятый порт"; fi
[ "$(docker compose ps -q panel)" ] || fail "VPN тронут"
bash ./mask.sh _apply on > data/mask.log 2>&1; wait_result
grep -q "вернул как было" data/mask.log && grep -q "основной вход.*: работает" /tmp/st && ! grep -q MASK_ .env || fail "rollback"
echo "MASK OK"
