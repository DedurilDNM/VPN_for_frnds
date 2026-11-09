"""Лимит устройств: у каждого устройства свои ключи; сверх лимита новое устройство не входит (никого не выкидывает)."""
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


def test_phone_and_pc_work_together_third_device_is_refused(admin, client, app, runner):
    create(admin, username="dev1", password="pass123")
    phone = login(client, "dev1", "phone-0000000001")
    pc = login(client, "dev1", "pc-00000000000001", "windows")
    assert phone["token"] != pc["token"]
    assert phone["profile"]["server"]["uuid"] != pc["profile"]["server"]["uuid"]
    assert profile_status(client, phone["token"]) == 200 and profile_status(client, pc["token"]) == 200
    clients = xray_clients(runner)
    assert phone["profile"]["server"]["uuid"] in clients and pc["profile"]["server"]["uuid"] in clients
    assert clients[pc["profile"]["server"]["uuid"]].startswith("dev1#")

    # все места заняты: третье устройство не входит и никого не выкидывает, видит список занятых
    r = client.post("/api/login", json={"username": "dev1", "password": "pass123", "device_id": "tablet-000000001",
                                        "platform": "android", "device_name": "Tab"})
    assert r.status_code == 403
    body = r.json()
    assert body["code"] == "device_limit" and body["limit"] == 2 and "2 из 2" in body["error"]
    assert sorted(d["name"] for d in body["devices"]) == ["Компьютер · windows-test", "Телефон · android-test"]
    assert profile_status(client, pc["token"]) == 200 and profile_status(client, phone["token"]) == 200
    # админ отключил ПК — теперь планшет входит
    db = app.state.db
    u = db.by_username("dev1")
    pc_dev = next(d for d in db.devices(u.id) if d.device_id == "pc-00000000000001")
    admin.post(f"/adm/users/{u.id}/devices/{pc_dev.id}/delete")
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


def _sub_uuid(client, url_or_token):
    import base64
    token = url_or_token.rsplit("/", 1)[-1]
    r = client.get(f"/sub/{token}")
    return r.status_code, (base64.b64decode(r.text).decode().split("://", 1)[1].split("@", 1)[0] if r.status_code == 200 else None)


def test_per_device_links_count_in_limit_and_disconnect_one(admin, client, app, runner):
    create(admin, username="ios2", password="pass123")
    u = app.state.db.by_username("ios2")
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPhone Маши"})
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPad"})
    page = admin.get("/adm/").text
    assert "iPhone Маши (ссылка)" in page and "iPad (ссылка)" in page and "2 из 2" in page
    admin.post(f"/adm/users/{u.id}/links", data={"name": "лишний"})  # лимит 2 занят
    assert "Лимит устройств (2) занят" in admin.get("/adm/").text

    devs = {d.name: d for d in app.state.db.devices(u.id)}
    code1, uuid1 = _sub_uuid(client, devs["iPhone Маши"].token)
    code2, uuid2 = _sub_uuid(client, devs["iPad"].token)
    assert code1 == code2 == 200 and uuid1 != uuid2  # у каждой ссылки свой ключ
    clients = xray_clients(runner)
    assert clients[uuid1] == f"ios2#{devs['iPhone Маши'].id}" and uuid2 in clients

    admin.post(f"/adm/users/{u.id}/devices/{devs['iPhone Маши'].id}/delete")  # отключить один айфон
    assert _sub_uuid(client, devs["iPhone Маши"].token)[0] == 404
    assert uuid1 not in xray_clients(runner) and uuid2 in xray_clients(runner)


def test_app_login_does_not_evict_links(admin, client, app):
    create(admin, username="ios3", password="pass123")
    u = app.state.db.by_username("ios3")
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPhone"})
    a = login(client, "ios3", "ios3-phone-00001")
    r = client.post("/api/login", json={"username": "ios3", "password": "pass123", "device_id": "ios3-phone-00002"})
    assert r.status_code == 403  # второй телефон не входит: места заняты ссылкой и первым телефоном
    assert "iPhone (ссылка)" in [d["name"] for d in r.json()["devices"]]
    assert profile_status(client, a["token"]) == 200
    link = next(d for d in app.state.db.devices(u.id) if d.platform == "link")
    assert _sub_uuid(client, link.token)[0] == 200


def test_app_login_refused_when_all_slots_are_links(admin, client, app):
    create(admin, username="ios6", password="pass123")
    u = app.state.db.by_username("ios6")
    app.state.db.set_max_devices(u.id, 1)
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPhone"})
    r = client.post("/api/login", json={"username": "ios6", "password": "pass123", "device_id": "ios6-phone-00001"})
    assert r.status_code == 403 and r.json()["code"] == "device_limit"
    assert [d.platform for d in app.state.db.devices(u.id)] == ["link"]  # ссылку никто не выкинул


def test_link_token_is_not_an_app_token_and_cabinet_shows_links(admin, client, app):
    create(admin, username="ios4", password="pass123")
    u = app.state.db.by_username("ios4")
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPhone"})
    link = app.state.db.devices(u.id)[0]
    assert profile_status(client, link.token) == 401  # токен ссылки не годится для API приложения
    admin.post("/adm/logout")
    client.post("/login", data={"username": "ios4", "password": "pass123"})
    page = client.get("/").text
    assert "iPhone — iPhone и другие приложения" in page and f"/sub/{link.token}" in page and "happ://add/" in page
    assert "App Store" in page and f"/qr/link/{link.id}.svg" in page
    qr = client.get(f"/qr/link/{link.id}.svg")
    assert qr.status_code == 200 and qr.text.startswith("<svg")
    client.post("/logout")
    assert client.get(f"/qr/link/{link.id}.svg").status_code == 404  # чужим/без входа — нельзя


def test_admin_api_create_link(client):
    body = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    h = {"authorization": f"Bearer {body['admin_token']}"}
    uid = client.post("/api/admin/users", json={"username": "ios5"}, headers=h).json()["user"]["id"]
    r = client.post(f"/api/admin/users/{uid}/links", json={"name": "iPhone Пети"}, headers=h).json()
    assert r["link"]["url"].startswith("https://vpn.test/sub/") and r["link"]["Happ"].startswith("happ://add/")
    dev = r["user"]["device_list"][0]
    assert dev["platform"] == "link" and dev["name"] == "iPhone Пети" and dev["link_url"] == r["link"]["url"]
    client.post(f"/api/admin/users/{uid}/links", json={"name": "2"}, headers=h)
    assert client.post(f"/api/admin/users/{uid}/links", json={"name": "3"}, headers=h).status_code == 409
