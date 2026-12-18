"""Российский выход: только выбранные сервисы (Mobile Legends, FACEIT) идут через московский сервер."""
from dataclasses import replace

import pytest

from app.xray import RealityKeys, build_config, vless_outbound

URL = ("vless://11111111-2222-3333-4444-555555555555@135.136.188.105:47500?security=reality"
       "&sni=www.microsoft.com&fp=chrome&pbk=Nk5ubHZ5i-mje3_cEzTwGPi08tDgfoH36PeVUZRcFVg&sid=abcd1234&type=tcp&flow=xtls-rprx-vision")


def test_no_ru_exit_by_default(settings):
    cfg = build_config([], settings, RealityKeys.generate())
    assert [o["tag"] for o in cfg["outbounds"]] == ["direct", "block"]
    assert all(r.get("outboundTag") != "ru-exit" for r in cfg["routing"]["rules"])


def test_ru_exit_routes_only_game_domains(settings):
    s = replace(settings, ru_exit=URL, ru_exit_domains="example-game.ru, ")
    cfg = build_config([], s, RealityKeys.generate())
    out = next(o for o in cfg["outbounds"] if o["tag"] == "ru-exit")
    vnext = out["settings"]["vnext"][0]
    assert vnext["address"] == "135.136.188.105" and vnext["port"] == 47500
    assert vnext["users"][0] == {"id": "11111111-2222-3333-4444-555555555555", "encryption": "none",
                                 "flow": "xtls-rprx-vision"}
    assert out["streamSettings"]["realitySettings"] == {"serverName": "www.microsoft.com", "fingerprint": "chrome",
                                                        "publicKey": "Nk5ubHZ5i-mje3_cEzTwGPi08tDgfoH36PeVUZRcFVg", "shortId": "abcd1234"}
    rule = cfg["routing"]["rules"][-1]
    assert rule["outboundTag"] == "ru-exit"
    for d in ("domain:mobilelegends.com", "domain:moonton.com", "domain:faceit.com", "domain:example-game.ru",
              "domain:sberbank.ru", "domain:tbank.ru", "domain:vtb.ru", "domain:nspk.ru", "domain:gosuslugi.ru"):
        assert d in rule["domain"]
    # блокировки локальных адресов и торрентов остаются первыми; по умолчанию — прямой выход из Риги
    assert cfg["routing"]["rules"][0]["outboundTag"] == "block" and cfg["outbounds"][0]["tag"] == "direct"


def test_bad_ru_exit_rejected():
    with pytest.raises(ValueError):
        vless_outbound("vless://x@host:1?security=none", "ru-exit")


def test_bad_ru_exit_does_not_break_vpn(settings):
    cfg = build_config([], replace(settings, ru_exit="vless://broken"), RealityKeys.generate())
    assert [o["tag"] for o in cfg["outbounds"]] == ["direct", "block"]


def test_glued_line_rejected():
    glued = URL + "RU_EXIT=" + URL  # строку вставили дважды
    with pytest.raises(ValueError):
        vless_outbound(glued, "ru-exit")


def test_xray_rejecting_ru_exit_falls_back_to_vpn_without_it(settings, tmp_path):
    from fastapi.testclient import TestClient
    from app.main import create_app
    from app.xray import NullRunner, XrayError

    class PickyRunner(NullRunner):  # как настоящий xray, который не принял выход
        def apply(self, config):
            if any(o.get("tag") == "ru-exit" for o in config["outbounds"]):
                raise XrayError("invalid xray config: ru-exit")
            return super().apply(config)

    runner = PickyRunner()
    app = create_app(replace(settings, ru_exit=URL), runner)
    with TestClient(app, base_url="https://vpn.test", follow_redirects=False) as c:
        assert runner.applied, "xray должен запуститься без российского выхода"
        assert all(o["tag"] != "ru-exit" for o in runner.applied[-1]["outbounds"])
        c.post("/adm/login", data={"username": settings.admin_user, "password": settings.admin_password})
        assert "ошибка — выключен, VPN работает без него" in c.get("/adm/status").text
