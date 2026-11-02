import secrets
import sqlite3
import threading
import time
import uuid
from dataclasses import dataclass
from pathlib import Path

from .security import hash_password, verify_password

_DUMMY_HASH = hash_password("timing-equalizer")

SCHEMA = """
CREATE TABLE IF NOT EXISTS users (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    username TEXT NOT NULL UNIQUE COLLATE NOCASE,
    password_hash TEXT NOT NULL,
    uuid TEXT NOT NULL UNIQUE,
    sub_token TEXT NOT NULL UNIQUE,
    enabled INTEGER NOT NULL DEFAULT 1,
    expires_at INTEGER,
    note TEXT NOT NULL DEFAULT '',
    created_at INTEGER NOT NULL,
    trusted INTEGER NOT NULL DEFAULT 0, -- 1: ссылки для Happ/v2RayTun и без лимита устройств
    max_devices INTEGER NOT NULL DEFAULT 2,
    monthly_gb INTEGER,                 -- лимит трафика на месяц, ГБ; NULL — без лимита
    quota_month TEXT                    -- YYYY-MM, в котором лимит исчерпан (доступ закрыт до конца месяца)
);
CREATE TABLE IF NOT EXISTS devices (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id INTEGER NOT NULL,
    device_id TEXT NOT NULL,          -- случайный id установки приложения
    platform TEXT NOT NULL DEFAULT '',
    name TEXT NOT NULL DEFAULT '',
    uuid TEXT NOT NULL UNIQUE,        -- свой клиент VLESS у каждого устройства
    token TEXT NOT NULL UNIQUE,
    created_at INTEGER NOT NULL,
    last_seen INTEGER NOT NULL,
    UNIQUE (user_id, device_id)
);
CREATE TABLE IF NOT EXISTS traffic (
    user_id INTEGER NOT NULL,
    month TEXT NOT NULL,             -- YYYY-MM
    up INTEGER NOT NULL DEFAULT 0,   -- байты
    down INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (user_id, month)
);
"""


@dataclass
class User:
    id: int
    username: str
    password_hash: str
    uuid: str
    sub_token: str
    enabled: bool
    expires_at: int | None
    note: str
    created_at: int
    trusted: bool = False
    max_devices: int = 2
    monthly_gb: int | None = None
    quota_month: str | None = None

    def is_expired(self, now: float | None = None) -> bool:
        return self.expires_at is not None and self.expires_at <= (now or time.time())

    def quota_exceeded(self, now: float | None = None) -> bool:
        """Лимит трафика исчерпан в текущем месяце (с 1-го числа доступ возвращается сам)."""
        return self.quota_month is not None and self.quota_month == time.strftime("%Y-%m", time.localtime(now))

    def is_active(self, now: float | None = None) -> bool:
        return self.enabled and not self.is_expired(now) and not self.quota_exceeded(now)


@dataclass
class Device:
    id: int
    user_id: int
    device_id: str
    platform: str
    name: str
    uuid: str
    token: str
    created_at: int
    last_seen: int


class UserExists(Exception):
    pass


class DeviceLimit(Exception):
    """Все слоты устройств заняты (ссылками — их отключает только админ)."""


GB = 1024 ** 3
LINK = "link"  # platform устройства-ссылки (подписка для Happ/v2RayTun)


class DB:
    def __init__(self, path: Path):
        path.parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(path, check_same_thread=False, isolation_level=None)
        self._conn.row_factory = sqlite3.Row
        self._lock = threading.Lock()
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.executescript(SCHEMA)
            cols = {r[1] for r in self._conn.execute("PRAGMA table_info(users)")}
            if "trusted" not in cols:  # база создана до появления колонки
                self._conn.execute("ALTER TABLE users ADD COLUMN trusted INTEGER NOT NULL DEFAULT 0")
            if "max_devices" not in cols:
                self._conn.execute("ALTER TABLE users ADD COLUMN max_devices INTEGER NOT NULL DEFAULT 2")
            if "monthly_gb" not in cols:
                self._conn.execute("ALTER TABLE users ADD COLUMN monthly_gb INTEGER")
                self._conn.execute("ALTER TABLE users ADD COLUMN quota_month TEXT")

    def _q(self, sql: str, args: tuple = ()) -> list[sqlite3.Row]:
        with self._lock:
            return self._conn.execute(sql, args).fetchall()

    @staticmethod
    def _user(row) -> User | None:
        if row is None:
            return None
        d = dict(row)
        d["enabled"] = bool(d["enabled"])
        d["trusted"] = bool(d.get("trusted", 0))
        d.setdefault("max_devices", 2)
        d.setdefault("monthly_gb", None)
        d.setdefault("quota_month", None)
        return User(**d)

    def create_user(self, username: str, password: str, days: int | None = None, note: str = "",
                    trusted: bool = False) -> User:
        expires = int(time.time() + days * 86400) if days else None
        try:
            rows = self._q(
                "INSERT INTO users(username,password_hash,uuid,sub_token,expires_at,note,created_at,trusted)"
                " VALUES(?,?,?,?,?,?,?,?) RETURNING *",
                (username, hash_password(password), str(uuid.uuid4()), secrets.token_urlsafe(24),
                 expires, note, int(time.time()), int(trusted)),
            )
        except sqlite3.IntegrityError as e:
            raise UserExists(username) from e
        return self._user(rows[0])

    def get(self, user_id: int) -> User | None:
        rows = self._q("SELECT * FROM users WHERE id=?", (user_id,))
        return self._user(rows[0] if rows else None)

    def by_username(self, username: str) -> User | None:
        rows = self._q("SELECT * FROM users WHERE username=?", (username,))
        return self._user(rows[0] if rows else None)

    def by_token(self, token: str) -> User | None:
        rows = self._q("SELECT * FROM users WHERE sub_token=?", (token,))
        return self._user(rows[0] if rows else None)

    def list(self) -> list[User]:
        return [self._user(r) for r in self._q("SELECT * FROM users ORDER BY id")]

    def authenticate(self, username: str, password: str) -> User | None:
        u = self.by_username(username)
        # scrypt и для несуществующего логина — время ответа не выдаёт, есть ли пользователь
        ok = verify_password(password, u.password_hash if u else _DUMMY_HASH)
        return u if u and ok else None

    def set_enabled(self, user_id: int, enabled: bool) -> None:
        self._q("UPDATE users SET enabled=? WHERE id=?", (int(enabled), user_id))

    def set_password(self, user_id: int, password: str) -> None:
        """Новый пароль выкидывает все устройства: войти можно только с ним."""
        self._q("UPDATE users SET password_hash=? WHERE id=?", (hash_password(password), user_id))
        self.rotate(user_id)

    def set_expiry(self, user_id: int, days: int | None) -> None:
        expires = int(time.time() + days * 86400) if days else None
        self._q("UPDATE users SET expires_at=? WHERE id=?", (expires, user_id))

    def rotate(self, user_id: int) -> None:
        """«Новые ключи»: отключить все устройства пользователя."""
        self.rotate_legacy(user_id)
        self._q("DELETE FROM devices WHERE user_id=?", (user_id,))

    def rotate_legacy(self, user_id: int) -> None:
        """Ключи самого пользователя: ссылки/подписка и приложения без device_id (старые версии)."""
        self._q("UPDATE users SET uuid=?, sub_token=? WHERE id=?",
                (str(uuid.uuid4()), secrets.token_urlsafe(24), user_id))

    def set_trusted(self, user_id: int, trusted: bool) -> None:
        self._q("UPDATE users SET trusted=? WHERE id=?", (int(trusted), user_id))
        if not trusted:  # уже розданные ссылки должны перестать работать
            self.rotate(user_id)

    def delete(self, user_id: int) -> None:
        self._q("DELETE FROM devices WHERE user_id=?", (user_id,))
        self._q("DELETE FROM users WHERE id=?", (user_id,))

    # ---------- устройства ----------
    def set_max_devices(self, user_id: int, n: int) -> None:
        self._q("UPDATE users SET max_devices=? WHERE id=?", (n, user_id))
        keep = self.devices(user_id)[:n]  # лишние (давно не использованные) отключаются сразу
        ids = [d.id for d in keep] or [0]
        self._q(f"DELETE FROM devices WHERE user_id=? AND id NOT IN ({','.join('?' * len(ids))})", (user_id, *ids))

    def devices(self, user_id: int) -> "list[Device]":
        """Устройства пользователя, недавно использованные — первыми."""
        return [Device(**dict(r)) for r in
                self._q("SELECT * FROM devices WHERE user_id=? ORDER BY last_seen DESC, id DESC", (user_id,))]

    def all_devices(self) -> dict[int, "list[Device]"]:
        out: dict[int, list] = {}
        for r in self._q("SELECT * FROM devices ORDER BY id"):
            out.setdefault(r["user_id"], []).append(Device(**dict(r)))
        return out

    def device_login(self, u: User, device_id: str, platform: str = "", name: str = "") -> Device:
        """Вход с устройства: прежнее устройство — новый токен; новое — свой uuid, сверх лимита
        отключается самое давно не использованное приложение. Ссылки (выдал админ) сами не вытесняются:
        если все слоты заняты ссылками — DeviceLimit."""
        now = int(time.time())
        token = secrets.token_urlsafe(24)
        rows = self._q("UPDATE devices SET token=?, last_seen=?, platform=?, name=? WHERE user_id=? AND device_id=?"
                       " AND platform != ? RETURNING *", (token, now, platform, name, u.id, device_id, LINK))
        if rows:
            return Device(**dict(rows[0]))
        devs = self.devices(u.id)
        apps = [d for d in devs if d.platform != LINK]  # недавно использованные — первыми
        extra = len(devs) - (u.max_devices - 1)
        if extra > len(apps):
            raise DeviceLimit(u.max_devices)
        for old in (apps[-extra:] if extra > 0 else []):
            self._q("DELETE FROM devices WHERE id=?", (old.id,))
        rows = self._q("INSERT INTO devices(user_id,device_id,platform,name,uuid,token,created_at,last_seen)"
                       " VALUES(?,?,?,?,?,?,?,?) RETURNING *",
                       (u.id, device_id, platform, name, str(uuid.uuid4()), token, now, now))
        return Device(**dict(rows[0]))

    def create_link(self, u: User, name: str) -> Device:
        """Ссылка-подписка для устройства (Happ/v2RayTun): свой uuid и токен, считается в лимит устройств."""
        if not u.trusted and len(self.devices(u.id)) >= u.max_devices:
            raise DeviceLimit(u.max_devices)
        now = int(time.time())
        rows = self._q("INSERT INTO devices(user_id,device_id,platform,name,uuid,token,created_at,last_seen)"
                       " VALUES(?,?,?,?,?,?,?,?) RETURNING *",
                       (u.id, "link:" + secrets.token_hex(8), LINK, name, str(uuid.uuid4()),
                        secrets.token_urlsafe(24), now, now))
        return Device(**dict(rows[0]))

    def by_link_token(self, token: str) -> tuple[User, Device] | None:
        rows = self._q("SELECT * FROM devices WHERE token=? AND platform=?", (token, LINK))
        if not rows:
            return None
        d = Device(**dict(rows[0]))
        u = self.get(d.user_id)
        return (u, d) if u else None

    def by_device_token(self, token: str) -> tuple[User, Device] | None:
        """Токен приложения (не ссылки)."""
        rows = self._q("SELECT * FROM devices WHERE token=? AND platform != ?", (token, LINK))
        if not rows:
            return None
        d = Device(**dict(rows[0]))
        u = self.get(d.user_id)
        return (u, d) if u else None

    def delete_device(self, user_id: int, device_pk: int) -> bool:
        return bool(self._q("DELETE FROM devices WHERE id=? AND user_id=? RETURNING id", (device_pk, user_id)))

    def touch_device(self, device_id: int) -> None:
        self._q("UPDATE devices SET last_seen=? WHERE id=?", (int(time.time()), device_id))

    # ---------- трафик ----------
    def add_traffic(self, stats: dict, month: str) -> None:
        """stats: логин -> [up, down] с прошлого сбора. Удалённых (неизвестных) пропускаем."""
        for name, (up, down) in stats.items():
            u = self.by_username(name.split("#", 1)[0])  # логин#устройство -> логин
            if u and (up or down):
                self._q("INSERT INTO traffic(user_id,month,up,down) VALUES(?,?,?,?)"
                        " ON CONFLICT(user_id,month) DO UPDATE SET up=up+excluded.up, down=down+excluded.down",
                        (u.id, month, up, down))

    def traffic_by_user(self, month: str | None = None) -> dict[int, int]:
        """user_id -> байт (вверх+вниз) за месяц или за всё время."""
        sql = "SELECT user_id, SUM(up+down) AS b FROM traffic" + (" WHERE month=?" if month else "") + " GROUP BY user_id"
        return {r["user_id"]: r["b"] for r in self._q(sql, (month,) if month else ())}

    # ---------- лимит трафика на месяц ----------
    def set_quota(self, user_id: int, gb: int | None, month: str) -> None:
        """Новый лимит; если с ним доступ снова в рамках — открываем сразу, не ждём 1-го числа."""
        self._q("UPDATE users SET monthly_gb=? WHERE id=?", (gb, user_id))
        used = self.traffic_by_user(month).get(user_id, 0)
        if gb is None or used < gb * GB:
            self._q("UPDATE users SET quota_month=NULL WHERE id=?", (user_id,))

    def enforce_quotas(self, month: str) -> "list[str]":
        """Закрывает доступ тем, кто исчерпал лимит месяца. Возвращает их логины (нужна синхронизация xray)."""
        used = self.traffic_by_user(month)
        closed = []
        for u in self.list():
            if u.monthly_gb and u.quota_month != month and used.get(u.id, 0) >= u.monthly_gb * GB:
                self._q("UPDATE users SET quota_month=? WHERE id=?", (month, u.id))
                closed.append(u.username)
        return closed

    def traffic_total(self, month: str | None = None) -> int:
        """Весь трафик сервера (включая удалённых пользователей) за месяц или за всё время."""
        sql = "SELECT COALESCE(SUM(up+down),0) AS b FROM traffic" + (" WHERE month=?" if month else "")
        return self._q(sql, (month,) if month else ())[0]["b"]
