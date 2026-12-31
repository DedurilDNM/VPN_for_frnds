import base64
import time
from urllib.parse import quote, urlencode

from .config import Settings
from .db import User
from .xray import RealityKeys, client_flow, xhttp_path


def vless_link(u: User, s: Settings, keys: RealityKeys, uuid: str | None = None, name: str = "", mask: bool = False) -> str:
    """mask — запасной вход для «белых списков» (MASK_SNI)."""
    params = {"encryption": "none"}
    if client_flow(s):
        params["flow"] = client_flow(s)
    params.update({"security": "reality", "sni": s.mask_sni if mask else s.reality_sni, "fp": s.fingerprint,
                   "pbk": keys.public_key, "sid": keys.short_id, "type": s.transport})
    if s.transport == "xhttp":
        params.update({"path": xhttp_path(keys), "mode": "auto"})
    q = urlencode(params)
    title = " · ".join(x for x in (s.title, name, "белые списки" if mask else "") if x)
    return f"vless://{uuid or u.uuid}@{s.server_addr}:{s.mask_port if mask else s.vless_port}?{q}#{quote(title)}"


def sub_url(u: User, s: Settings) -> str:
    return f"{s.panel_url}/sub/{u.sub_token}"


def sub_body(u: User, s: Settings, keys: RealityKeys, uuid: str | None = None, name: str = "") -> str:
    urls = [vless_link(u, s, keys, uuid, name)]
    if s.mask_sni:
        urls.append(vless_link(u, s, keys, uuid, name, mask=True))
    return base64.b64encode("\n".join(urls).encode()).decode()


def link_url(token: str, s: Settings) -> str:
    """Подписка устройства-ссылки (свой ключ)."""
    return f"{s.panel_url}/sub/{token}"


def link_deep_links(url: str) -> dict[str, str]:
    return {"Happ": f"happ://add/{url}", "v2RayTun": f"v2raytun://import/{url}"}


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
    # Только клиенты на ядре Xray: sing-box (Hiddify, Streisand) не проходит Reality у Xray >= 26.9.8
    url = sub_url(u, s)
    return {
        "Happ": f"happ://add/{url}",
        "v2RayTun": f"v2raytun://import/{url}",
    }


def app_link(u: User, s: Settings) -> str:
    return f"voozduh://import?{urlencode({'server': s.panel_url, 'token': u.sub_token})}"


def profile(u: User, s: Settings, keys: RealityKeys, uuid: str | None = None, used_month: int = 0) -> dict:
    """Профиль для приложения. uuid — устройства (иначе ключ самого пользователя). Сервер — только активному."""
    reason = ("disabled" if not u.enabled else "expired" if u.is_expired() else
              "quota" if u.quota_exceeded() else None)
    p = {"username": u.username, "expires_at": u.expires_at, "active": u.is_active(), "server": None,
         "reason": reason, "traffic_month": used_month, "monthly_gb": u.monthly_gb}
    if p["active"]:
        p["server"] = {
            "host": s.server_addr, "port": s.vless_port, "uuid": uuid or u.uuid, "flow": client_flow(s),
            "sni": s.reality_sni, "public_key": keys.public_key, "short_id": keys.short_id,
            "fingerprint": s.fingerprint, "network": s.transport,
            "path": xhttp_path(keys) if s.transport == "xhttp" else "",
        }
    return p


def fmt_time(ts: int | None) -> str:
    return "—" if not ts else time.strftime("%d.%m %H:%M", time.localtime(ts))


def fmt_expiry(ts: int | None) -> str:
    return "бессрочно" if ts is None else time.strftime("%d.%m.%Y", time.localtime(ts))


def fmt_bytes(n: int) -> str:
    size = float(n or 0)
    for unit in ("Б", "КБ", "МБ", "ГБ"):
        if size < 1024:
            return f"{size:.0f} {unit}" if unit in ("Б", "КБ") else f"{size:.1f} {unit}"
        size /= 1024
    return f"{size:.2f} ТБ"
