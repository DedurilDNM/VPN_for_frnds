"""Превращает конфиг приложения (TUN) в конфиг с SOCKS-входом для e2e-проверки туннеля в CI.
usage: e2e_config.py in.json out.json [--break-uuid] [--fp=chrome]"""
import json
import sys
import uuid

cfg = json.load(open(sys.argv[1]))
cfg["inbounds"] = [{"type": "mixed", "tag": "mixed-in", "listen": "127.0.0.1", "listen_port": 2080}]
cfg["route"].pop("auto_detect_interface", None)
cfg["log"] = {"level": "debug", "timestamp": True}
for a in sys.argv:
    if a.startswith("--fp="):
        cfg["outbounds"][0]["tls"]["utls"]["fingerprint"] = a[5:]
if "--break-uuid" in sys.argv:
    cfg["outbounds"][0]["uuid"] = str(uuid.uuid4())
json.dump(cfg, open(sys.argv[2], "w"), indent=2)
