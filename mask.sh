#!/usr/bin/env bash
# Запасной вход для «белых списков» (порт 443, маска под разрешённый сайт) на основном сервере. От root:
#   ./mask.sh check   — всё проверить, ничего не меняя (VPN продолжает работать)
#   ./mask.sh on      — проверить и включить; если что-то не поднялось — сам вернёт как было
#   ./mask.sh off     — выключить
#   ./mask.sh status  — чем закончилось и что работает сейчас
# Включение идёт в фоне: при перезапуске панели VPN моргнёт, и SSH через этот VPN оборвётся — это не мешает.
# Переменные: MASK_SNI (max.ru), MASK_PORT (443), MASK_DEST (<MASK_SNI>:443)
set -euo pipefail
cd "$(dirname "$0")"
MODE=${1:-}
export MASK_SNI=${MASK_SNI:-max.ru} MASK_PORT=${MASK_PORT:-443}
export MASK_DEST=${MASK_DEST:-$MASK_SNI:443}
LOG=data/mask.log
BAK=.env.before-mask

usage() { sed -n '2,8p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
[ "$(id -u)" = 0 ] || { echo "Запусти от root"; exit 1; }
[ -f .env ] || { echo "Нет .env — сначала ./install.sh"; exit 1; }

env_get() { grep "^$1=" .env | tail -1 | cut -d= -f2- || true; }
VLESS=$(env_get VLESS_PORT); VLESS=${VLESS:-443}
# вывод — сначала в переменную: с pipefail «команда | grep -q» иногда ложно падает (SIGPIPE)
health() { local o; o=$(curl -fs -m 5 http://127.0.0.1:8000/healthz 2>/dev/null) || return 1; [[ $o == *'"xray":true'* ]]; }
listens() { [ -n "$(ss -Hltn "sport = :$1")" ]; }
# настоящий сертификат сайта-маски: у самого сайта или через наш вход (так нас видит посторонний)
shows_mask() {
  local o
  o=$(timeout 10 openssl s_client -connect "$1" -servername "$MASK_SNI" -verify_hostname "$MASK_SNI" \
        -tls1_3 -alpn h2 </dev/null 2>&1) || true
  [[ $o == *"ALPN protocol: h2"* && $o == *"Verify return code: 0 (ok)"* ]] || { echo "$o" | grep -iE "ALPN|verif|error|connect" | head -4; return 1; }
}
enabled() { [ -n "$(env_get MASK_SNI)" ]; }
main_ok() { health && listens "$VLESS"; }
mask_ok() { main_ok && listens "$MASK_PORT" && shows_mask "127.0.0.1:$MASK_PORT"; }
# два успеха подряд: xray, который не смог занять порт, первые секунды выглядит живым
wait_ok() {
  local good=0
  for _ in $(seq 20); do
    if "$1"; then good=$((good + 1)); [ $good -ge 2 ] && return 0; else good=0; fi
    sleep 3
  done
  return 1
}

check() {
  local bad=0
  step() { local name=$1; shift; if "$@" >/tmp/mask-step.log 2>&1; then echo "  ок      $name"; else echo "  ОШИБКА  $name"; tail -5 /tmp/mask-step.log; bad=1; fi; }
  port_free() { enabled || ! listens "$MASK_PORT"; }
  ports_differ() { [ "$MASK_PORT" != "$VLESS" ]; }
  disk() { [ "$(df -Pm . | awk 'NR==2{print $4}')" -ge 1000 ]; }
  config() { docker compose run --rm --no-deps -T -e MASK_SNI -e MASK_PORT -e MASK_DEST panel python -c '
import json, subprocess, sys
from app.config import Settings
from app.db import DB
from app.xray import RealityKeys, build_config
s = Settings.from_env()
db = DB(s.data_dir / "panel.db")
c = build_config(db.list(), s, RealityKeys.load_or_create(s.data_dir / "reality.json"), db.all_devices())
assert len(c["inbounds"]) == 2, "нет второго входа"
open("/tmp/x.json", "w").write(json.dumps(c))
sys.exit(subprocess.run([s.xray_bin, "run", "-test", "-c", "/tmp/x.json"]).returncode)'; }
  step "VPN сейчас работает" main_ok
  step "порт маски $MASK_PORT не совпадает с портом VPN $VLESS" ports_differ
  step "порт $MASK_PORT свободен" port_free
  step "место на диске" disk
  step "сайт $MASK_SNI отвечает и подходит для маски" shows_mask "$MASK_DEST"
  step "новая версия панели собирается (может занять пару минут)" docker compose build panel
  step "xray принимает новые настройки со всеми пользователями" config
  return $bad
}

apply() {  # в фоне
  trap '' HUP
  echo "$(date '+%F %T') $1"
  cp -p .env "$BAK"
  sed -i '/^MASK_/d' .env
  local want=main_ok
  if [ "$1" = on ]; then
    printf '\nMASK_SNI=%s\nMASK_PORT=%s\nMASK_DEST=%s\n' "$MASK_SNI" "$MASK_PORT" "$MASK_DEST" >> .env
    want=mask_ok
  fi
  # -e выключен: любая ошибка ниже должна вести к откату, а не к остановке на полпути
  set +e
  docker compose up -d
  if wait_ok $want; then echo "РЕЗУЛЬТАТ: готово ($1)"; return; fi
  echo "не поднялось — возвращаю как было"
  docker compose logs --tail 30 panel
  cp -p "$BAK" .env
  docker compose up -d
  if wait_ok main_ok; then echo "РЕЗУЛЬТАТ: не получилось, вернул как было — VPN работает"
  else echo "РЕЗУЛЬТАТ: ОШИБКА — VPN не работает, пришли этот лог"; fi
}

status() {
  [ -f "$LOG" ] && { grep -q "РЕЗУЛЬТАТ" "$LOG" && grep "РЕЗУЛЬТАТ" "$LOG" || echo "ещё идёт — повтори через полминуты"; }
  main_ok && echo "основной вход ($VLESS): работает" || echo "основной вход ($VLESS): НЕ РАБОТАЕТ"
  if enabled; then mask_ok && echo "вход-маска ($MASK_PORT, $MASK_SNI): работает" || echo "вход-маска ($MASK_PORT, $MASK_SNI): НЕ РАБОТАЕТ"
  else echo "вход-маска: выключен"; fi
}

launch() {
  mkdir -p data; : > "$LOG"
  setsid nohup bash "./$(basename "$0")" _apply "$1" >"$LOG" 2>&1 </dev/null &
  echo "Запущено в фоне. VPN моргнёт, SSH может оборваться — это нормально."
  echo "Через минуту зайди снова:  cd $(pwd) && ./mask.sh status"
}

case "$MODE" in
  check) if check; then echo "Всё готово: можно ./mask.sh on"; else echo "Включать нельзя. VPN не тронут."; exit 1; fi ;;
  on) if check; then launch on; else echo "Не включаю. VPN не тронут."; exit 1; fi ;;
  off) launch off ;;
  _apply) apply "$2" ;;
  status) status ;;
  *) usage ;;
esac
