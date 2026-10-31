import base64
import re

from tests.conftest import ADMIN


def create(admin, **data):
    return admin.post("/adm/users", data=data)


def flash_password(admin):
    m = re.search(r"Создан: (\S+) / (\S+)", admin.get("/adm/").text)
    return m.group(2)


def test_health(client):
    assert client.get("/healthz").json() == {"ok": True, "xray": True}


def test_admin_requires_login(client):
    r = client.get("/adm/")
    assert r.status_code == 303 and r.headers["location"] == "/adm/login"
    assert client.post("/adm/users", data={"username": "abc"}).status_code == 303
    assert client.get("/adm/login").status_code == 200


def test_admin_wrong_password(client):
    r = client.post("/adm/login", data={"username": ADMIN[0], "password": "nope"})
    assert r.headers["location"] == "/adm/login"
    assert client.get("/adm/").status_code == 303


def test_admin_rate_limit(client):
    for _ in range(5):
        client.post("/adm/login", data={"username": "x", "password": "y"})
    client.post("/adm/login", data={"username": ADMIN[0], "password": ADMIN[1]})
    assert client.get("/adm/").status_code == 303  # даже верный пароль заблокирован


def test_create_user_and_sync(admin, runner, app):
    r = create(admin, username="vasya", password="pass123", days="30", note="друг")
    assert r.status_code == 303
    page = admin.get("/adm/").text
    assert "vasya" in page and "Создан: vasya / pass123" in page
    clients = runner.applied[-1]["inbounds"][0]["settings"]["clients"]
    assert [c["email"] for c in clients] == ["vasya"]


def test_create_validation(admin, app):
    create(admin, username="a", password="pass123")
    assert "Логин:" in admin.get("/adm/").text
    create(admin, username="okname", password="123")
    assert "Пароль минимум" in admin.get("/adm/").text
    create(admin, username="okname", password="pass123")
    create(admin, username="OKNAME", password="pass123")
    assert "уже занят" in admin.get("/adm/").text
    assert admin.post("/adm/users", data={"username": "zzz1", "days": "abc"}).status_code == 400
    assert len(app.state.db.list()) == 1


def test_generated_password(admin):
    create(admin, username="gen1")
    pw = flash_password(admin)
    assert len(pw) == 10


def test_user_flow(admin, client, app):
    create(admin, username="petya", password="pass123")
    admin.post("/adm/logout")
    assert "Войти" in client.get("/").text
    r = client.post("/login", data={"username": "petya", "password": "bad"})
    assert "Неверный" in client.get("/").text
    client.post("/login", data={"username": "petya", "password": "pass123"})
    u = app.state.db.by_username("petya")
    # обычный друг: только приложение — ни подписки, ни QR, ни Happ
    page = client.get("/").text
    assert "доступ активен" in page and "/sub/" not in page and "happ://" not in page and "/qr.svg" not in page
    assert client.get("/qr.svg").status_code == 401 and client.get(f"/sub/{u.sub_token}").status_code == 404
    app.state.db.set_trusted(u.id, True)  # проверенный: ссылки для iPhone (админ здесь уже вышел)
    u = app.state.db.by_username("petya")
    page = client.get("/").text
    assert "доступ активен" in page and f"https://vpn.test/sub/{u.sub_token}" in page
    assert "happ://add/" in page and "hiddify://" not in page
    qr = client.get("/qr.svg")
    assert qr.status_code == 200 and qr.text.startswith("<svg") and 'xmlns="http://www.w3.org/2000/svg"' in qr.text
    sub = client.get(f"/sub/{u.sub_token}")
    assert sub.status_code == 200
    assert base64.b64decode(sub.text).decode().startswith(f"vless://{u.uuid}@1.2.3.4:443?")
    assert "subscription-userinfo" in sub.headers
    client.post("/logout")
    assert client.get("/qr.svg").status_code == 401
    assert client.get("/adm/").status_code == 303  # пользователь не админ


def test_sub_unknown_token(client):
    assert client.get("/sub/nope").status_code == 404


def test_toggle_expiry_rotate_delete(admin, app, runner):
    create(admin, username="kolya", password="pass123")
    db = app.state.db
    u = db.by_username("kolya")
    clients = lambda: [c["id"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]]

    admin.post(f"/adm/users/{u.id}/toggle")
    assert not db.get(u.id).enabled and clients() == []
    assert admin.get(f"/sub/{u.sub_token}").status_code == 404
    admin.post(f"/adm/users/{u.id}/toggle")
    assert clients() == [u.uuid]

    admin.post(f"/adm/users/{u.id}/expiry", data={"days": "7"})
    assert db.get(u.id).expires_at is not None
    admin.post(f"/adm/users/{u.id}/expiry", data={"days": "0"})
    assert db.get(u.id).expires_at is None

    admin.post(f"/adm/users/{u.id}/rotate")
    u2 = db.get(u.id)
    assert u2.uuid != u.uuid and clients() == [u2.uuid]
    assert admin.get(f"/sub/{u.sub_token}").status_code == 404

    admin.post(f"/adm/users/{u.id}/password", data={"password": "brandnew"})
    assert db.authenticate("kolya", "brandnew")

    admin.post(f"/adm/users/{u.id}/delete")
    assert db.get(u.id) is None and clients() == []
    assert admin.post(f"/adm/users/{u.id}/toggle").status_code == 404


def test_deleted_user_session_dropped(admin, client, app):
    create(admin, username="temp1", password="pass123")
    u = app.state.db.by_username("temp1")
    client.post("/login", data={"username": "temp1", "password": "pass123"})
    admin.post(f"/adm/users/{u.id}/delete")
    assert "Войти" in client.get("/").text


def test_cross_origin_post_blocked(admin):
    r = admin.post("/adm/users", data={"username": "evil1"}, headers={"origin": "https://evil.com"})
    assert r.status_code == 403
    r = admin.post("/adm/users", data={"username": "evil2"}, headers={"origin": "null"})
    assert r.status_code == 403
    r = admin.post("/adm/users", data={"username": "good1"}, headers={"origin": "https://vpn.test"})
    assert r.status_code == 303


def test_security_headers_and_no_docs(client):
    r = client.get("/")
    assert r.headers["x-frame-options"] == "DENY"
    # no-referrer заставил бы браузер слать Origin: null на POST форм -> вход ломается
    assert r.headers["referrer-policy"] == "same-origin"
    assert client.get("/docs").status_code == 404
    assert client.get("/openapi.json").status_code == 404


def test_html_escaping(admin):
    create(admin, username="safe1", password="pass123", note="<script>x</script>")
    page = admin.get("/adm/").text
    assert "<script>x</script>" not in page and "&lt;script&gt;" in page


def test_api_login_and_profile(admin, client, app):
    create(admin, username="andr1", password="pass123", days="5")
    u = app.state.db.by_username("andr1")
    assert client.post("/api/login", json={"username": "andr1", "password": "bad"}).status_code == 401
    r = client.post("/api/login", json={"username": " andr1 ", "password": "pass123"})
    assert r.status_code == 200
    body = r.json()
    u = app.state.db.by_username("andr1")  # вход выдал новые ключи (одно устройство)
    assert body["token"] == u.sub_token
    p = body["profile"]
    assert p["active"] and p["expires_at"] == u.expires_at
    keys = app.state.keys
    assert p["server"] == {"host": "1.2.3.4", "port": 443, "uuid": u.uuid, "flow": "",
                           "sni": "www.microsoft.com", "public_key": keys.public_key,
                           "short_id": keys.short_id, "fingerprint": "firefox",
                           "network": "xhttp", "path": f"/{keys.short_id}"}
    h = {"authorization": f"Bearer {u.sub_token}"}
    assert client.get("/api/profile", headers=h).json() == p

    admin.post(f"/adm/users/{u.id}/toggle")
    p2 = client.get("/api/profile", headers=h).json()
    assert p2["active"] is False and p2["server"] is None

    admin.post(f"/adm/users/{u.id}/rotate")
    assert client.get("/api/profile", headers=h).status_code == 401
    assert client.get("/api/profile").status_code == 401
    assert client.get("/api/profile", headers={"authorization": "Bearer "}).status_code == 401


def test_api_login_rate_limit(client):
    for _ in range(5):
        client.post("/api/login", json={"username": "x1", "password": "y"})
    assert client.post("/api/login", json={"username": "x1", "password": "y"}).status_code == 429


def make_apk(version: dict | None) -> bytes:
    import io, json, zipfile
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr("AndroidManifest.xml", b"\0" * 64)
        if version is not None:
            z.writestr("assets/voozduh-version.json", json.dumps(version))
    return buf.getvalue()


def test_apk_upload_and_download(admin, client, app, settings):
    create(admin, username="apkuser", password="pass123")
    assert admin.get("/app.apk").status_code == 401  # админ-сессия ≠ пользователь
    admin.post("/adm/app", files={"file": ("x.apk", b"not a zip", "application/octet-stream")})
    assert "Это не APK" in admin.get("/adm/").text
    apk = make_apk(None)  # старая сборка без номера версии
    assert admin.post("/adm/app", files={"file": ("x.apk", apk, "application/octet-stream")}).status_code == 303
    assert "APK загружен" in admin.get("/adm/").text
    assert (settings.data_dir / "app" / "voozduh.apk").read_bytes() == apk

    client.post("/login", data={"username": "apkuser", "password": "pass123"})
    page = client.get("/").text
    assert "Скачать VOOZDUH VPN" in page and "voozduh://import" not in page and "одно устройство" in page
    r = client.get("/app.apk")
    assert r.status_code == 200 and r.content == apk
    assert r.headers["content-type"] == "application/vnd.android.package-archive"


def test_apk_upload_requires_admin(client):
    r = client.post("/adm/app", files={"file": ("x.apk", b"PK\x03\x04", "application/octet-stream")})
    assert r.status_code == 303 and r.headers["location"] == "/adm/login"


def test_cabinet_without_apk_hides_android_block(admin, client):
    create(admin, username="noapk1", password="pass123")
    client.post("/login", data={"username": "noapk1", "password": "pass123"})
    assert "Скачать VOOZDUH" not in client.get("/").text


def test_session_dropped_after_rotate_or_password_reset(admin, client, app):
    create(admin, username="stolen1", password="pass123")
    u = app.state.db.by_username("stolen1")
    from fastapi.testclient import TestClient
    with TestClient(app, base_url="https://vpn.test", follow_redirects=False) as thief:
        thief.post("/login", data={"username": "stolen1", "password": "pass123"})
        assert "доступ активен" in thief.get("/").text
        admin.post(f"/adm/users/{u.id}/rotate")
        assert "Войти" in thief.get("/").text  # старая cookie больше не даёт новую ссылку
        thief.post("/login", data={"username": "stolen1", "password": "pass123"})
        assert "доступ активен" in thief.get("/").text
        admin.post(f"/adm/users/{u.id}/password", data={"password": "newpass1"})
        assert "Войти" in thief.get("/").text


def test_oversized_credentials_rejected_without_growing_limiter(client):
    big = "x" * 100_000
    assert client.post("/api/login", json={"username": big, "password": "y"}).status_code == 401
    assert client.post("/api/login", json={"username": "u1", "password": big}).status_code == 401
    r = client.post("/login", data={"username": big, "password": "y"})
    assert r.status_code == 303


def test_app_update_api(admin, client):
    import hashlib
    tok = client.post("/api/login", json={"username": "upd1", "password": "x"})  # нет такого
    assert tok.status_code == 401
    create(admin, username="upd1", password="pass123")
    token = client.post("/api/login", json={"username": "upd1", "password": "pass123"}).json()["token"]
    h = {"Authorization": f"Bearer {token}"}
    assert client.get("/api/app/version", headers=h).status_code == 404  # APK ещё не загружен
    assert client.get("/api/app/version").status_code == 401

    apk = make_apk({"code": 42, "name": "1.0.42"})
    admin.post("/adm/app", files={"file": ("x.apk", apk, "application/octet-stream")})
    page = admin.get("/adm/").text
    assert "версия 1.0.42" in page and "Приложения предложат обновиться" in page
    v = client.get("/api/app/version", headers=h).json()
    assert v == {"version_code": 42, "version_name": "1.0.42", "size": len(apk), "sha256": hashlib.sha256(apk).hexdigest()}
    r = client.get("/api/app.apk", headers=h)
    assert r.status_code == 200 and r.content == apk
    assert client.get("/api/app.apk", headers={"Authorization": "Bearer nope"}).status_code == 401


def test_apk_without_version_warns(admin):
    admin.post("/adm/app", files={"file": ("x.apk", make_apk(None), "application/octet-stream")})
    assert "без номера версии" in admin.get("/adm/").text


def test_single_device_login_kicks_previous(admin, client, app, runner):
    create(admin, username="one1", password="pass123")
    first = client.post("/api/login", json={"username": "one1", "password": "pass123"}).json()
    second = client.post("/api/login", json={"username": "one1", "password": "pass123"}).json()
    assert first["token"] != second["token"]
    assert first["profile"]["server"]["uuid"] != second["profile"]["server"]["uuid"]
    # первое устройство: токен не работает, его uuid в xray больше нет
    r = client.get("/api/profile", headers={"authorization": f"Bearer {first['token']}"})
    assert r.status_code == 401 and "другом устройстве" in r.json()["error"]
    ids = [c["id"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]]
    assert second["profile"]["server"]["uuid"] in ids and first["profile"]["server"]["uuid"] not in ids


def test_trusted_user_keeps_devices_and_untrust_revokes_links(admin, client, app):
    create(admin, username="ios1", password="pass123")
    u = app.state.db.by_username("ios1")
    admin.post(f"/adm/users/{u.id}/trusted")
    a = client.post("/api/login", json={"username": "ios1", "password": "pass123"}).json()
    b = client.post("/api/login", json={"username": "ios1", "password": "pass123"}).json()
    assert a["token"] == b["token"]  # проверенному — сколько угодно устройств
    assert client.get(f"/sub/{a['token']}").status_code == 200
    admin.post(f"/adm/users/{u.id}/trusted")  # снять отметку: розданные ссылки перестают работать
    assert client.get(f"/sub/{a['token']}").status_code == 404
    assert client.get("/api/profile", headers={"authorization": f"Bearer {a['token']}"}).status_code == 401


def test_admin_app_login_is_not_limited(client):
    from .conftest import ADMIN
    a = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    b = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    assert a["token"] == b["token"]


def test_db_migration_adds_trusted(tmp_path):
    import sqlite3
    from app.db import DB
    path = tmp_path / "old.db"
    c = sqlite3.connect(path)
    c.execute("CREATE TABLE users (id INTEGER PRIMARY KEY AUTOINCREMENT, username TEXT NOT NULL UNIQUE COLLATE NOCASE,"
              " password_hash TEXT NOT NULL, uuid TEXT NOT NULL UNIQUE, sub_token TEXT NOT NULL UNIQUE,"
              " enabled INTEGER NOT NULL DEFAULT 1, expires_at INTEGER, note TEXT NOT NULL DEFAULT '',"
              " created_at INTEGER NOT NULL)")
    c.execute("INSERT INTO users(username,password_hash,uuid,sub_token,created_at) VALUES('old','h','u1','t1',1)")
    c.commit(); c.close()
    u = DB(path).by_username("old")
    assert u.trusted is False


def test_root_login_with_admin_creds_opens_admin_and_drops_old_session(admin, client, app):
    from .conftest import ADMIN
    create(admin, username="mama1", password="pass123")
    admin.post("/adm/logout")
    client.post("/login", data={"username": "mama1", "password": "pass123"})
    assert "mama1" in client.get("/").text
    r = client.post("/login", data={"username": ADMIN[0], "password": ADMIN[1]})
    assert r.status_code == 303 and r.headers["location"] == "/adm/"
    assert client.get("/adm/").status_code == 200
    assert "Привет, <b>mama1" not in client.get("/").text  # кабинет прежнего пользователя не показывается
    client.post("/login", data={"username": "mama1", "password": "pass123"})
    client.post("/login", data={"username": "mama1", "password": "wrong"})  # неудачный вход сбрасывает прежний
    assert "Неверный" in client.get("/").text


def test_new_password_kicks_devices(admin, client, app, runner):
    create(admin, username="pw1", password="pass123")
    u = app.state.db.by_username("pw1")
    app.state.db.set_trusted(u.id, True)
    tok = client.post("/api/login", json={"username": "pw1", "password": "pass123"}).json()["token"]
    admin.post(f"/adm/users/{u.id}/password", data={"password": "newpass1"})
    assert client.get("/api/profile", headers={"authorization": f"Bearer {tok}"}).status_code == 401
    new_uuid = app.state.db.by_username("pw1").uuid
    assert new_uuid in [c["id"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]]
    assert client.post("/api/login", json={"username": "pw1", "password": "newpass1"}).status_code == 200


def make_windows_zip(code: int, exe: bytes, sig: bytes | None = b"auto") -> bytes:
    import io, json, zipfile
    from .conftest import TEST_UPDATE_KEY
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as z:
        z.writestr(f"VOOZDUH-1.0.{code}.exe", exe)
        if sig is not None:
            z.writestr(f"VOOZDUH-1.0.{code}.exe.sig", TEST_UPDATE_KEY.sign(exe) if sig == b"auto" else sig)
        z.writestr("voozduh-version.json", json.dumps({"code": code, "name": f"1.0.{code}", "platform": "windows"}))
    return buf.getvalue()


def test_windows_build_upload_download_and_update_api(admin, client, app):
    import hashlib
    exe = b"MZ" + b"\x90" * 4096
    r = admin.post("/adm/app", files={"file": ("VOOZDUH-Windows.zip", make_windows_zip(77, exe), "application/zip")})
    assert r.status_code == 303
    page = admin.get("/adm/").text
    assert "Windows-приложение загружено: версия 1.0.77" in page and "Windows: <span class=\"ok\">версия 1.0.77" in page
    assert not (app.state.settings.data_dir / "app" / "voozduh.apk").exists()  # APK не перезаписан

    create(admin, username="win1", password="pass123")
    token = client.post("/api/login", json={"username": "win1", "password": "pass123",
                                            "device_id": "win-device-0001", "platform": "windows"}).json()["token"]
    h = {"Authorization": f"Bearer {token}"}
    v = client.get("/api/app/version?platform=windows", headers=h).json()
    import base64
    from .conftest import TEST_UPDATE_KEY
    assert v == {"version_code": 77, "version_name": "1.0.77", "size": len(exe), "sha256": hashlib.sha256(exe).hexdigest(),
                 "signature": base64.b64encode(TEST_UPDATE_KEY.sign(exe)).decode()}
    assert client.get("/api/app/version", headers=h).status_code == 404  # APK для Android не загружен
    assert client.get("/api/app/windows.exe", headers=h).content == exe
    assert client.get("/api/app/windows.exe").status_code == 401

    admin.post("/adm/logout")
    client.post("/login", data={"username": "win1", "password": "pass123"})
    assert "Скачать VOOZDUH для Windows" in client.get("/").text
    assert client.get("/app-windows.exe").content == exe


def test_ci_release_upload_with_token(admin, client, app):
    page = admin.get("/adm/").text
    token = (app.state.settings.data_dir / "release_token").read_text().strip()
    assert token in page and "PANEL_RELEASE_TOKEN" in page
    apk = make_apk({"code": 50, "name": "1.0.50"})
    files = {"file": ("VOOZDUH-VPN.apk", apk, "application/vnd.android.package-archive")}
    assert client.post("/api/release", files=files).status_code == 401
    assert client.post("/api/release", files=files, headers={"Authorization": "Bearer wrong"}).status_code == 401
    r = client.post("/api/release", files=files, headers={"Authorization": f"Bearer {token}"})
    assert r.status_code == 200 and "версия 1.0.50" in r.json()["message"]
    r = client.post("/api/release", files={"file": ("w.zip", make_windows_zip(51, b"MZ" + b"0" * 100), "application/zip")},
                    headers={"Authorization": f"Bearer {token}"})
    assert r.status_code == 200 and "Windows" in r.json()["message"]
    bad = client.post("/api/release", files={"file": ("x", b"junk", "application/octet-stream")},
                      headers={"Authorization": f"Bearer {token}"})
    assert bad.status_code == 400
    # перевыпуск: старый токен больше не работает
    admin.post("/adm/release-token")
    assert client.post("/api/release", files=files, headers={"Authorization": f"Bearer {token}"}).status_code == 401



def test_windows_upload_requires_valid_signature(admin, app, monkeypatch):
    from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey
    exe = b"MZ" + b"\x01" * 512
    up = lambda data: admin.post("/adm/app", files={"file": ("w.zip", data, "application/zip")})
    up(make_windows_zip(80, exe, sig=None))
    assert "без подписи" in admin.get("/adm/").text
    up(make_windows_zip(81, exe, sig=Ed25519PrivateKey.generate().sign(exe)))  # чужой ключ (захваченный сервер)
    assert "Подпись Windows-сборки неверна" in admin.get("/adm/").text
    assert not (app.state.settings.data_dir / "app" / "voozduh-windows.exe").exists()
    import app.main as m
    monkeypatch.setattr(m, "MAX_WINDOWS_EXE", 100)  # zip-бомба: распакованный размер больше лимита
    up(make_windows_zip(82, exe))
    assert "слишком большой" in admin.get("/adm/").text


def test_weak_admin_password_warning(admin, settings, runner):
    from dataclasses import replace
    from fastapi.testclient import TestClient
    from app.main import create_app
    assert "Пароль админа короче 12 символов" not in admin.get("/adm/").text  # 14 символов — норм
    weak = replace(settings, admin_password="short123")
    with TestClient(create_app(weak, runner), base_url="https://vpn.test", follow_redirects=False) as c:
        c.post("/adm/login", data={"username": weak.admin_user, "password": "short123"})
        assert "Пароль админа короче 12 символов" in c.get("/adm/").text
