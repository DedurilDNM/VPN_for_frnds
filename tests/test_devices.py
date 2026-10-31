"""Лимит устройств: у каждого устройства свои ключи; сверх лимита отключается давно не использованное."""
import time

from .conftest import ADMIN
from .test_web import create


def login(client, user, device=None, platform="android", password="pass123"):
    body = {"username": user, "password": password}
    if device:
        body.update(device_id=device, platform=platform, device_name=f"{platform}-test")
    r = client.post("/api/login", json=body)
    assert r.status_code == 200, r.text
    return r.json()


def profile_status(client, token):
    return client.get("/api/profile", headers={"authorization": f"Bearer {token}"}).status_code


def xray_clients(runner):
    return {c["id"]: c["email"] for c in runner.applied[-1]["inbounds"][0]["settings"]["clients"]}


def test_phone_and_pc_work_together_third_device_evicts_oldest(admin, client, app, runner):
    create(admin, username="dev1", password="pass123")
    phone = login(client, "dev1", "phone-0000000001")
    pc = login(client, "dev1", "pc-00000000000001", "windows")
    assert phone["token"] != pc["token"]
    assert phone["profile"]["server"]["uuid"] != pc["profile"]["server"]["uuid"]
    assert profile_status(client, phone["token"]) == 200 and profile_status(client, pc["token"]) == 200
    clients = xray_clients(runner)
    assert phone["profile"]["server"]["uuid"] in clients and pc["profile"]["server"]["uuid"] in clients
    assert clients[pc["profile"]["server"]["uuid"]].startswith("dev1#")

    # телефон использовался недавно, ПК — давно: третье устройство вытесняет ПК
    db = app.state.db
    u = db.by_username("dev1")
    pc_dev = next(d for d in db.devices(u.id) if d.device_id == "pc-00000000000001")
    db._q("UPDATE devices SET last_seen=? WHERE id=?", (int(time.time()) - 86400, pc_dev.id))
    tablet = login(client, "dev1", "tablet-000000001")
    assert profile_status(client, pc["token"]) == 401
    assert profile_status(client, phone["token"]) == 200 and profile_status(client, tablet["token"]) == 200
    assert pc["profile"]["server"]["uuid"] not in xray_clients(runner)


def test_relogin_same_device_keeps_slot_and_uuid(admin, client, app):
    create(admin, username="dev2", password="pass123")
    a = login(client, "dev2", "phone-0000000002")
    b = login(client, "dev2", "phone-0000000002")
    assert a["profile"]["server"]["uuid"] == b["profile"]["server"]["uuid"]
    assert profile_status(client, a["token"]) == 401  # старый токен того же устройства больше не работает
    assert len(app.state.db.devices(app.state.db.by_username("dev2").id)) == 1


def test_device_login_retires_old_app_key(admin, client, app):
    create(admin, username="dev3", password="pass123")
    old_app = login(client, "dev3")  # старая версия приложения, без device_id
    login(client, "dev3", "phone-0000000003")
    assert profile_status(client, old_app["token"]) == 401


def test_admin_sets_limit_and_extra_devices_are_cut(admin, client, app):
    create(admin, username="dev4", password="pass123")
    u = app.state.db.by_username("dev4")
    a = login(client, "dev4", "dev4-aaaaaaaaaa")
    b = login(client, "dev4", "dev4-bbbbbbbbbb")
    r = admin.post(f"/adm/users/{u.id}/devices", data={"max": "1"})
    assert r.status_code == 303
    alive = [t for t in (a["token"], b["token"]) if profile_status(client, t) == 200]
    assert alive == [b["token"]]  # остался последний вошедший
    assert "1 из 1" in admin.get("/adm/").text
    admin.post(f"/adm/users/{u.id}/devices", data={"max": "99"})
    assert "Устройств: число 1–10" in admin.get("/adm/").text


def test_new_keys_and_password_drop_all_devices(admin, client, app):
    create(admin, username="dev5", password="pass123")
    u = app.state.db.by_username("dev5")
    a = login(client, "dev5", "dev5-aaaaaaaaaa")
    admin.post(f"/adm/users/{u.id}/rotate")
    assert profile_status(client, a["token"]) == 401
    b = login(client, "dev5", "dev5-bbbbbbbbbb")
    admin.post(f"/adm/users/{u.id}/password", data={"password": "newpass9"})
    assert profile_status(client, b["token"]) == 401


def test_admin_api_devices_limit(client):
    body = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    h = {"authorization": f"Bearer {body['admin_token']}"}
    uid = client.post("/api/admin/users", json={"username": "dev6"}, headers=h).json()["user"]["id"]
    r = client.post(f"/api/admin/users/{uid}/devices", json={"max": 3}, headers=h).json()
    assert r["user"]["max_devices"] == 3 and r["user"]["devices"] == 0
    assert client.post(f"/api/admin/users/{uid}/devices", json={"max": 0}, headers=h).status_code == 400


def test_bad_device_id_rejected(admin, client):
    create(admin, username="dev7", password="pass123")
    r = client.post("/api/login", json={"username": "dev7", "password": "pass123", "device_id": "x y"})
    assert r.status_code == 400


def test_stats_from_devices_sum_per_user():
    from app.xray import parse_stats
    import json
    text = json.dumps({"stat": [{"name": "user>>>bob#3>>>traffic>>>downlink", "value": "10"},
                                {"name": "user>>>bob>>>traffic>>>downlink", "value": "5"}]})
    assert parse_stats(text) == {"bob": [0, 15]}


def test_admin_disconnects_one_device(admin, client, app, runner):
    create(admin, username="dev8", password="pass123")
    u = app.state.db.by_username("dev8")
    phone = login(client, "dev8", "dev8-phone-0001")
    pc = login(client, "dev8", "dev8-pc-000001", "windows")
    page = admin.get("/adm/").text
    assert "windows-test (windows)" in page and "android-test (android)" in page
    pc_dev = next(d for d in app.state.db.devices(u.id) if d.platform == "windows")
    admin.post(f"/adm/users/{u.id}/devices/{pc_dev.id}/delete")
    assert profile_status(client, pc["token"]) == 401 and profile_status(client, phone["token"]) == 200
    assert pc["profile"]["server"]["uuid"] not in xray_clients(runner)


def test_admin_api_device_list_and_delete(client):
    body = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    h = {"authorization": f"Bearer {body['admin_token']}"}
    created = client.post("/api/admin/users", json={"username": "dev9"}, headers=h).json()
    uid, pw = created["user"]["id"], created["password"]
    login(client, "dev9", "dev9-phone-0001", password=pw)
    users = client.get("/api/admin/users", headers=h).json()["users"]
    devs = next(x for x in users if x["id"] == uid)["device_list"]
    assert len(devs) == 1 and devs[0]["platform"] == "android" and devs[0]["name"] == "android-test"
    r = client.delete(f"/api/admin/users/{uid}/devices/{devs[0]['id']}", headers=h).json()
    assert r["user"]["devices"] == 0 and r["user"]["device_list"] == []
    assert client.delete(f"/api/admin/users/{uid}/devices/{devs[0]['id']}", headers=h).status_code == 404
