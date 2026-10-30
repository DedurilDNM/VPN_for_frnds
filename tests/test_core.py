import base64
import json
import time
from urllib.parse import parse_qs, urlsplit

from app.db import DB, UserExists
from app.links import deep_links, sub_body, sub_headers, vless_link
from app.security import RateLimiter, generate_password, hash_password, verify_password
from app.xray import RealityKeys, build_config


def test_password_hash_roundtrip():
    h = hash_password("secret1")
    assert h.startswith("scrypt$") and "secret1" not in h
    assert verify_password("secret1", h)
    assert not verify_password("secret2", h)
    assert not verify_password("x", "garbage")
    assert hash_password("a") != hash_password("a")  # соль


def test_generate_password():
    p = generate_password()
    assert len(p) == 10 and p.isalnum()


def test_rate_limiter():
    rl = RateLimiter(limit=2, window=60)
    assert rl.hit("k") and rl.hit("k") and not rl.hit("k")
    assert rl.hit("other")
    rl.reset("k")
    assert rl.hit("k")


def test_db_crud(tmp_path):
    db = DB(tmp_path / "t.db")
    u = db.create_user("Vasya", "pass123", days=30, note="n")
    assert u.enabled and u.expires_at > time.time() and u.is_active()
    try:
        db.create_user("vasya", "x")  # без учёта регистра
        assert False
    except UserExists:
        pass
    assert db.authenticate("vasya", "pass123").id == u.id
    assert db.authenticate("vasya", "wrong") is None
    assert db.authenticate("nobody", "x") is None

    old_uuid, old_token = u.uuid, u.sub_token
    db.rotate(u.id)
    u2 = db.get(u.id)
    assert u2.uuid != old_uuid and u2.sub_token != old_token
    assert db.by_token(old_token) is None and db.by_token(u2.sub_token).id == u.id

    db.set_enabled(u.id, False)
    assert not db.get(u.id).is_active()
    db.set_enabled(u.id, True)
    db.set_expiry(u.id, None)
    assert db.get(u.id).expires_at is None
    db.set_password(u.id, "newpass")
    assert db.authenticate("vasya", "newpass")
    db.delete(u.id)
    assert db.list() == []


def test_expired_user_inactive(tmp_path):
    db = DB(tmp_path / "t.db")
    u = db.create_user("a1b", "pass123", days=1)
    assert not u.is_active(now=time.time() + 2 * 86400)


def test_reality_keys(tmp_path):
    k = RealityKeys.load_or_create(tmp_path / "r.json")
    assert RealityKeys.load_or_create(tmp_path / "r.json") == k  # стабильны между перезапусками
    for v in (k.private_key, k.public_key):
        assert len(base64.urlsafe_b64decode(v + "=")) == 32
    assert len(bytes.fromhex(k.short_id)) == 8
    assert (tmp_path / "r.json").stat().st_mode & 0o777 == 0o600


def test_build_config_only_active(tmp_path, settings):
    db = DB(tmp_path / "t.db")
    a = db.create_user("active", "pass123")
    b = db.create_user("disabled", "pass123")
    db.set_enabled(b.id, False)
    c = db.create_user("expired", "pass123", days=1)
    db._q("UPDATE users SET expires_at=1 WHERE id=?", (c.id,))
    keys = RealityKeys.generate()
    cfg = build_config(db.list(), settings, keys)
    json.dumps(cfg)
    inb = cfg["inbounds"][0]
    assert inb["port"] == 443 and inb["protocol"] == "vless"
    assert [x["id"] for x in inb["settings"]["clients"]] == [a.uuid]
    assert "flow" not in inb["settings"]["clients"][0]  # Vision только для RAW/TCP
    ss = inb["streamSettings"]
    assert ss["network"] == "xhttp" and ss["xhttpSettings"] == {"path": f"/{keys.short_id}", "mode": "auto"}
    rs = ss["realitySettings"]
    assert rs["privateKey"] == keys.private_key and rs["shortIds"] == [keys.short_id]
    assert rs["serverNames"] == [settings.reality_sni]


def test_vless_link_and_sub(tmp_path, settings):
    db = DB(tmp_path / "t.db")
    u = db.create_user("petya", "pass123", days=10)
    keys = RealityKeys.generate()
    link = vless_link(u, settings, keys)
    p = urlsplit(link)
    assert p.scheme == "vless" and p.username == u.uuid
    assert p.hostname == "1.2.3.4" and p.port == 443
    q = {k: v[0] for k, v in parse_qs(p.query).items()}
    assert q == {"encryption": "none", "security": "reality", "sni": settings.reality_sni,
                 "fp": "firefox", "pbk": keys.public_key, "sid": keys.short_id,
                 "type": "xhttp", "path": f"/{keys.short_id}", "mode": "auto"}
    assert base64.b64decode(sub_body(u, settings, keys)).decode() == link
    h = sub_headers(u, settings)
    assert f"expire={u.expires_at}" in h["subscription-userinfo"]
    d = deep_links(u, settings)
    assert list(d)[0] == "Happ"  # основной клиент: ядро Xray
    assert d["Happ"] == f"happ://add/https://vpn.test/sub/{u.sub_token}"
    # клиенты на sing-box не проходят Reality у Xray >= 26.9.8 (нет X25519MLKEM768) — не предлагаем
    assert not {"Hiddify", "Streisand"} & set(d)


def test_rate_limiter_prunes_stale_keys():
    rl = RateLimiter(limit=1, window=0.01, max_keys=10)
    for i in range(50):
        rl.hit(f"k{i}")
    time.sleep(0.02)
    rl.hit("fresh")
    assert len(rl._hits) <= 10


def test_routing_blocks_private_targets_given_as_domain(tmp_path, settings):
    # IP-правило geoip:private не сработает для домена (localtest.me -> 127.0.0.1) без IPIfNonMatch
    cfg = build_config([], settings, RealityKeys.generate())
    assert cfg["routing"]["domainStrategy"] == "IPIfNonMatch"
    assert {"type": "field", "ip": ["geoip:private"], "outboundTag": "block"} in cfg["routing"]["rules"]


def test_tcp_vision_transport_still_supported(tmp_path, settings):
    settings.transport = "tcp"
    db = DB(tmp_path / "t.db")
    u = db.create_user("tcpuser", "pass123")
    keys = RealityKeys.generate()
    inb = build_config(db.list(), settings, keys)["inbounds"][0]
    assert inb["streamSettings"]["network"] == "tcp" and "xhttpSettings" not in inb["streamSettings"]
    assert inb["settings"]["clients"][0]["flow"] == "xtls-rprx-vision"
    q = {k: v[0] for k, v in parse_qs(urlsplit(vless_link(u, settings, keys)).query).items()}
    assert q["type"] == "tcp" and q["flow"] == "xtls-rprx-vision" and "path" not in q


def test_fingerprint_configurable(tmp_path, settings):
    settings.fingerprint = "firefox"
    db = DB(tmp_path / "t.db")
    u = db.create_user("fpuser", "pass123")
    keys = RealityKeys.generate()
    from app.links import profile
    assert profile(u, settings, keys)["server"]["fingerprint"] == "firefox"
    q = {k: v[0] for k, v in parse_qs(urlsplit(vless_link(u, settings, keys)).query).items()}
    assert q["fp"] == "firefox"
