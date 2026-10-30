#!/usr/bin/env bash
# Диагностика Reality: кто из клиентов проходит к серверу панели (xray $1 уже запущен через e2e.sh).
XRAY=$1
P=/tmp/profile.json
probe() {  # $1 name, $2 port
  for i in $(seq 20); do nc -z 127.0.0.1 $2 2>/dev/null && break; sleep 0.5; done
  if curl -fsS --max-time 15 -x socks5h://127.0.0.1:$2 https://www.cloudflare.com/cdn-cgi/trace >/dev/null 2>&1; then echo "DIAG $1: OK"; else echo "DIAG $1: FAIL"; fi
}
# a) xray как клиент
python - <<PY
import json
p = json.load(open("$P"))["server"]
cfg = {"log": {"loglevel": "debug"},
       "inbounds": [{"listen": "127.0.0.1", "port": 2081, "protocol": "socks", "settings": {"udp": False}}],
       "outbounds": [{"protocol": "vless", "settings": {"vnext": [{"address": p["host"], "port": p["port"],
           "users": [{"id": p["uuid"], "encryption": "none", "flow": p["flow"]}]}]},
           "streamSettings": {"network": "tcp", "security": "reality", "realitySettings": {
               "serverName": p["sni"], "fingerprint": "chrome", "publicKey": p["public_key"], "shortId": p["short_id"]}}}]}
json.dump(cfg, open("/tmp/xc.json", "w"), indent=2)
PY
"$XRAY" run -c /tmp/xc.json > /tmp/xc.log 2>&1 & X=$!
probe xray-client 2081; kill $X; tail -n 15 /tmp/xc.log
# b) официальный sing-box 1.11.15
mkdir -p /tmp/sbo && curl -fsSL https://github.com/SagerNet/sing-box/releases/download/v1.11.15/sing-box-1.11.15-linux-amd64.tar.gz | tar xz -C /tmp/sbo
SBO=$(ls /tmp/sbo/*/sing-box)
python ci/e2e_config.py /tmp/app-config.json /tmp/socks.json
$SBO run -c /tmp/socks.json > /tmp/sbo.log 2>&1 & S=$!
probe official-sing-box-1.11.15 2080; kill $S; wait $S 2>/dev/null; grep -m3 ERROR /tmp/sbo.log
# c) наша сборка
/tmp/sing-box-cli run -c /tmp/socks.json > /tmp/sbc.log 2>&1 & S=$!
probe our-sing-box 2080; kill $S; wait $S 2>/dev/null; grep -m3 ERROR /tmp/sbc.log
/tmp/sing-box-cli version | head -3
