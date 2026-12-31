import os
import secrets
from dataclasses import dataclass, field
from pathlib import Path


def _bool(v: str | None, default: bool) -> bool:
    return default if v is None else v.strip().lower() in ("1", "true", "yes", "on")


@dataclass
class Settings:
    data_dir: Path = Path("data")
    server_addr: str = "127.0.0.1"          # IP/домен, куда подключаются VPN-клиенты
    panel_url: str = "http://127.0.0.1:8000"  # публичный URL панели (для ссылок подписки)
    admin_user: str = "admin"
    admin_password: str = ""
    admin_path: str = "/admin"
    secret_key: str = field(default_factory=lambda: secrets.token_hex(32))
    vless_port: int = 443
    # xhttp — трафик внутри одного HTTP/2-соединения (DPI в РФ режет поток новых TCP+Vision соединений);
    # tcp — классический VLESS+Vision
    transport: str = "xhttp"
    # uTLS-отпечаток клиента Reality. firefox: с chrome на Android «подключено, но нет трафика»
    # (проверено на телефоне; amnezia-client#2704). Сервер Xray >= 26.9.8 принимает chrome/firefox/safari.
    fingerprint: str = "firefox"
    reality_dest: str = "www.microsoft.com:443"
    reality_sni: str = "www.microsoft.com"
    xray_bin: str = "xray"
    xray_loglevel: str = "warning"
    xray_enabled: bool = True
    xray_api_port: int = 10085   # API статистики Xray, только 127.0.0.1
    cookie_secure: bool = True
    sync_interval: int = 60
    title: str = "VOOZDUH VPN"
    # запасной вход для «белых списков» мобильных операторов: те же ключи, но другой порт и маскировка под
    # разрешённый российский сайт. Пусто — выключен. Помогает, только если оператор пропускает сам IP моста.
    mask_sni: str = ""
    mask_port: int = 443
    mask_dest: str = ""   # откуда брать настоящий TLS-ответ сайта; пусто — <MASK_SNI>:443
    # российский выход (relay/exit.sh на мосту): vless://... — через него идут RU_EXIT_DOMAINS; пусто — выключено
    ru_exit: str = ""
    ru_exit_domains: str = ""   # доп. домены через запятую (к встроенному списку игр)
    # открытый ключ Ed25519 (DER, base64), которым CI подписывает Windows-сборки; закрытый — только в секретах GitHub
    update_public_key: str = "MCowBQYDK2VwAyEA+wH2C4NQCOmdm8MgPknTIQXxr5FuIKHbgwquyWO5E5I="

    @classmethod
    def from_env(cls) -> "Settings":
        e = os.environ.get
        s = cls(
            data_dir=Path(e("DATA_DIR", "data")),
            server_addr=e("SERVER_ADDR", cls.server_addr),
            panel_url=e("PANEL_URL", cls.panel_url).rstrip("/"),
            admin_user=e("ADMIN_USER", cls.admin_user),
            admin_password=e("ADMIN_PASSWORD", ""),
            admin_path="/" + e("ADMIN_PATH", "admin").strip("/"),
            secret_key=e("SECRET_KEY") or secrets.token_hex(32),
            vless_port=int(e("VLESS_PORT", "443")),
            transport=e("TRANSPORT", cls.transport),
            fingerprint=e("FINGERPRINT", cls.fingerprint),
            reality_dest=e("REALITY_DEST", cls.reality_dest),
            reality_sni=e("REALITY_SNI", cls.reality_sni),
            xray_bin=e("XRAY_BIN", cls.xray_bin),
            xray_loglevel=e("XRAY_LOGLEVEL", cls.xray_loglevel),
            xray_enabled=_bool(e("XRAY_ENABLED"), True),
            xray_api_port=int(e("XRAY_API_PORT", "10085")),
            cookie_secure=_bool(e("COOKIE_SECURE"), True),
            sync_interval=int(e("SYNC_INTERVAL", "60")),
            title=e("TITLE", cls.title),
            mask_sni=e("MASK_SNI", "").strip().lower(),
            mask_port=int(e("MASK_PORT") or "443"),
            mask_dest=e("MASK_DEST", "").strip(),
            ru_exit=e("RU_EXIT", "").strip(),
            ru_exit_domains=e("RU_EXIT_DOMAINS", ""),
        )
        if s.transport not in ("xhttp", "tcp"):
            raise RuntimeError("TRANSPORT must be xhttp or tcp")
        if s.mask_sni and s.mask_port == s.vless_port:
            raise RuntimeError("MASK_PORT must differ from VLESS_PORT")
        if len(s.admin_password) < 8:
            raise RuntimeError("ADMIN_PASSWORD must be set (min 8 chars)")
        return s
