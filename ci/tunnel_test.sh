#!/usr/bin/env bash
# Тест relay/tunnel.sh + relay.sh в network namespaces, как в жизни: прямой TCP из «Москвы» в «Ригу» режется,
# UDP проходит. client(10.0.1.2) -> msk(10.0.1.1 | 10.0.2.1) ==UDP WireGuard==> riga(10.0.2.2), сервисы Риги на :9443 и :47443.
# Требует root и модуль wireguard. Проверяет: через мост и туннель доходят 9443 и 47443, Рига видит адрес моста в туннеле.
set -euo pipefail
cleanup() { for n in client msk riga; do ip netns del $n 2>/dev/null || true; done; kill $(jobs -p) 2>/dev/null || true; rm -rf /tmp/wg-msk /tmp/wg-riga /tmp/awg-msk /tmp/awg-riga; }
trap cleanup EXIT
cleanup
command -v wg >/dev/null || apt-get install -y -qq wireguard-tools
command -v nft >/dev/null || apt-get install -y -qq nftables
HERE=$(dirname "$0")

for n in client msk riga; do ip netns add $n; ip -n $n link set lo up; done
ip link add c0 netns client type veth peer name m0 netns msk
ip link add m1 netns msk type veth peer name r0 netns riga
ip -n client addr add 10.0.1.2/24 dev c0; ip -n client link set c0 up
ip -n msk addr add 10.0.1.1/24 dev m0; ip -n msk link set m0 up
ip -n msk addr add 10.0.2.1/24 dev m1; ip -n msk link set m1 up
ip -n riga addr add 10.0.2.2/24 dev r0; ip -n riga link set r0 up
ip -n client route add default via 10.0.1.1
ip netns exec msk sysctl -qw net.ipv4.ip_forward=1
# «блокировка»: на пути Москва -> Рига новые TCP-подключения к публичному IP Риги режутся, UDP проходит
ip netns exec riga nft -f - <<'N'
table inet block {
	chain input {
		type filter hook input priority 0; policy accept;
		iifname "r0" tcp flags syn drop
	}
}
N

# ключи и конфиги через tunnel.sh (APPLY=0 — без systemd), интерфейсы поднимаем вручную
for side in msk riga; do KIND=wg CONF_DIR=/tmp/wg-$side APPLY=0 bash "$HERE/../relay/tunnel.sh" key >/dev/null; done
MSK_PUB=$(wg pubkey < /tmp/wg-msk/wg0.key); RIGA_PUB=$(wg pubkey < /tmp/wg-riga/wg0.key)
KIND=wg CONF_DIR=/tmp/wg-riga APPLY=0 bash "$HERE/../relay/tunnel.sh" riga "$MSK_PUB"
KIND=wg CONF_DIR=/tmp/wg-msk APPLY=0 bash "$HERE/../relay/tunnel.sh" msk "$RIGA_PUB" 10.0.2.2
grep -q "Endpoint = 10.0.2.2:51821" /tmp/wg-msk/wg0.conf
# AmneziaWG-конфиг: маскировка на месте и одинаковая на обеих сторонах
for side in msk riga; do mkdir -p /tmp/awg-$side; cp /tmp/wg-$side/wg0.key /tmp/awg-$side/awg0.key; done
KIND=awg CONF_DIR=/tmp/awg-riga APPLY=0 bash "$HERE/../relay/tunnel.sh" riga "$MSK_PUB" >/dev/null
KIND=awg CONF_DIR=/tmp/awg-msk APPLY=0 bash "$HERE/../relay/tunnel.sh" msk "$RIGA_PUB" 10.0.2.2 >/dev/null
[ "$(grep -E '^(S1|S2|H[1-4]) =' /tmp/awg-msk/awg0.conf)" = "$(grep -E '^(S1|S2|H[1-4]) =' /tmp/awg-riga/awg0.conf)" ]
grep -q '^H4 = ' /tmp/awg-msk/awg0.conf
[ "$(stat -c %a /tmp/wg-msk/wg0.conf)" = 600 ]
! KIND=wg CONF_DIR=/tmp/wg-msk APPLY=0 bash "$HERE/../relay/tunnel.sh" msk "bad-key" 10.0.2.2 >/dev/null 2>&1
for side in msk riga; do
  addr=$(awk -F' = ' '/^Address/{print $2}' /tmp/wg-$side/wg0.conf)
  ip -n $side link add wg0 type wireguard
  ip netns exec $side wg setconf wg0 <(wg-quick strip /tmp/wg-$side/wg0.conf)
  ip -n $side addr add "$addr" dev wg0; ip -n $side link set wg0 up
done
ip netns exec msk ping -c 2 -W 2 10.66.0.2 >/dev/null && echo "tunnel ping OK"

# мост через туннель
APPLY=0 NFT_CONF=/tmp/relay-tun.nft bash "$HERE/../relay/relay.sh" 10.66.0.2 47443 9443
ip netns exec msk nft -f /tmp/relay-tun.nft
for p in 9443 47443; do
  ip netns exec riga python3 -c "
import http.server
class H(http.server.BaseHTTPRequestHandler):
    def do_GET(self):
        b = f'port=$p from={self.client_address[0]}'.encode(); self.send_response(200); self.end_headers(); self.wfile.write(b)
    def log_message(self, *a): pass
http.server.HTTPServer(('0.0.0.0', $p), H).serve_forever()" &
done
sleep 1
fail=0
r=$(ip netns exec msk curl -s -m 3 http://10.0.2.2:9443/ || true)
echo "direct TCP msk->riga -> '${r:-<blocked>}'"; [ -z "$r" ] || fail=1   # без туннеля не доходит
for p in 9443 47443; do
  r=$(ip netns exec client curl -s -m 5 "http://10.0.1.1:$p/" || true)
  echo "client -> relay:$p -> '$r'"
  [ "$r" = "port=$p from=10.66.0.1" ] || fail=1
done
# большая передача: MTU туннеля меньше, MSS должен подстроиться
python3 -c "print('x'*2000000)" > /tmp/big.txt
ip netns exec riga python3 -m http.server 47444 --bind 0.0.0.0 --directory /tmp >/dev/null 2>&1 &
sleep 1
APPLY=0 NFT_CONF=/tmp/relay-tun.nft bash "$HERE/../relay/relay.sh" 10.66.0.2 47443 9443 47444 >/dev/null; ip netns exec msk nft -f /tmp/relay-tun.nft
n=$(ip netns exec client curl -s -m 10 http://10.0.1.1:47444/big.txt | wc -c)
echo "2 MB through relay+tunnel: $n bytes"; [ "$n" -ge 2000000 ] || fail=1
[ $fail = 0 ] && echo "TUNNEL OK" || { echo "TUNNEL FAIL"; exit 1; }
