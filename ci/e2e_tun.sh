#!/usr/bin/env bash
# e2e через настоящий TUN, как на телефоне: конфиг из ConfigBuilder (tun-вход xray0) без изменений,
# кроме адреса сервера. Клиент живёт в network namespace "cl", весь его трафик идёт в xray0,
# к серверу (хост, 10.9.0.1:4443) — напрямую по veth. Проверяем DNS по UDP, TCP по IP и сайт по имени.
# Требует root. Аргумент: xray-клиент (то же ядро, что в приложении). Панель/сервер уже запущены (ci/e2e.sh).
set -uo pipefail
CLIENT=$1
cleanup() { pkill -f "tun.json" 2>/dev/null; ip netns del cl 2>/dev/null; ip link del vh0 2>/dev/null; rm -rf /etc/netns/cl; }
trap cleanup EXIT
cleanup

ip netns add cl
ip link add vh0 type veth peer name vc0 netns cl
ip addr add 10.9.0.1/24 dev vh0 && ip link set vh0 up
ip -n cl addr add 10.9.0.2/24 dev vc0 && ip -n cl link set vc0 up && ip -n cl link set lo up
mkdir -p /etc/netns/cl && echo "nameserver 1.1.1.1" > /etc/netns/cl/resolv.conf

python3 - <<'PY'
import json
c = json.load(open("/tmp/app-config.json"))
c["outbounds"][0]["settings"]["vnext"][0]["address"] = "10.9.0.1"
c["log"] = {"loglevel": "info"}
json.dump(c, open("/tmp/tun.json", "w"), indent=2)
PY
ip netns exec cl "$CLIENT" run -c /tmp/tun.json > /tmp/tun.log 2>&1 &
for i in $(seq 20); do ip -n cl link show xray0 >/dev/null 2>&1 && break; sleep 0.5; done
ip -n cl addr add 172.19.0.1/30 dev xray0 && ip -n cl link set xray0 up
ip -n cl route add default dev xray0        # как VpnService: весь трафик в TUN
sleep 1

dns=0; ip netns exec cl dig +time=5 +tries=2 @1.1.1.1 www.cloudflare.com A | grep -q "ANSWER SECTION" && dns=1
tcp=0; ip netns exec cl curl -fsS -m 20 https://1.1.1.1/cdn-cgi/trace | grep -q '^ip=' && tcp=1
web=0; ip netns exec cl curl -fsS -m 20 -o /dev/null https://www.cloudflare.com/ && web=1
big=0; n=$(ip netns exec cl curl -fsS -m 30 -o /dev/null -w '%{size_download}' https://speed.cloudflare.com/__down?bytes=5000000); [ "${n:-0}" -ge 5000000 ] && big=1

echo "===== client (tun)"; tail -n 25 /tmp/tun.log
echo "RESULT TUN: dns_udp=$dns tcp_by_ip=$tcp web_by_name=$web download_5mb=$big"
[ $dns = 1 ] && [ $tcp = 1 ] && [ $web = 1 ] && [ $big = 1 ]
