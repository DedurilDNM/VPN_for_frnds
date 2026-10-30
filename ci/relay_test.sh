#!/usr/bin/env bash
# Тест relay/relay.sh в network namespaces: client(10.0.1.2) -> relay(10.0.1.1|10.0.2.1) -> target(10.0.2.2).
# Требует root. Проверяет: порты 80/443/8443 доходят до target, остальные (22) — нет, target видит IP моста.
set -euo pipefail
cleanup() { for n in client relay target; do ip netns del $n 2>/dev/null || true; done; kill $(jobs -p) 2>/dev/null || true; }
trap cleanup EXIT
cleanup
command -v nft >/dev/null || apt-get install -y -qq nftables

for n in client relay target; do ip netns add $n; ip -n $n link set lo up; done
ip link add c0 netns client type veth peer name r0 netns relay
ip link add r1 netns relay type veth peer name t0 netns target
ip -n client addr add 10.0.1.2/24 dev c0; ip -n client link set c0 up
ip -n relay addr add 10.0.1.1/24 dev r0; ip -n relay link set r0 up
ip -n relay addr add 10.0.2.1/24 dev r1; ip -n relay link set r1 up
ip -n target addr add 10.0.2.2/24 dev t0; ip -n target link set t0 up
ip -n client route add default via 10.0.1.1
ip netns exec relay sysctl -qw net.ipv4.ip_forward=1

PORTS=${PORTS:-"80 443 8443"}   # что пересылать (как аргументы relay.sh)
APPLY=0 NFT_CONF=/tmp/relay.nft bash "$(dirname "$0")/../relay/relay.sh" 10.0.2.2 $PORTS
ip netns exec relay nft -f /tmp/relay.nft

# target: на каждом порту отвечает своим номером и IP клиента, которого видит
for p in $PORTS 22; do
  ip netns exec target python3 -c "
import http.server, sys
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        b = f'port=$p from={self.client_address[0]}'.encode()
        self.send_response(200); self.end_headers(); self.wfile.write(b)
    def log_message(self, *a): pass
http.server.HTTPServer(('10.0.2.2', $p), H).serve_forever()" &
done
sleep 1

fail=0
for p in $PORTS; do
  r=$(ip netns exec client curl -s -m 5 "http://10.0.1.1:$p/" || true)
  echo "port $p -> '$r'"
  [ "$r" = "port=$p from=10.0.2.1" ] || fail=1   # дошло и target видит адрес моста (masquerade)
done
r=$(ip netns exec client curl -s -m 3 "http://10.0.1.1:22/" || true)
echo "port 22 -> '${r:-<no answer>}'"
[ -z "$r" ] || fail=1                              # SSH моста не пересылается
[ $fail = 0 ] && echo "RELAY OK" || { echo "RELAY FAIL"; exit 1; }
