"""Запасной вход для «белых списков»: второй inbound с другой маской, те же ключи; по умолчанию выключен."""
import base64
from dataclasses import replace
from urllib.parse import parse_qs, unquote, urlsplit

import pytest

from app import links
from app.config import Settings
from app.xray import RealityKeys, build_config


def make_user(app):
    return app.state.db.create_user("friend1", "pass123", None, "")


def test_off_by_default(app, settings):
    keys = RealityKeys.generate()
    u = make_user(app)
    assert [i["tag"] for i in build_config([u], settings, keys)["inbounds"]] == ["vless-reality"]
    assert len(base64.b64decode(links.sub_body(u, settings, keys)).decode().split("\n")) == 1


def test_second_inbound_shares_clients(app, settings):
    keys = RealityKeys.generate()
    u = make_user(app)
    before = build_config([u], settings, keys)["inbounds"][0]
    s = replace(settings, vless_port=47443, mask_sni="max.ru")
    main, mask = build_config([u], s, keys)["inbounds"]
    assert main == {**before, "port": 47443}  # основной вход не меняется
    assert mask["port"] == 443 and mask["settings"] == main["settings"]
    r = mask["streamSettings"]["realitySettings"]
    assert r["serverNames"] == ["max.ru"] and r["dest"] == "max.ru:443"
    assert r["privateKey"] == main["streamSettings"]["realitySettings"]["privateKey"]
    custom = build_config([u], replace(s, mask_dest="10.66.0.1:8444"), keys)["inbounds"][1]
    assert custom["streamSettings"]["realitySettings"]["dest"] == "10.66.0.1:8444"


def test_subscription_has_both_links(app, settings):
    keys = RealityKeys.generate()
    u = make_user(app)
    s = replace(settings, vless_port=47443, mask_sni="max.ru")
    main, mask = map(urlsplit, base64.b64decode(links.sub_body(u, s, keys)).decode().split("\n"))
    assert main.port == 47443 and mask.port == 443 and main.username == mask.username == u.uuid
    a, b = parse_qs(main.query), parse_qs(mask.query)
    assert b["sni"] == ["max.ru"] and {k: v for k, v in a.items() if k != "sni"} == {k: v for k, v in b.items() if k != "sni"}
    assert unquote(mask.fragment).endswith("белые списки")


def test_same_port_rejected(monkeypatch):
    for k, v in {"ADMIN_PASSWORD": "x" * 10, "MASK_SNI": "max.ru", "MASK_PORT": "443", "VLESS_PORT": "443"}.items():
        monkeypatch.setenv(k, v)
    with pytest.raises(RuntimeError):
        Settings.from_env()
