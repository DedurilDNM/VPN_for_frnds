import base64
import time
from urllib.parse import quote, urlencode

from .config import Settings
from .db import User
from .xray import FLOW, RealityKeys


def vless_link(u: User, s: Settings, keys: RealityKeys) -> str:
    q = urlencode({
        "encryption": "none", "flow": FLOW, "security": "reality", "sni": s.reality_sni,
        "fp": "chrome", "pbk": keys.public_key, "sid": keys.short_id, "type": "tcp",
    })
    return f"vless://{u.uuid}@{s.server_addr}:{s.vless_port}?{q}#{quote(s.title)}"


def sub_url(u: User, s: Settings) -> str:
    return f"{s.panel_url}/sub/{u.sub_token}"


def sub_body(u: User, s: Settings, keys: RealityKeys) -> str:
    return base64.b64encode(vless_link(u, s, keys).encode()).decode()


def sub_headers(u: User, s: Settings) -> dict[str, str]:
    title = base64.b64encode(s.title.encode()).decode()
    return {
        "profile-title": f"base64:{title}",
        "profile-update-interval": "12",
        "subscription-userinfo": f"upload=0; download=0; total=0; expire={u.expires_at or 0}",
        "content-disposition": 'attachment; filename="vpn.txt"',
        "cache-control": "no-store",
    }


def deep_links(u: User, s: Settings) -> dict[str, str]:
    url = sub_url(u, s)
    name = quote(s.title)
    return {
        "Hiddify": f"hiddify://import/{url}#{name}",
        "Happ": f"happ://add/{url}",
        "v2RayTun": f"v2raytun://import/{url}",
        "Streisand": f"streisand://import/{url}#{name}",
    }


def app_link(u: User, s: Settings) -> str:
    return f"voozduh://import?{urlencode({'server': s.panel_url, 'token': u.sub_token})}"


def profile(u: User, s: Settings, keys: RealityKeys) -> dict:
    """Профиль для Android-приложения. Параметры сервера — только активному пользователю."""
    p = {"username": u.username, "expires_at": u.expires_at, "active": u.is_active(), "server": None}
    if p["active"]:
        p["server"] = {
            "host": s.server_addr, "port": s.vless_port, "uuid": u.uuid, "flow": FLOW,
            "sni": s.reality_sni, "public_key": keys.public_key, "short_id": keys.short_id,
            "fingerprint": "chrome",
        }
    return p


def fmt_expiry(ts: int | None) -> str:
    return "бессрочно" if ts is None else time.strftime("%d.%m.%Y", time.localtime(ts))
