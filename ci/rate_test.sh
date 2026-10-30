#!/usr/bin/env bash
# Тест relay/rate.sh: мост в netns, лимит 5mbit на интерфейсе к клиенту.
# Ожидаем: 1 поток ≈ 5 Мбит/с, каждый из 3 потоков ≈ 5, без лимита — заметно больше. Требует root.
set -euo pipefail
cleanup() { for n in client relay target; do ip netns del $n 2>/dev/null || true; done; kill $(jobs -p) 2>/dev/null || true; }
trap cleanup EXIT; cleanup
for n in client relay target; do ip netns add $n; ip -n $n link set lo up; done
ip link add c0 netns client type veth peer name r0 netns relay
ip link add r1 netns relay type veth peer name t0 netns target
ip -n client addr add 10.0.1.2/24 dev c0; ip -n client link set c0 up
ip -n relay addr add 10.0.1.1/24 dev r0; ip -n relay link set r0 up
ip -n relay addr add 10.0.2.1/24 dev r1; ip -n relay link set r1 up
ip -n target addr add 10.0.2.2/24 dev t0; ip -n target link set t0 up
ip -n client route add default via 10.0.1.1
ip netns exec relay sysctl -qw net.ipv4.ip_forward=1
D=$(dirname "$0")/..
APPLY=0 NFT_CONF=/tmp/relay.nft bash "$D/relay/relay.sh" 10.0.2.2 9443
ip netns exec relay nft -f /tmp/relay.nft
mkdir -p /tmp/www && head -c 30000000 /dev/urandom > /tmp/www/big.bin
(cd /tmp/www && ip netns exec target python3 -m http.server 9443 --bind 10.0.2.2 >/dev/null 2>&1 &)
sleep 1
mbps() { { ip netns exec client curl -s -o /dev/null -m 6 -w '%{speed_download}' http://10.0.1.1:9443/big.bin || true; } | awk '{printf "%.1f", $1*8/1e6}'; }  # -m 6 обрывает загрузку специально

ip netns exec relay env APPLY=0 IF=r0 bash "$D/relay/rate.sh" 5mbit
one=$(mbps)
for i in 1 2 3; do mbps > /tmp/s$i & done; wait
three="$(cat /tmp/s1) $(cat /tmp/s2) $(cat /tmp/s3)"
ip netns exec relay env APPLY=0 IF=r0 bash "$D/relay/rate.sh" off
free=$(mbps)
echo "RATE: limit=5mbit one=$one three=[$three] no_limit=$free"
python3 - "$one" "$free" $three <<'PY'
import sys
one, free, *three = map(float, sys.argv[1:])
ok = 3.5 <= one <= 6.5 and all(3.0 <= x <= 6.5 for x in three) and free > 20
print("RATE OK" if ok else "RATE FAIL"); sys.exit(0 if ok else 1)
PY
