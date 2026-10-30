#!/usr/bin/env bash
# Ограничение скорости на одно соединение (≈ на одного пользователя: с XHTTP у телефона 1–2 соединения)
# на мосту, в сторону телефонов. Заодно канал делится поровну (планировщик fq).
#   bash rate.sh 20mbit     — включить (сохраняется после перезагрузки)
#   bash rate.sh off        — выключить
set -euo pipefail
RATE=${1:?"Использование: bash rate.sh 20mbit | off"}
IF=${IF:-$(ip route show default | awk '{print $5; exit}')}
APPLY=${APPLY:-1}   # APPLY=0 — только tc, без systemd (для тестов)

if [ "$RATE" = off ]; then
  [ "$APPLY" = 1 ] && systemctl disable --now vpn-rate.service 2>/dev/null || true
  tc qdisc del dev "$IF" root 2>/dev/null || true
  echo "Ограничение выключено ($IF)"
  exit 0
fi
[[ $RATE =~ ^[0-9]+(kbit|mbit|gbit)$ ]] || { echo "Скорость вида 20mbit"; exit 1; }

tc qdisc replace dev "$IF" root fq maxrate "$RATE"
if [ "$APPLY" = 1 ]; then
  cat > /etc/systemd/system/vpn-rate.service <<UNIT
[Unit]
Description=VPN per-connection rate limit
After=network-online.target
Wants=network-online.target
[Service]
Type=oneshot
RemainAfterExit=yes
ExecStart=$(command -v tc) qdisc replace dev $IF root fq maxrate $RATE
[Install]
WantedBy=multi-user.target
UNIT
  systemctl daemon-reload && systemctl enable vpn-rate.service >/dev/null
fi
echo "Ограничение: $RATE на соединение ($IF)"
