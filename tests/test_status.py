from pathlib import Path

from app import sysinfo


def test_proc_parsers(tmp_path: Path):
    proc = tmp_path / "proc"
    (proc / "net").mkdir(parents=True)
    (proc / "net/route").write_text("Iface\tDestination\tGateway\neth0\t00000000\t0101A8C0\n")
    (proc / "meminfo").write_text("MemTotal:  1000 kB\nMemAvailable:  250 kB\n")
    (proc / "uptime").write_text("93784.5 1000.0\n")
    hdr = "  sl  local_address rem_address   st\n"
    (proc / "net/tcp").write_text(hdr +
        "   0: 00000000:B953 0100007F:1234 01\n"   # 47443 = 0xB953, ESTABLISHED
        "   1: 00000000:B953 00000000:0000 0A\n"   # LISTEN — не считаем
        "   2: 00000000:1F40 0100007F:1234 01\n")  # другой порт
    (proc / "net/tcp6").write_text(hdr + "   0: 00000000000000000000000000000000:B953 00000000000000000000000001000000:1234 01\n")
    assert sysinfo.default_iface(proc) == "eth0"
    assert sysinfo.memory(proc) == (1024000, 256000)
    assert sysinfo.uptime(proc) == 93784.5
    assert sysinfo.tcp_connections(47443, proc) == 2
    assert sysinfo.fmt_uptime(93784.5) == "1 д 2 ч 3 мин"
    assert sysinfo.fmt_bps(12_340_000) == "12.3 Мбит/с"


def test_status_page_and_speedtest(admin, monkeypatch):
    monkeypatch.setattr(sysinfo, "speedtest", lambda: 87_500_000.0)
    r = admin.get("/adm/status")
    assert r.status_code == 200 and "Канал сейчас" in r.text and "соединений сейчас" in r.text
    assert "Состояние сервера" in admin.get("/adm/").text
    admin.post("/adm/status/speedtest")
    assert "87.5 Мбит/с" in admin.get("/adm/status").text
    admin.post("/adm/status/speedtest")  # второй раз сразу — нельзя
    assert "раз в минуту" in admin.get("/adm/status").text


def test_status_requires_admin(client):
    assert client.get("/adm/status").status_code == 303
    assert client.post("/adm/status/speedtest").status_code == 303
