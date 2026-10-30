#!/usr/bin/env python3
"""Нагрузочный тест VPN: N «пользователей» одновременно качают через настоящий туннель.

Запуск (на московском мосте или любом сервере с Linux):
  python3 tools/loadtest.py --panel https://217.60.1.14:9443 --insecure --user loadtest --password ... \
      --server 217.60.1.14 --xray ./xray
(на самом мосте его собственный IP не пробрасывается — поэтому панель и сервер по IP основного)

Клиентский конфиг — как в Android-приложении (ConfigBuilder.kt): Reality, XHTTP/TCP, отпечаток из профиля,
фрагментация ClientHello. Только stdlib + curl + бинарь xray.
"""
import argparse
import json
import os
import ssl
import statistics
import subprocess
import sys
import tempfile
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

SOCKS = "127.0.0.1:10808"


def fetch_profile(panel: str, user: str, password: str, insecure: bool = False) -> dict:
    req = urllib.request.Request(
        panel.rstrip("/") + "/api/login",
        data=json.dumps({"username": user, "password": password}).encode(),
        headers={"Content-Type": "application/json"},
    )
    ctx = ssl.create_default_context()
    if insecure:  # панель по IP основного сервера (на нём сертификат для IP моста)
        ctx.check_hostname, ctx.verify_mode = False, ssl.CERT_NONE
    with urllib.request.urlopen(req, timeout=20, context=ctx) as r:
        p = json.load(r)["profile"]
    if not p["active"] or not p["server"]:
        sys.exit("Пользователь неактивен")
    return p["server"]


def client_config(s: dict, server_override: str | None) -> dict:
    """Повторяет ConfigBuilder.kt, но вход — SOCKS вместо TUN."""
    user = {"id": s["uuid"], "encryption": "none"}
    if s.get("flow"):
        user["flow"] = s["flow"]
    stream = {
        "network": s.get("network", "tcp"), "security": "reality",
        "realitySettings": {"serverName": s["sni"], "fingerprint": s["fingerprint"],
                            "publicKey": s["public_key"], "shortId": s["short_id"]},
        "sockopt": {"dialerProxy": "fragment"},
    }
    if stream["network"] == "xhttp":
        stream["xhttpSettings"] = {"path": s["path"], "mode": "auto"}
    return {
        "log": {"loglevel": "warning"},
        "inbounds": [{"listen": "127.0.0.1", "port": int(SOCKS.split(":")[1]), "protocol": "socks",
                      "settings": {"udp": True}}],
        "outbounds": [
            {"tag": "proxy", "protocol": "vless", "streamSettings": stream,
             "settings": {"vnext": [{"address": server_override or s["host"], "port": s["port"], "users": [user]}]}},
            {"tag": "fragment", "protocol": "freedom",
             "settings": {"fragment": {"packets": "tlshello", "length": "100-200", "interval": "10-20"}}},
        ],
    }


def curl(url: str, max_time: float) -> tuple[int, float, float, int]:
    """-> (байт, секунд всего, секунд до первого байта, HTTP-код; 0 — не ответил)"""
    out = subprocess.run(
        ["curl", "-s", "-o", "/dev/null", "-x", f"socks5h://{SOCKS}", "-m", str(max_time),
         "-w", "%{size_download} %{time_total} %{time_starttransfer} %{http_code}", url],
        capture_output=True, text=True)
    try:
        size, total, ttfb, code = out.stdout.split()
        return int(size), float(total), float(ttfb), int(code)
    except ValueError:
        return 0, max_time, max_time, 0


def run_step(n: int, url: str, seconds: float, probe: str) -> dict:
    with ThreadPoolExecutor(n + 1) as pool:
        downloads = [pool.submit(curl, url, seconds) for _ in range(n)]
        time.sleep(min(3, seconds / 3))  # латентность меряем, когда загрузки уже идут
        lat = [r[2] if r[3] else 10.0 for r in (curl(probe, 10) for _ in range(5))]
        res = [f.result() for f in downloads]
    total_bytes = sum(r[0] for r in res)
    wall = max(r[1] for r in res) or seconds
    per_user = [r[0] * 8 / 1e6 / r[1] for r in res if r[1] > 0]
    return {
        "n": n,
        "total_mbps": total_bytes * 8 / 1e6 / wall,
        "per_user_min": min(per_user) if per_user else 0,
        "per_user_med": statistics.median(per_user) if per_user else 0,
        "latency_med_ms": statistics.median(lat) * 1000,
        "latency_max_ms": max(lat) * 1000,
        "failed": sum(1 for r in res if r[0] == 0),
    }


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--panel", required=True)
    ap.add_argument("--user", required=True)
    ap.add_argument("--password", required=True)
    ap.add_argument("--xray", default="./xray")
    ap.add_argument("--server", help="IP Xray-сервера (если клиент запущен на самом мосте)")
    ap.add_argument("--insecure", action="store_true", help="не проверять сертификат панели")
    ap.add_argument("--steps", default="1,3,5,10,20,30")
    ap.add_argument("--seconds", type=float, default=15)
    ap.add_argument("--url", default="https://speed.cloudflare.com/__down?bytes=100000000")
    ap.add_argument("--probe", default="https://www.google.com/generate_204")
    a = ap.parse_args()

    cfg = client_config(fetch_profile(a.panel, a.user, a.password, a.insecure), a.server)
    path = os.path.join(tempfile.mkdtemp(), "client.json")
    json.dump(cfg, open(path, "w"))
    xray = subprocess.Popen([a.xray, "run", "-c", path], stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT)
    try:
        time.sleep(2)
        if not any(curl(a.probe, 15)[3] for _ in range(3)):
            sys.exit("Туннель не поднялся: проверь логин/пароль и --server")
        print(f"{'польз.':>6} {'всего Мбит/с':>13} {'на 1 мин/мед':>14} {'отклик мед/макс мс':>20} {'ошибок':>7}")
        rows = []
        for n in [int(x) for x in a.steps.split(",")]:
            r = run_step(n, a.url, a.seconds, a.probe)
            rows.append(r)
            print(f"{r['n']:>6} {r['total_mbps']:>13.1f} {r['per_user_min']:>6.1f}/{r['per_user_med']:<7.1f}"
                  f" {r['latency_med_ms']:>9.0f}/{r['latency_max_ms']:<10.0f} {r['failed']:>7}", flush=True)
        peak = max(r["total_mbps"] for r in rows)
        print(f"\nПотолок канала: ~{peak:.0f} Мбит/с.")
        print("Оценка одновременно активных: видео 720p (~3 Мбит/с) — "
              f"{int(peak // 3)}, соцсети/сайты (~1 Мбит/с в среднем) — {int(peak // 1)}.")
        print("Пользователей в панели можно в 3–5 раз больше: одновременно активны не все.")
        json.dump(rows, open("loadtest.json", "w"), indent=2)
    finally:
        xray.terminate()


if __name__ == "__main__":
    main()
