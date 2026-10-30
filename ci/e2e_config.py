"""Конфиг приложения (Xray, TUN) -> тот же конфиг с SOCKS-входом для e2e-проверки туннеля в CI.
usage: e2e_config.py in.json out.json [--break-uuid] [--fp=chrome]"""
import json
import sys
import uuid

cfg = json.load(open(sys.argv[1]))
tun = cfg["inbounds"][0]
cfg["inbounds"] = [{"tag": "socks-in", "listen": "127.0.0.1", "port": 2080, "protocol": "socks",
                    "settings": {"udp": True}, "sniffing": tun["sniffing"]}]
cfg["log"] = {"loglevel": "debug"}
for a in sys.argv:
    if a.startswith("--fp="):
        cfg["outbounds"][0]["streamSettings"]["realitySettings"]["fingerprint"] = a[5:]
if "--break-uuid" in sys.argv:
    cfg["outbounds"][0]["settings"]["vnext"][0]["users"][0]["id"] = str(uuid.uuid4())
json.dump(cfg, open(sys.argv[2], "w"), indent=2)
