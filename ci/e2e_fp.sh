#!/usr/bin/env bash
# Диагностика: какие uTLS-отпечатки проходят Reality на данном xray ($1). Панель уже должна быть запущена ci/e2e.sh.
XRAY=$1
for fp in chrome firefox safari ios edge 360 qq random randomized android; do
  python ci/e2e_config.py /tmp/app-config.json /tmp/fp.json --fp=$fp
  /tmp/sing-box-cli run -c /tmp/fp.json > /tmp/fp-$fp.log 2>&1 &
  SB=$!
  for i in $(seq 20); do nc -z 127.0.0.1 2080 && break; sleep 0.5; done
  if curl -fsS --max-time 15 -x socks5h://127.0.0.1:2080 https://www.cloudflare.com/cdn-cgi/trace >/dev/null 2>&1; then r=OK; else r="FAIL $(grep -m1 -o 'ERROR.*' /tmp/fp-$fp.log | cut -c1-120)"; fi
  echo "FP $("$XRAY" version | head -1 | cut -d' ' -f2) $fp: $r"
  kill $SB; wait $SB 2>/dev/null
done
