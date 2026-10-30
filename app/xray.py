import base64
import json
import logging
import os
import secrets
import subprocess
import threading
from dataclasses import dataclass
from pathlib import Path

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


def build_config(users: list[User], s: Settings, keys: RealityKeys) -> dict:
    flow = client_flow(s)
    clients = [{"id": u.uuid, "email": u.username, **({"flow": flow} if flow else {})}
               for u in users if u.is_active()]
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
    return {
        "log": {"loglevel": s.xray_loglevel},
        "inbounds": [{
            "tag": "vless-reality",
            "listen": "0.0.0.0",
            "port": s.vless_port,
            "protocol": "vless",
            "settings": {"clients": clients, "decryption": "none"},
            "streamSettings": stream,
            "sniffing": {"enabled": True, "destOverride": ["http", "tls", "quic"]},
        }],
        "outbounds": [
            {"protocol": "freedom", "tag": "direct"},
            {"protocol": "blackhole", "tag": "block"},
        ],
        # IPIfNonMatch: домен, указывающий на приватный адрес (localtest.me -> 127.0.0.1), тоже блокируется
        "routing": {"domainStrategy": "IPIfNonMatch", "rules": [
            {"type": "field", "ip": ["geoip:private"], "outboundTag": "block"},
            {"type": "field", "protocol": ["bittorrent"], "outboundTag": "block"},
        ]},
    }


class XrayError(RuntimeError):
    pass


class XrayRunner:
    """Держит xray дочерним процессом; apply() валидирует конфиг и перезапускает только при изменениях."""

    def __init__(self, binary: str, config_path: Path):
        self.binary, self.config_path = binary, config_path
        self._proc: subprocess.Popen | None = None
        self._current: str | None = None
        self._lock = threading.Lock()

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
            self._stop()
            self._proc = subprocess.Popen([self.binary, "run", "-c", str(self.config_path)])
            self._current = text
            log.info("xray (re)started, pid=%s", self._proc.pid)
            return True

    def running(self) -> bool:
        return self._proc is not None and self._proc.poll() is None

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

    def apply(self, config: dict) -> bool:
        if self.applied and self.applied[-1] == config:
            return False
        self.applied.append(config)
        return True

    def running(self) -> bool:
        return True

    def stop(self) -> None:
        pass
