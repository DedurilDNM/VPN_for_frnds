#!/usr/bin/env bash
# Туннель Москва ↔ Рига (WireGuard поверх UDP) — когда прямые TCP-подключения из России к IP Риги режутся,
# а UDP проходит. Мост (relay.sh) тогда пересылает трафик не на публичный IP Риги, а внутрь туннеля: 10.66.0.2.
# Клиентам ничего менять не надо. Порядок (от root):
#   1. Рига и Москва:  bash tunnel.sh key                     — создать ключ и показать открытый
#   2. Рига:           bash tunnel.sh riga <ключ Москвы>
#   3. Москва:         bash tunnel.sh msk <ключ Риги> <IP Риги>
#   4. Москва:         bash relay.sh 10.66.0.2 47443 9443     — мост через туннель
# Ещё: bash tunnel.sh status | off
# Переменные: WG_PORT (51820), CONF_DIR (/etc/wireguard), APPLY=0 — только записать конфиг (для тестов).
set -euo pipefail
MODE=${1:-}
PORT=${WG_PORT:-51820}
CONF_DIR=${CONF_DIR:-/etc/wireguard}
APPLY=${APPLY:-1}
KEY=$CONF_DIR/wg0.key
CONF=$CONF_DIR/wg0.conf
MSK_IP=10.66.0.1
RIGA_IP=10.66.0.2

usage() { sed -n '2,10p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
need() {
  command -v wg >/dev/null && return
  [ "$APPLY" = 1 ] || { echo "Нет wg (wireguard-tools)"; exit 1; }
  apt-get update -qq && apt-get install -y -qq wireguard-tools >/dev/null
}
mkkey() { mkdir -p "$CONF_DIR"; chmod 700 "$CONF_DIR"; [ -s "$KEY" ] || (umask 077; wg genkey > "$KEY"); }
pubok() { [[ $1 =~ ^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw480]=$ ]] || { echo "Неверный открытый ключ: $1"; exit 1; }; }
ipok() { [[ $1 =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $1"; exit 1; }; }

up() {
  chmod 600 "$CONF"
  [ "$APPLY" = 1 ] || { echo "Конфиг записан: $CONF"; return; }
  if command -v ufw >/dev/null && ufw status | grep -q active; then ufw allow "$PORT/udp" >/dev/null; fi
  systemctl enable wg-quick@wg0 >/dev/null 2>&1
  systemctl restart wg-quick@wg0
  echo "Туннель поднят: $(ip -4 -br addr show wg0 | awk '{print $3}')"
}

case "$MODE" in
  key)
    need; mkkey
    echo "Открытый ключ этого сервера (его вставить на другом сервере):"
    wg pubkey < "$KEY" ;;
  riga)
    PEER=${2:-}; [ -n "$PEER" ] || usage; pubok "$PEER"; need; mkkey
    cat > "$CONF" <<C
# Рига: принимает туннель от московского моста
[Interface]
Address = $RIGA_IP/24
ListenPort = $PORT
PrivateKey = $(cat "$KEY")

[Peer]
# Москва
PublicKey = $PEER
AllowedIPs = $MSK_IP/32
C
    up
    echo "Теперь на Москве: bash tunnel.sh msk $(wg pubkey < "$KEY") <IP этого сервера>" ;;
  msk)
    PEER=${2:-}; ENDPOINT=${3:-}; [ -n "$PEER" ] && [ -n "$ENDPOINT" ] || usage
    pubok "$PEER"; ipok "$ENDPOINT"; need; mkkey
    cat > "$CONF" <<C
# Москва (мост): туннель до Риги поверх UDP
[Interface]
Address = $MSK_IP/24
PrivateKey = $(cat "$KEY")

[Peer]
# Рига
PublicKey = $PEER
Endpoint = $ENDPOINT:$PORT
AllowedIPs = $RIGA_IP/32
PersistentKeepalive = 25
C
    up
    [ "$APPLY" = 1 ] || exit 0
    sleep 2
    if ping -c 3 -W 2 "$RIGA_IP" >/dev/null; then
      echo "Рига отвечает по туннелю ($RIGA_IP). Дальше: bash relay.sh $RIGA_IP 47443 9443"
    else
      echo "Рига по туннелю не отвечает — проверь ключи и что на Риге выполнен шаг «tunnel.sh riga»"; exit 1
    fi ;;
  status)
    wg show wg0 2>/dev/null || { echo "Туннель не поднят"; exit 1; }
    other=$MSK_IP; ip -4 addr show wg0 | grep -q "$MSK_IP/" && other=$RIGA_IP
    ping -c 3 -W 2 "$other" >/dev/null && echo "Связь по туннелю есть ($other)" || { echo "Нет связи по туннелю ($other)"; exit 1; } ;;
  off)
    systemctl disable --now wg-quick@wg0 2>/dev/null || true
    echo "Туннель выключен" ;;
  *) usage ;;
esac
