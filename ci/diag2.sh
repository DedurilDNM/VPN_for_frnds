#!/usr/bin/env bash
# Какие версии sing-box проходят Reality к xray ($1) — для разных сайтов маскировки.
XRAY=$1
for v in 1.11.15 1.12.25 1.13.21 1.14.4; do
  mkdir -p /tmp/sb-$v && curl -fsSL "https://github.com/SagerNet/sing-box/releases/download/v$v/sing-box-$v-linux-amd64.tar.gz" | tar xz -C /tmp/sb-$v
done
for dest in www.microsoft.com www.apple.com dl.google.com; do
  pkill -f "uvicorn app.main"; pkill -x xray; sleep 1
  ADMIN_PASSWORD=ci-admin-pass ADMIN_PATH=admin COOKIE_SECURE=false SERVER_ADDR=127.0.0.1 \
  VLESS_PORT=4443 XRAY_BIN="$XRAY" DATA_DIR=/tmp/panel PANEL_URL=http://127.0.0.1:8000 \
  REALITY_DEST=$dest:443 REALITY_SNI=$dest nohup uvicorn app.main:run --factory --port 8000 > /tmp/p2.log 2>&1 &
  for i in $(seq 30); do curl -fs localhost:8000/healthz | grep -q '"xray":true' && break; sleep 1; done
  for v in 1.11.15 1.12.25 1.13.21 1.14.4; do
    python - "$dest" <<'PY'
import json, sys
p = json.load(open("/tmp/profile.json"))["server"]
cfg = {"log": {"level": "error"},
       "inbounds": [{"type": "mixed", "listen": "127.0.0.1", "listen_port": 2080}],
       "outbounds": [{"type": "vless", "tag": "proxy", "server": p["host"], "server_port": p["port"],
                      "uuid": p["uuid"], "flow": p["flow"],
                      "tls": {"enabled": True, "server_name": sys.argv[1],
                              "utls": {"enabled": True, "fingerprint": "chrome"},
                              "reality": {"enabled": True, "public_key": p["public_key"], "short_id": p["short_id"]}}}]}
json.dump(cfg, open("/tmp/min.json", "w"))
PY
    SB=$(ls /tmp/sb-$v/*/sing-box)
    $SB run -c /tmp/min.json > /tmp/min-$v.log 2>&1 & P=$!
    for i in $(seq 20); do nc -z 127.0.0.1 2080 2>/dev/null && break; sleep 0.5; done
    if curl -fsS --max-time 15 -x socks5h://127.0.0.1:2080 https://www.cloudflare.com/cdn-cgi/trace >/dev/null 2>&1; then r=OK; else r="FAIL $(grep -m1 -o 'connection: .*' /tmp/min-$v.log | cut -c1-90)"; fi
    echo "MATRIX dest=$dest sing-box=$v: $r"
    kill $P; wait $P 2>/dev/null
  done
done
