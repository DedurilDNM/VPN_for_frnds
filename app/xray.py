import base64
import json
import logging
import os
import re
import secrets
import subprocess
import threading
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import parse_qs, unquote, urlsplit

from cryptography.hazmat.primitives.asymmetric.x25519 import X25519PrivateKey
from cryptography.hazmat.primitives.serialization import Encoding, PrivateFormat, PublicFormat, NoEncryption

from .config import Settings
from .db import User

log = logging.getLogger("xray")
FLOW = "xtls-rprx-vision"


def _b64(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).decode().rstrip("=")


@dataclass
class RealityKeys:
    private_key: str
    public_key: str
    short_id: str

    @classmethod
    def generate(cls) -> "RealityKeys":
        k = X25519PrivateKey.generate()
        priv = k.private_bytes(Encoding.Raw, PrivateFormat.Raw, NoEncryption())
        pub = k.public_key().public_bytes(Encoding.Raw, PublicFormat.Raw)
        return cls(_b64(priv), _b64(pub), secrets.token_hex(8))

    @classmethod
    def load_or_create(cls, path: Path) -> "RealityKeys":
        if path.exists():
            return cls(**json.loads(path.read_text()))
        keys = cls.generate()
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(json.dumps(keys.__dict__))
        os.chmod(path, 0o600)
        return keys


def xhttp_path(keys: RealityKeys) -> str:
    return f"/{keys.short_id}"


def client_flow(s: Settings) -> str:
    """Vision работает только поверх RAW/TCP."""
    return FLOW if s.transport == "tcp" else ""


# Сервисы, которым нужен российский IP (Крым они блокируют, а с рижским IP — не тот регион; банки — подозрительный вход).
# Идут через российский выход (RU_EXIT), если он настроен. Домены с поддоменами.
RU_EXIT_DOMAINS = [
    # Mobile Legends: Bang Bang (Moonton)
    "domain:mobilelegends.com", "domain:moonton.com", "domain:youngjoygame.com", "domain:mlbb.com",
    # FACEIT (сайт, клиент, античит)
    "domain:faceit.com", "domain:faceit-cdn.net", "domain:faceit.cloud", "domain:faceitusercontent.com",
    # Банки: с зарубежного IP приложения банков просят подтверждение, режут вход или переводы
    "domain:sberbank.ru", "domain:sberbank.com", "domain:sber.ru", "domain:sbrf.ru",
    "domain:tbank.ru", "domain:tinkoff.ru", "domain:tbank-online.com", "domain:tcsbank.ru",
    "domain:vtb.ru", "domain:vtb.com", "domain:vtb24.ru", "domain:open.ru",
    "domain:alfabank.ru", "domain:alfabank.com", "domain:alfadirect.ru",
    "domain:gazprombank.ru", "domain:gpb.ru", "domain:raiffeisen.ru", "domain:pochtabank.ru",
    "domain:sovcombank.ru", "domain:halvacard.ru", "domain:rshb.ru", "domain:mkb.ru",
    "domain:psbank.ru", "domain:rosbank.ru", "domain:uralsib.ru", "domain:mtsbank.ru",
    # Платежи: СБП и «Мир», ЮMoney/ЮKassa, CloudPayments, Госуслуги
    "domain:nspk.ru", "domain:mironline.ru", "domain:privetmir.ru",
    "domain:yoomoney.ru", "domain:yookassa.ru", "domain:cloudpayments.ru", "domain:gosuslugi.ru",
]


def ru_exit_domains(s: Settings) -> list[str]:
    extra = [f"domain:{d.strip().lower()}" for d in s.ru_exit_domains.split(",") if d.strip()]
    return RU_EXIT_DOMAINS + [d for d in extra if d not in RU_EXIT_DOMAINS]


def vless_outbound(url: str, tag: str) -> dict:
    """vless://uuid@host:port?security=reality&sni=..&pbk=..&sid=..&fp=..&type=tcp&flow=.. -> outbound xray."""
    u = urlsplit(url)
    q = {k: v[0] for k, v in parse_qs(u.query).items()}
    if u.scheme != "vless" or not u.hostname or not u.port or not u.username or q.get("security") != "reality":
        raise ValueError("RU_EXIT: нужна ссылка vless://...?security=reality из relay/exit.sh")
    uid = unquote(u.username)
    # строгая проверка: при вставке строку легко склеить с ещё одной копией
    if not re.fullmatch(r"[0-9a-fA-F-]{36}", uid) or q.get("flow", "") not in ("", "xtls-rprx-vision") \
            or not re.fullmatch(r"[A-Za-z0-9_-]{20,64}", q.get("pbk", "")) \
            or not re.fullmatch(r"[0-9a-f]{0,16}", q.get("sid", "")) or url.count("vless://") != 1:
        raise ValueError("RU_EXIT: строка повреждена (вставлена дважды или обрезана) — скопируй заново из relay/exit.sh")
    user = {"id": uid, "encryption": "none"}
    if q.get("flow"):
        user["flow"] = q["flow"]
    return {
        "tag": tag, "protocol": "vless",
        "settings": {"vnext": [{"address": u.hostname, "port": u.port, "users": [user]}]},
        "streamSettings": {"network": q.get("type", "tcp"), "security": "reality", "realitySettings": {
            "serverName": q.get("sni", ""), "fingerprint": q.get("fp", "chrome"),
            "publicKey": q.get("pbk", ""), "shortId": q.get("sid", "")}},
    }


def build_config(users: list[User], s: Settings, keys: RealityKeys, devices: dict | None = None) -> dict:
    """devices: user_id -> [Device]; у каждого устройства свой клиент (email `логин#id`, статистика — по логину)."""
    flow = client_flow(s)
    extra = {"flow": flow} if flow else {}
    clients = []
    for u in users:
        if not u.is_active():
            continue
        clients.append({"id": u.uuid, "email": u.username, **extra})  # ссылки / старые версии приложения
        for d in (devices or {}).get(u.id, []):
            clients.append({"id": d.uuid, "email": f"{u.username}#{d.id}", **extra})
    stream = {
        "network": s.transport,
        "security": "reality",
        "realitySettings": {
            "show": False,
            "dest": s.reality_dest,
            "xver": 0,
            "serverNames": [s.reality_sni],
            "privateKey": keys.private_key,
            "shortIds": [keys.short_id],
        },
    }
    if s.transport == "xhttp":
        stream["xhttpSettings"] = {"path": xhttp_path(keys), "mode": "auto"}

    def inbound(tag: str, port: int, stream_settings: dict) -> dict:
        return {"tag": tag, "listen": "0.0.0.0", "port": port, "protocol": "vless",
                "settings": {"clients": clients, "decryption": "none"},
                "streamSettings": stream_settings,
                "sniffing": {"enabled": True, "destOverride": ["http", "tls", "quic"]}}

    inbounds = [inbound("vless-reality", s.vless_port, stream)]
    if s.mask_sni:  # запасной вход для «белых списков»: отличается только портом и сайтом-маской
        inbounds.append(inbound("vless-mask", s.mask_port, {**stream, "realitySettings": {
            **stream["realitySettings"], "dest": s.mask_dest or f"{s.mask_sni}:443", "serverNames": [s.mask_sni]}}))
    outbounds = [
        {"protocol": "freedom", "tag": "direct"},
        {"protocol": "blackhole", "tag": "block"},
    ]
    rules = [
        {"type": "field", "ip": ["geoip:private"], "outboundTag": "block"},
        {"type": "field", "protocol": ["bittorrent"], "outboundTag": "block"},
    ]
    if s.ru_exit:
        try:
            outbounds.append(vless_outbound(s.ru_exit, "ru-exit"))
            rules.append({"type": "field", "domain": ru_exit_domains(s), "outboundTag": "ru-exit"})
        except ValueError as e:  # кривая строка в .env не должна ронять весь VPN
            log.error("%s — российский выход выключен", e)
    return {
        "log": {"loglevel": s.xray_loglevel},
        # счётчики трафика по пользователям (email = логин); панель читает их через API на 127.0.0.1
        "stats": {},
        "api": {"tag": "api", "listen": f"127.0.0.1:{s.xray_api_port}", "services": ["StatsService"]},
        "policy": {"levels": {"0": {"statsUserUplink": True, "statsUserDownlink": True}}},
        "inbounds": inbounds,
        "outbounds": outbounds,
        # IPIfNonMatch: домен, указывающий на приватный адрес (localtest.me -> 127.0.0.1), тоже блокируется
        "routing": {"domainStrategy": "IPIfNonMatch", "rules": rules},
    }


class XrayError(RuntimeError):
    pass


Traffic = dict[str, list[int]]  # логин -> [up, down] в байтах


def parse_stats(text: str) -> Traffic:
    """Разбирает вывод `xray api statsquery` (имена вида user>>>логин>>>traffic>>>uplink)."""
    out: Traffic = {}
    for item in json.loads(text or "{}").get("stat") or []:
        parts = str(item.get("name", "")).split(">>>")
        if len(parts) != 4 or parts[0] != "user" or parts[2] != "traffic":
            continue
        parts[1] = parts[1].split("#", 1)[0]  # логин#устройство -> логин
        value = int(item.get("value") or 0)  # protojson отдаёт int64 строкой, нули опускает
        pair = out.setdefault(parts[1], [0, 0])
        pair[0 if parts[3] == "uplink" else 1] += value
    return out


def merge_traffic(into: Traffic, add: Traffic) -> Traffic:
    for name, (up, down) in add.items():
        pair = into.setdefault(name, [0, 0])
        pair[0] += up
        pair[1] += down
    return into


class XrayRunner:
    """Держит xray дочерним процессом; apply() валидирует конфиг и перезапускает только при изменениях."""

    def __init__(self, binary: str, config_path: Path, api: str | None = None):
        self.binary, self.config_path, self.api = binary, config_path, api
        self._proc: subprocess.Popen | None = None
        self._current: str | None = None
        self._lock = threading.Lock()
        self._pending: Traffic = {}  # снято перед перезапуском xray, ещё не отдано панели

    def apply(self, config: dict) -> bool:
        text = json.dumps(config, indent=2)
        with self._lock:
            if text == self._current and self.running():
                return False
            tmp = self.config_path.with_suffix(".tmp.json")
            tmp.write_text(text)
            os.chmod(tmp, 0o600)
            r = subprocess.run([self.binary, "run", "-test", "-c", str(tmp)],
                               capture_output=True, text=True, timeout=30)
            if r.returncode != 0:
                tmp.unlink(missing_ok=True)
                raise XrayError(f"invalid xray config: {(r.stdout + r.stderr)[-500:]}")
            os.replace(tmp, self.config_path)
            merge_traffic(self._pending, self._query())  # перезапуск обнулит счётчики — снимаем до него
            self._stop()
            self._proc = subprocess.Popen([self.binary, "run", "-c", str(self.config_path)])
            self._current = text
            log.info("xray (re)started, pid=%s", self._proc.pid)
            return True

    def running(self) -> bool:
        return self._proc is not None and self._proc.poll() is None

    def collect_traffic(self) -> Traffic:
        """Трафик с прошлого вызова (счётчики xray сбрасываются при чтении)."""
        with self._lock:
            out = merge_traffic(self._pending, self._query())
            self._pending = {}
            return out

    def _query(self) -> Traffic:
        if not self.api or not self.running():
            return {}
        try:
            r = subprocess.run([self.binary, "api", "statsquery", f"--server={self.api}", "-pattern", "user>>>", "-reset"],
                               capture_output=True, text=True, timeout=10)
            if r.returncode != 0:
                log.warning("xray statsquery failed: %s", (r.stdout + r.stderr)[-300:])
                return {}
            return parse_stats(r.stdout)
        except (subprocess.SubprocessError, OSError, ValueError) as e:
            log.warning("xray statsquery failed: %s", e)
            return {}

    def _stop(self) -> None:
        if self._proc and self._proc.poll() is None:
            self._proc.terminate()
            try:
                self._proc.wait(5)
            except subprocess.TimeoutExpired:
                self._proc.kill()
                self._proc.wait()
        self._proc = None

    def stop(self) -> None:
        with self._lock:
            self._stop()
            self._current = None


class NullRunner:
    """Для тестов/режима без xray."""

    def __init__(self):
        self.applied: list[dict] = []
        self.traffic: Traffic = {}  # тесты кладут сюда «счётчики xray»

    def apply(self, config: dict) -> bool:
        if self.applied and self.applied[-1] == config:
            return False
        self.applied.append(config)
        return True

    def running(self) -> bool:
        return True

    def collect_traffic(self) -> Traffic:
        out, self.traffic = self.traffic, {}
        return out

    def stop(self) -> None:
        pass
