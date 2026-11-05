#!/usr/bin/env bash
# Мост на российском VPS: пересылает TCP 80/443/8443 на основной сервер (Xray + панель).
# Ничего не расшифровывает и не хранит. Запуск от root на чистом Ubuntu/Debian:
#   bash relay.sh <IP основного сервера> [порты...]   (по умолчанию 80 443 8443; 80 нужен для сертификата)
set -euo pipefail
TARGET=${1:?"Укажи IP основного сервера: bash relay.sh 1.2.3.4 [порты...]"}
[[ $TARGET =~ ^[0-9]{1,3}(\.[0-9]{1,3}){3}$ ]] || { echo "Неверный IP: $TARGET"; exit 1; }
shift
LIST=("${@:-80 443 8443}")
LIST=(${LIST[*]})
for p in "${LIST[@]}"; do
  [[ $p =~ ^[0-9]+$ ]] && [ "$p" -ge 1 ] && [ "$p" -le 65535 ] || { echo "Неверный порт: $p"; exit 1; }
done
[[ " ${LIST[*]} " == *" 80 "* ]] || LIST=(80 "${LIST[@]}")
PORTS=$(IFS=,; echo "${LIST[*]}" | sed 's/,/, /g')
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
# таблица соединений моста: по умолчанию на 700 МБ RAM всего ~6000 — спидтест и сотни соединений её забивают,
# и тогда новые соединения молча теряются («всё по нулям»). 65536 записей ≈ 20 МБ памяти.
net.netfilter.nf_conntrack_max=65536
# мёртвые соединения (телефон ушёл из сети) держим 2 часа, а не 5 суток
net.netfilter.nf_conntrack_tcp_timeout_established=7200
SYS
modprobe nf_conntrack 2>/dev/null || true
sysctl --system >/dev/null
if command -v ufw >/dev/null && ufw status | grep -q active; then
  sed -i 's/^DEFAULT_FORWARD_POLICY=.*/DEFAULT_FORWARD_POLICY="ACCEPT"/' /etc/default/ufw
  for p in "${LIST[@]}"; do ufw allow "$p/tcp"; done; ufw reload
fi
nft -f "$NFT_CONF"
systemctl enable nftables >/dev/null 2>&1 || true

echo
echo "Мост работает: $(curl -4 -fsS https://api.ipify.org 2>/dev/null || hostname -I | cut -d' ' -f1) -> $TARGET (порты $PORTS)"
