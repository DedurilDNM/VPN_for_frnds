#!/usr/bin/env bash
# Туннель Москва ↔ Рига поверх UDP — когда прямые TCP-подключения из России к IP Риги режутся, а UDP проходит.
# По умолчанию AmneziaWG (WireGuard с маскировкой: обычный WireGuard блокировка узнаёт и «замораживает» после ~16 КБ).
# Мост (relay.sh) пересылает трафик не на публичный IP Риги, а внутрь туннеля: 10.66.0.2. Клиентам ничего менять не надо.
# Порядок (от root):
#   1. Рига и Москва:  bash tunnel.sh key                     — установить, создать ключ и показать открытый
#   2. Рига:           bash tunnel.sh riga <ключ Москвы>
#   3. Москва:         bash tunnel.sh msk <ключ Риги> <IP Риги>
#   4. Москва:         bash relay.sh 10.66.0.2 47443 9443     — мост через туннель
# Ещё: bash tunnel.sh status | off
# Переменные: KIND=awg|wg (awg), WG_PORT (51821), CONF_DIR, APPLY=0 — только записать конфиг (для тестов).
set -euo pipefail
MODE=${1:-}
KIND=${KIND:-awg}
PORT=${WG_PORT:-51821}
APPLY=${APPLY:-1}
MSK_IP=10.66.0.1
RIGA_IP=10.66.0.2
case "$KIND" in
  awg) IF=awg0; TOOL=awg; QUICK=awg-quick; CONF_DIR=${CONF_DIR:-/etc/amnezia/amneziawg} ;;
  wg)  IF=wg0;  TOOL=wg;  QUICK=wg-quick;  CONF_DIR=${CONF_DIR:-/etc/wireguard} ;;
  *) echo "KIND: awg или wg"; exit 1 ;;
esac
KEY=$CONF_DIR/$IF.key
CONF=$CONF_DIR/$IF.conf
# Маскировка AmneziaWG: S1, S2, H1–H4 обязаны совпадать на обеих сторонах (секретом не являются).
OBF="Jc = 5
Jmin = 50
Jmax = 1000
S1 = 73
S2 = 41
H1 = 1393742713
H2 = 2073517821
H3 = 847126492
H4 = 1559023187"
[ "$KIND" = awg ] || OBF=""

usage() { sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//'; exit 1; }
need() {
  command -v $TOOL >/dev/null && return
  if [ "$APPLY" != 1 ]; then command -v wg >/dev/null && TOOL=wg && return; echo "Нет $TOOL"; exit 1; fi
  if [ "$KIND" = wg ]; then apt-get update -qq && apt-get install -y -qq wireguard-tools >/dev/null; return; fi
  echo "Ставлю AmneziaWG (пара минут)..."
  apt-get update -qq
  apt-get install -y -qq software-properties-common "linux-headers-$(uname -r)" >/dev/null
  add-apt-repository -y ppa:amnezia/ppa >/dev/null
  apt-get update -qq
  apt-get install -y -qq amneziawg >/dev/null
  modprobe amneziawg || { echo "Модуль amneziawg не загрузился"; exit 1; }
}
mkkey() { mkdir -p "$CONF_DIR"; chmod 700 "$CONF_DIR"; [ -s "$KEY" ] || (umask 077; $TOOL genkey > "$KEY"); }
pubok() { [[ $1 =~ ^[A-Za-z0-9+/]{42}[AEIMQUYcgkosw480]=$ ]] || { echo "Неверный открытый ключ: $1"; exit 1; }; }
ipok() { [[ $1 =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $1"; exit 1; }; }

up() {
  chmod 600 "$CONF"
  [ "$APPLY" = 1 ] || { echo "Конфиг записан: $CONF"; return; }
  # старый обычный WireGuard на тех же адресах мешает — выключаем
  [ "$KIND" = awg ] && systemctl disable --now wg-quick@wg0 >/dev/null 2>&1 || true
  if command -v ufw >/dev/null && ufw status | grep -q active; then
    ufw allow "$PORT/udp" >/dev/null; ufw allow in on "$IF" >/dev/null
  fi
  systemctl enable $QUICK@$IF >/dev/null 2>&1
  systemctl restart $QUICK@$IF
  echo "Туннель поднят: $(ip -4 -br addr show $IF | awk '{print $3}')"
}

case "$MODE" in
  key)
    need; mkkey
    echo "Открытый ключ этого сервера (его вставить на другом сервере):"
    $TOOL pubkey < "$KEY" ;;
  riga)
    PEER=${2:-}; [ -n "$PEER" ] || usage; pubok "$PEER"; need; mkkey
    cat > "$CONF" <<C
# Рига: принимает туннель от московского моста
[Interface]
Address = $RIGA_IP/24
ListenPort = $PORT
MTU = 1380
PrivateKey = $(cat "$KEY")
$OBF

[Peer]
# Москва
PublicKey = $PEER
AllowedIPs = $MSK_IP/32
C
    up
    echo "Теперь на Москве: bash tunnel.sh msk $($TOOL pubkey < "$KEY") <IP этого сервера>" ;;
  msk)
    PEER=${2:-}; ENDPOINT=${3:-}; [ -n "$PEER" ] && [ -n "$ENDPOINT" ] || usage
    pubok "$PEER"; ipok "$ENDPOINT"; need; mkkey
    cat > "$CONF" <<C
# Москва (мост): туннель до Риги поверх UDP
[Interface]
Address = $MSK_IP/24
MTU = 1380
PrivateKey = $(cat "$KEY")
$OBF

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
    $TOOL show $IF 2>/dev/null || { echo "Туннель не поднят"; exit 1; }
    other=$MSK_IP; ip -4 addr show $IF | grep -q "$MSK_IP/" && other=$RIGA_IP
    ping -c 3 -W 2 "$other" >/dev/null && echo "Связь по туннелю есть ($other)" || { echo "Нет связи по туннелю ($other)"; exit 1; } ;;
  off)
    systemctl disable --now $QUICK@$IF 2>/dev/null || true
    echo "Туннель выключен" ;;
  *) usage ;;
esac
