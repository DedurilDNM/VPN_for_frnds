"""API админки для Android-приложения: вход админа в приложении = VPN + управление пользователями."""
from tests.conftest import ADMIN


def admin_login(client):
    r = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]})
    assert r.status_code == 200
    body = r.json()
    return body, {"authorization": f"Bearer {body['admin_token']}"}


def test_admin_login_gives_vpn_profile_and_admin_token(client, app, runner):
    body, _ = admin_login(client)
    assert body["admin"] is True and body["admin_token"]
    assert body["profile"]["active"] and body["profile"]["server"]["uuid"]
    u = app.state.db.by_username(ADMIN[0])  # VPN-профиль админа создаётся автоматически
    assert u and body["token"] == u.sub_token
    assert [c["email"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]] == [ADMIN[0]]
    body2, _ = admin_login(client)  # повторный вход — тот же профиль
    assert body2["token"] == body["token"] and len(app.state.db.list()) == 1


def test_regular_login_has_no_admin(client, admin):
    admin.post("/adm/users", data={"username": "friend1", "password": "pass123"})
    body = client.post("/api/login", json={"username": "friend1", "password": "pass123"}).json()
    assert body.get("admin") is False and "admin_token" not in body


def test_admin_api_requires_valid_token(client):
    assert client.get("/api/admin/users").status_code == 401
    assert client.get("/api/admin/users", headers={"authorization": "Bearer junk"}).status_code == 401
    # токен пользователя (sub_token) не даёт прав админа
    _, h = admin_login(client)
    assert client.get("/api/admin/users", headers=h).status_code == 200


def test_admin_token_invalid_after_password_change(client, settings):
    _, h = admin_login(client)
    settings.admin_password = "new-admin-pass-999"
    assert client.get("/api/admin/users", headers=h).status_code == 401


def test_admin_api_user_lifecycle(client, app, runner):
    _, h = admin_login(client)
    db = app.state.db
    r = client.post("/api/admin/users", headers=h, json={"username": "vasya", "days": 30, "note": "друг"})
    assert r.status_code == 200
    created = r.json()
    assert created["user"]["username"] == "vasya" and created["user"]["active"]
    assert len(created["password"]) == 10  # сгенерирован
    assert db.authenticate("vasya", created["password"])
    uid = created["user"]["id"]

    users = client.get("/api/admin/users", headers=h).json()["users"]
    assert {u["username"] for u in users} == {ADMIN[0], "vasya"}

    assert client.post(f"/api/admin/users/{uid}/toggle", headers=h).json()["user"]["enabled"] is False
    assert "vasya" not in [c["email"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]]
    client.post(f"/api/admin/users/{uid}/toggle", headers=h)

    pw = client.post(f"/api/admin/users/{uid}/password", headers=h, json={"password": "secret77"}).json()
    assert pw["password"] == "secret77" and db.authenticate("vasya", "secret77")
    pw2 = client.post(f"/api/admin/users/{uid}/password", headers=h, json={}).json()
    assert len(pw2["password"]) == 10

    assert client.post(f"/api/admin/users/{uid}/expiry", headers=h, json={"days": None}).json()["user"]["expires_at"] is None
    assert client.post(f"/api/admin/users/{uid}/expiry", headers=h, json={"days": 7}).json()["user"]["expires_at"]

    old = db.get(uid).uuid
    client.post(f"/api/admin/users/{uid}/rotate", headers=h)
    assert db.get(uid).uuid != old

    assert client.delete(f"/api/admin/users/{uid}", headers=h).status_code == 200
    assert db.get(uid) is None
    assert client.post(f"/api/admin/users/{uid}/toggle", headers=h).status_code == 404


def test_admin_api_validation(client):
    _, h = admin_login(client)
    assert client.post("/api/admin/users", headers=h, json={"username": "x"}).status_code == 400
    assert client.post("/api/admin/users", headers=h, json={"username": "okname", "password": "123"}).status_code == 400
    assert client.post("/api/admin/users", headers=h, json={"username": ADMIN[0].upper()}).status_code == 409
    client.post("/api/admin/users", headers=h, json={"username": "dup11"})
    r = client.post("/api/admin/users", headers=h, json={"username": "DUP11"})
    assert r.status_code == 409 and "занят" in r.json()["error"]
    assert client.post("/api/admin/users", headers=h, json={"username": "okname2", "days": 99999}).status_code == 400


def test_admin_login_wrong_password_rate_limited(client):
    for _ in range(5):
        client.post("/api/login", json={"username": ADMIN[0], "password": "nope"})
    r = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]})
    assert r.status_code == 429


def test_admin_api_trusted_toggle(client, app):
    body, h = admin_login(client)
    uid = client.post("/api/admin/users", json={"username": "trust1"}, headers=h).json()["user"]["id"]
    r = client.post(f"/api/admin/users/{uid}/trusted", headers=h).json()
    assert r["user"]["trusted"] is True
    assert client.post(f"/api/admin/users/{uid}/trusted", headers=h).json()["user"]["trusted"] is False


def test_admin_token_renew(client, settings):
    _, h = admin_login(client)
    r = client.post("/api/admin/renew", headers=h)
    assert r.status_code == 200
    fresh = {"authorization": f"Bearer {r.json()['admin_token']}"}
    assert client.get("/api/admin/users", headers=fresh).status_code == 200
    assert client.post("/api/admin/renew", headers={"authorization": "Bearer junk"}).status_code == 401
    settings.admin_password = "new-admin-pass-999"  # сменили пароль — продлить нельзя
    assert client.post("/api/admin/renew", headers=fresh).status_code == 401
