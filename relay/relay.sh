#!/usr/bin/env bash
# Мост на российском VPS: пересылает TCP 80/443/8443 на основной сервер (Xray + панель).
# Ничего не расшифровывает и не хранит. Запуск от root на чистом Ubuntu/Debian:
#   bash relay.sh <IP основного сервера>
set -euo pipefail
TARGET=${1:?"Укажи IP основного сервера: bash relay.sh 1.2.3.4"}
[[ $TARGET =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $TARGET"; exit 1; }
PORTS="80, 443, 8443"
NFT_CONF=${NFT_CONF:-/etc/nftables.conf}
APPLY=${APPLY:-1}   # APPLY=0 — только записать правила (для тестов)

cat > "$NFT_CONF" <<NFT
#!/usr/sbin/nft -f
flush ruleset
table ip relay {
	chain prerouting {
		type nat hook prerouting priority dstnat; policy accept;
		tcp dport { $PORTS } dnat to $TARGET
	}
	chain postrouting {
		type nat hook postrouting priority srcnat; policy accept;
		ip daddr $TARGET tcp dport { $PORTS } masquerade
	}
	chain forward {
		type filter hook forward priority filter; policy accept;
		tcp flags syn tcp option maxseg size set rt mtu
	}
}
NFT

[ "$APPLY" = 1 ] || exit 0
[ "$(id -u)" = 0 ] || { echo "Запусти от root"; exit 1; }

command -v nft >/dev/null || { apt-get update -qq && apt-get install -y -qq nftables; }
cat > /etc/sysctl.d/99-relay.conf <<SYS
net.ipv4.ip_forward=1
net.core.default_qdisc=fq
net.ipv4.tcp_congestion_control=bbr
SYS
sysctl --system >/dev/null
if command -v ufw >/dev/null && ufw status | grep -q active; then
  sed -i 's/^DEFAULT_FORWARD_POLICY=.*/DEFAULT_FORWARD_POLICY="ACCEPT"/' /etc/default/ufw
  ufw allow 80/tcp; ufw allow 443/tcp; ufw allow 8443/tcp; ufw reload
fi
nft -f "$NFT_CONF"
systemctl enable nftables >/dev/null 2>&1 || true

echo
echo "Мост работает: $(curl -4 -fsS https://api.ipify.org 2>/dev/null || hostname -I | cut -d' ' -f1) -> $TARGET (порты $PORTS)"
