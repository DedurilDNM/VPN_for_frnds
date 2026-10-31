"""Состояние сервера для админки: читаем /proc и /sys (контейнер в сети хоста — видны его интерфейсы и сокеты)."""
import os
import shutil
import time
import urllib.request
from pathlib import Path


def _read(path: Path) -> str:
    try:
        return path.read_text()
    except OSError:
        return ""


def default_iface(proc: Path = Path("/proc")) -> str | None:
    for line in _read(proc / "net/route").splitlines()[1:]:
        f = line.split()
        if len(f) > 1 and f[1] == "00000000":
            return f[0]
    return None


def iface_bytes(iface: str, sys: Path = Path("/sys")) -> tuple[int, int]:
    base = sys / "class/net" / iface / "statistics"
    try:
        return int(_read(base / "rx_bytes") or 0), int(_read(base / "tx_bytes") or 0)
    except ValueError:
        return 0, 0


def memory(proc: Path = Path("/proc")) -> tuple[int, int]:
    """(всего, доступно) в байтах."""
    info = {}
    for line in _read(proc / "meminfo").splitlines():
        k, _, v = line.partition(":")
        info[k] = int(v.split()[0]) * 1024 if v.split() else 0
    return info.get("MemTotal", 0), info.get("MemAvailable", 0)


def uptime(proc: Path = Path("/proc")) -> float:
    try:
        return float(_read(proc / "uptime").split()[0])
    except (IndexError, ValueError):
        return 0.0


def tcp_connections(port: int, proc: Path = Path("/proc")) -> int:
    """Установленные TCP-соединения на локальный порт (VLESS)."""
    n = 0
    for name in ("net/tcp", "net/tcp6"):
        for line in _read(proc / name).splitlines()[1:]:
            f = line.split()
            if len(f) > 3 and f[3] == "01" and f[1].rsplit(":", 1)[-1] == f"{port:04X}":
                n += 1
    return n


def snapshot(data_dir: Path, vless_port: int, sample_seconds: float = 1.0) -> dict:
    iface = default_iface()
    rate = (0.0, 0.0)
    totals = (0, 0)
    if iface:
        r1, t1 = iface_bytes(iface)
        time.sleep(sample_seconds)
        r2, t2 = iface_bytes(iface)
        rate = ((r2 - r1) * 8 / sample_seconds, (t2 - t1) * 8 / sample_seconds)
        totals = (r2, t2)
    mem_total, mem_avail = memory()
    disk = shutil.disk_usage(data_dir)
    try:
        load = os.getloadavg()
    except OSError:
        load = (0.0, 0.0, 0.0)
    return {
        "iface": iface or "—", "rx_bps": rate[0], "tx_bps": rate[1], "rx_total": totals[0], "tx_total": totals[1],
        "load": load, "cpus": os.cpu_count() or 1, "mem_total": mem_total, "mem_used": mem_total - mem_avail,
        "disk_total": disk.total, "disk_used": disk.used, "uptime": uptime(),
        "vpn_connections": tcp_connections(vless_port),
    }


SPEEDTEST_URL = "https://fsn1-speed.hetzner.com/100MB.bin"


def speedtest(url: str = SPEEDTEST_URL, max_seconds: float = 15.0) -> float:
    """Скорость скачивания сервером, бит/с (не дольше max_seconds)."""
    start = time.monotonic()
    got = 0
    with urllib.request.urlopen(url, timeout=10) as r:
        while time.monotonic() - start < max_seconds:
            chunk = r.read(256 * 1024)
            if not chunk:
                break
            got += len(chunk)
    return got * 8 / max(time.monotonic() - start, 0.001)


def fmt_bps(bps: float) -> str:
    return f"{bps / 1_000_000:.1f} Мбит/с"


def fmt_uptime(seconds: float) -> str:
    d, rest = divmod(int(seconds), 86400)
    h, rest = divmod(rest, 3600)
    return f"{d} д {h} ч {rest // 60} мин" if d else f"{h} ч {rest // 60} мин"
