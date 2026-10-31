import json

from app.db import DB
from app.links import fmt_bytes
from app.xray import parse_stats

from .conftest import ADMIN


def test_parse_stats_sums_up_and_down():
    text = json.dumps({"stat": [
        {"name": "user>>>alice>>>traffic>>>uplink", "value": "100"},   # protojson: int64 строкой
        {"name": "user>>>alice>>>traffic>>>downlink", "value": 2000},
        {"name": "user>>>bob>>>traffic>>>downlink"},                    # ноль опущен
        {"name": "inbound>>>vless-reality>>>traffic>>>uplink", "value": "5"},
    ]})
    assert parse_stats(text) == {"alice": [100, 2000], "bob": [0, 0]}
    assert parse_stats("") == {} and parse_stats("{}") == {}


def test_db_traffic_by_month_and_total(tmp_path):
    db = DB(tmp_path / "p.db")
    a = db.create_user("alice", "pass-123")
    b = db.create_user("bob", "pass-123")
    db.add_traffic({"alice": [10, 90], "ghost": [1, 1]}, "2026-09")
    db.add_traffic({"alice": [0, 100], "bob": [5, 5]}, "2026-10")
    db.add_traffic({"alice": [0, 50]}, "2026-10")  # накапливается
    assert db.traffic_by_user("2026-10") == {a.id: 150, b.id: 10}
    assert db.traffic_by_user() == {a.id: 250, b.id: 10}
    assert db.traffic_total("2026-10") == 160 and db.traffic_total() == 260
    db.delete(b.id)
    assert db.traffic_total() == 260  # трафик удалённого остаётся в общем итоге


def test_fmt_bytes():
    assert fmt_bytes(0) == "0 Б"
    assert fmt_bytes(1536) == "2 КБ"
    assert fmt_bytes(5 * 1024 ** 2) == "5.0 МБ"
    assert fmt_bytes(3 * 1024 ** 3 + 512 * 1024 ** 2) == "3.5 ГБ"


def test_admin_sees_traffic(admin, runner):
    admin.post("/adm/users", data={"username": "alice", "password": "pass-123"})
    runner.traffic = {"alice": [1024 ** 2, 9 * 1024 ** 2]}
    r = admin.get("/adm/")
    assert "10.0 МБ / 10.0 МБ" in r.text and "за месяц <b>10.0 МБ</b>" in r.text
    # второй сбор добавляет, а не перезаписывает
    runner.traffic = {"alice": [0, 10 * 1024 ** 2]}
    assert "20.0 МБ / 20.0 МБ" in admin.get("/adm/").text


def test_admin_api_traffic(client, runner):
    tok = client.post("/api/login", json={"username": ADMIN[0], "password": ADMIN[1]}).json()["admin_token"]
    h = {"Authorization": f"Bearer {tok}"}
    client.post("/api/admin/users", json={"username": "alice"}, headers=h)
    runner.traffic = {"alice": [100, 900]}
    body = client.get("/api/admin/users", headers=h).json()
    alice = next(u for u in body["users"] if u["username"] == "alice")
    assert alice["traffic_month"] == 1000 and alice["traffic_total"] == 1000
    assert body["traffic"] == {"month": 1000, "total": 1000}


def test_xray_config_has_stats(settings):
    from app.xray import RealityKeys, build_config
    cfg = build_config([], settings, RealityKeys.generate())
    assert cfg["api"]["listen"] == "127.0.0.1:10085" and cfg["api"]["services"] == ["StatsService"]
    assert cfg["policy"]["levels"]["0"] == {"statsUserUplink": True, "statsUserDownlink": True}
    assert "stats" in cfg
