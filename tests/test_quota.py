"""Месячный лимит трафика: исчерпал — доступ закрыт (все устройства и ссылки) до 1-го числа."""
import time

from .conftest import ADMIN
from .test_devices import login, profile_status, xray_clients
from .test_web import create

GB = 1024 ** 3


def test_quota_closes_all_devices_and_links_then_reopens(admin, client, app, runner):
    create(admin, username="quo1", password="pass123")
    db = app.state.db
    u = db.by_username("quo1")
    phone = login(client, "quo1", "quo1-phone-00001")
    admin.post(f"/adm/users/{u.id}/links", data={"name": "iPhone"})
    link = next(d for d in db.devices(u.id) if d.platform == "link")
    admin.post(f"/adm/users/{u.id}/quota", data={"gb": "1"})
    assert "из 1 ГБ" in admin.get("/adm/").text

    runner.traffic = {f"quo1#{link.id}": [0, GB // 2], "quo1": [0, GB // 2 + 10]}  # айфон + прочее > 1 ГБ
    page = admin.get("/adm/").text  # сбор трафика -> лимит
    assert '<span class="err">лимит ГБ</span>' in page
    assert phone["profile"]["server"]["uuid"] not in xray_clients(runner)
    assert link.uuid not in xray_clients(runner)  # айфон по ссылке тоже отключён
    assert client.get(f"/sub/{link.token}").status_code == 404
    p = client.get("/api/profile", headers={"authorization": f"Bearer {phone['token']}"}).json()
    assert p["active"] is False and p["reason"] == "quota" and p["monthly_gb"] == 1 and p["traffic_month"] > GB

    admin.post(f"/adm/users/{u.id}/quota", data={"gb": "5"})  # подняли лимит — доступ сразу вернулся
    assert phone["profile"]["server"]["uuid"] in xray_clients(runner)
    assert client.get(f"/sub/{link.token}").status_code == 200


def test_new_month_reopens_access(app, admin):
    create(admin, username="quo2", password="pass123")
    db = app.state.db
    u = db.by_username("quo2")
    db._q("UPDATE users SET monthly_gb=1, quota_month=? WHERE id=?", ("2000-01", u.id))  # закрыт в прошлом месяце
    assert db.get(u.id).is_active()
    db._q("UPDATE users SET quota_month=? WHERE id=?", (time.strftime("%Y-%m"), u.id))
    assert not db.get(u.id).is_active()


def test_quota_none_means_unlimited_and_cabinet_shows_usage(admin, client, app, runner):
    create(admin, username="quo3", password="pass123")
    u = app.state.db.by_username("quo3")
    admin.post(f"/adm/users/{u.id}/quota", data={"gb": "1"})
    runner.traffic = {"quo3": [0, 2 * GB]}
    admin.get("/adm/")
    assert app.state.db.get(u.id).quota_exceeded()
    admin.post(f"/adm/users/{u.id}/quota", data={"gb": ""})  # без лимита
    assert app.state.db.get(u.id).is_active()
    admin.post(f"/adm/users/{u.id}/quota", data={"gb": "1"})
    admin.post("/adm/logout")
    client.post("/login", data={"username": "quo3", "password": "pass123"})
    page = client.get("/").text
    assert "Трафик за месяц: 2.0 ГБ из 1 ГБ" in page and "Лимит трафика на этот месяц исчерпан" in page


def test_admin_api_quota(client, runner):
    body = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()
    h = {"authorization": f"Bearer {body['admin_token']}"}
    uid = client.post("/api/admin/users", json={"username": "quo4"}, headers=h).json()["user"]["id"]
    r = client.post(f"/api/admin/users/{uid}/quota", json={"gb": 30}, headers=h).json()
    assert r["user"]["monthly_gb"] == 30 and r["user"]["quota_exceeded"] is False
    assert client.post(f"/api/admin/users/{uid}/quota", json={"gb": 0}, headers=h).status_code == 400
    assert client.post(f"/api/admin/users/{uid}/quota", json={"gb": None}, headers=h).json()["user"]["monthly_gb"] is None
