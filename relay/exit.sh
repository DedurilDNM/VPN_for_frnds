#!/usr/bin/env bash
# Российский выход на московском VPS: через него рижский сервер пускает только выбранные сервисы
# (Mobile Legends, FACEIT — им нужен российский IP). Остальной трафик идёт как раньше.
# Свой Xray (VLESS+Reality) на отдельном порту; мост relay.sh не трогает.
# Запуск от root на мосту:  bash exit.sh            -> в конце печатает строку RU_EXIT=... для .env Риги
# Переменные: EXIT_PORT (47500), XRAY_VERSION, APPLY=0 (только конфиг, для тестов), CONF_DIR, XRAY_BIN, PUBLIC_IP
set -euo pipefail
EXIT_PORT=${EXIT_PORT:-47500}
XRAY_VERSION=${XRAY_VERSION:-v26.10.31}
CONF_DIR=${CONF_DIR:-/etc/voozduh-exit}
XRAY_BIN=${XRAY_BIN:-/usr/local/bin/xray}
APPLY=${APPLY:-1}
SNI=www.microsoft.com
[[ $EXIT_PORT =~ ^[0-9]+$ ]] || { echo "Неверный порт: $EXIT_PORT"; exit 1; }

if [ "$APPLY" = 1 ]; then
  [ "$(id -u)" = 0 ] || { echo "Запусти от root"; exit 1; }
  if [ ! -x "$XRAY_BIN" ] || ! "$XRAY_BIN" version | grep -q "${XRAY_VERSION#v}"; then
    command -v unzip >/dev/null || { apt-get update -qq && apt-get install -y -qq unzip; }
    tmp=$(mktemp -d)
    curl -fsSL -o "$tmp/xray.zip" "https://github.com/XTLS/Xray-core/releases/download/$XRAY_VERSION/Xray-linux-64.zip"
    unzip -q -o "$tmp/xray.zip" xray -d "$tmp"
    install -m 0755 "$tmp/xray" "$XRAY_BIN"
    rm -rf "$tmp"
  fi
fi

mkdir -p "$CONF_DIR"
chmod 700 "$CONF_DIR"
KEYS="$CONF_DIR/keys.env"
if [ ! -f "$KEYS" ]; then
  # ключи создаются один раз; повторный запуск их не меняет (строка RU_EXIT остаётся прежней)
  out=$("$XRAY_BIN" x25519)
  priv=$(echo "$out" | grep -iE '^private ?key' | cut -d: -f2 | tr -d ' ')
  pub=$(echo "$out" | grep -iE '^(public ?key|password)' | head -1 | cut -d: -f2 | tr -d ' ')
  [ -n "$priv" ] && [ -n "$pub" ] || { echo "Не удалось создать ключи: $out"; exit 1; }
  umask 077
  cat > "$KEYS" <<K
UUID=$("$XRAY_BIN" uuid)
PRIV=$priv
PUB=$pub
SID=$(head -c 8 /dev/urandom | od -An -tx1 | tr -d ' \n')
K
fi
# shellcheck disable=SC1090
. "$KEYS"

cat > "$CONF_DIR/config.json" <<JSON
{
  "log": {"loglevel": "warning"},
  "inbounds": [{
    "tag": "from-riga", "listen": "0.0.0.0", "port": $EXIT_PORT, "protocol": "vless",
    "settings": {"clients": [{"id": "$UUID", "flow": "xtls-rprx-vision"}], "decryption": "none"},
    "streamSettings": {"network": "tcp", "security": "reality", "realitySettings": {
      "dest": "$SNI:443", "serverNames": ["$SNI"], "privateKey": "$PRIV", "shortIds": ["$SID"]}},
    "sniffing": {"enabled": true, "destOverride": ["http", "tls", "quic"]}
  }],
  "outbounds": [{"protocol": "freedom", "tag": "direct"}, {"protocol": "blackhole", "tag": "block"}],
  "routing": {"domainStrategy": "IPIfNonMatch", "rules": [
    {"type": "field", "ip": ["10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "127.0.0.0/8", "169.254.0.0/16",
                            "100.64.0.0/10", "0.0.0.0/8", "fc00::/7", "fe80::/10", "::1/128"], "outboundTag": "block"},
    {"type": "field", "protocol": ["bittorrent"], "outboundTag": "block"}
  ]}
}
JSON
chmod 600 "$CONF_DIR/config.json"
"$XRAY_BIN" run -test -c "$CONF_DIR/config.json" >/dev/null

IP=${PUBLIC_IP:-$(curl -4 -fsS https://api.ipify.org 2>/dev/null || hostname -I | cut -d' ' -f1)}
LINE="RU_EXIT=vless://$UUID@$IP:$EXIT_PORT?security=reality&sni=$SNI&fp=chrome&pbk=$PUB&sid=$SID&type=tcp&flow=xtls-rprx-vision"
echo "$LINE" > "$CONF_DIR/ru_exit.env"

[ "$APPLY" = 1 ] || { echo "$LINE"; exit 0; }

cat > /etc/systemd/system/voozduh-exit.service <<UNIT
[Unit]
Description=VOOZDUH: российский выход (Xray)
After=network-online.target
Wants=network-online.target

[Service]
ExecStart=$XRAY_BIN run -c $CONF_DIR/config.json
Restart=always
RestartSec=3
LimitNOFILE=65536

[Install]
WantedBy=multi-user.target
UNIT
systemctl daemon-reload
systemctl enable --now voozduh-exit >/dev/null
systemctl restart voozduh-exit
if command -v ufw >/dev/null && ufw status | grep -q active; then ufw allow "$EXIT_PORT/tcp" >/dev/null; fi
sleep 1
systemctl is-active --quiet voozduh-exit || { journalctl -u voozduh-exit -n 20 --no-pager; exit 1; }

echo
echo "Российский выход работает на порту $EXIT_PORT."
echo "Добавь эту строку в ~/VPN_for_frnds/.env на рижском сервере и выполни docker compose up -d:"
echo
echo "$LINE"
