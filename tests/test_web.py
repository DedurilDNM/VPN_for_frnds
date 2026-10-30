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
    page = client.get("/").text
    u = app.state.db.by_username("petya")
    assert "доступ активен" in page and f"https://vpn.test/sub/{u.sub_token}" in page
    assert "hiddify://import/" in page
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
