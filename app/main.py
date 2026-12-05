import asyncio
import base64
import contextlib
import hashlib
import hmac
import io
import json
import os
import logging
import re
import secrets
import shutil
import time
import zipfile
from contextlib import asynccontextmanager
from dataclasses import replace
from pathlib import Path
from urllib.parse import urlsplit

import segno
from itsdangerous import BadSignature, URLSafeTimedSerializer
from fastapi import FastAPI, File, Form, HTTPException, Request, UploadFile
from fastapi.responses import FileResponse, HTMLResponse, JSONResponse, PlainTextResponse, RedirectResponse, Response
from pydantic import BaseModel
from fastapi.staticfiles import StaticFiles
from fastapi.templating import Jinja2Templates
from starlette.middleware.sessions import SessionMiddleware

from . import links, sysinfo
from .config import Settings
from .db import DB, LINK, DeviceLimit, UserExists
from .security import RateLimiter, generate_password
from .xray import NullRunner, RealityKeys, XrayRunner, build_config

log = logging.getLogger("panel")
HERE = Path(__file__).parent
USERNAME_RE = re.compile(r"^[A-Za-z0-9_.-]{3,32}$")
MIN_PASSWORD = 6
MAX_APK = 150 * 1024 * 1024
MAX_WINDOWS_EXE = 300 * 1024 * 1024
MAX_CRED = 128
DEVICE_ID_RE = re.compile(r"^[A-Za-z0-9_-]{8,64}$")
MAX_DEVICES = 10


class LoginIn(BaseModel):
    username: str
    password: str
    device_id: str = ""      # случайный id установки; пусто — старая версия приложения
    platform: str = ""       # android / windows
    device_name: str = ""


class DevicesIn(BaseModel):
    max: int


class UserIn(BaseModel):
    username: str
    password: str = ""
    days: int | None = None
    note: str = ""


class PasswordIn(BaseModel):
    password: str = ""


class ExpiryIn(BaseModel):
    days: int | None = None


def create_app(settings: Settings | None = None, runner=None) -> FastAPI:
    s = settings or Settings.from_env()
    s.data_dir.mkdir(parents=True, exist_ok=True)
    db = DB(s.data_dir / "panel.db")
    keys = RealityKeys.load_or_create(s.data_dir / "reality.json")
    if runner is None:
        runner = (XrayRunner(s.xray_bin, s.data_dir / "xray.json", api=f"127.0.0.1:{s.xray_api_port}")
                  if s.xray_enabled else NullRunner())
    limiter = RateLimiter(limit=5, window=60)
    apk_path = s.data_dir / "app" / "voozduh.apk"
    apk_meta_path = s.data_dir / "app" / "voozduh.json"
    win_path = s.data_dir / "app" / "voozduh-windows.exe"         # установщик Windows-приложения
    win_meta_path = s.data_dir / "app" / "voozduh-windows.json"
    admin_signer = URLSafeTimedSerializer(s.secret_key, salt="admin-api")
    tpl = Jinja2Templates(directory=HERE / "templates")
    tpl.env.globals.update(title=s.title, admin=s.admin_path, fmt_expiry=links.fmt_expiry, fmt_bytes=links.fmt_bytes,
                           fmt_time=links.fmt_time, link_url=lambda token: links.link_url(token, s))

    ru_exit_state = {"error": None}  # для страницы «Состояние сервера»

    def sync() -> None:
        users, devices = db.list(), db.all_devices()
        try:
            runner.apply(build_config(users, s, keys, devices))
            ru_exit_state["error"] = None
        except Exception as e:
            if not s.ru_exit:
                log.exception("xray sync failed")
                return
            # российский выход — дополнение: если xray его не принял, VPN всё равно должен работать
            log.error("xray не принял конфиг с российским выходом (RU_EXIT в .env) — запускаю без него: %s", e)
            ru_exit_state["error"] = str(e)[-300:]
            try:
                runner.apply(build_config(users, replace(s, ru_exit=""), keys, devices))
            except Exception:
                log.exception("xray sync failed")

    def collect_traffic() -> None:
        """Переносит счётчики xray в базу (по месяцам) и закрывает доступ исчерпавшим месячный лимит."""
        try:
            stats = runner.collect_traffic() if hasattr(runner, "collect_traffic") else {}
            month = time.strftime("%Y-%m")
            if stats:
                db.add_traffic(stats, month)
            closed = db.enforce_quotas(month)
            if closed:
                log.info("monthly traffic limit reached: %s", ", ".join(closed))
                sync()  # убрать их ключи (и ссылки) из xray — соединения рвутся сразу
        except Exception:
            log.exception("traffic collect failed")

    def prof(u, uuid: str | None = None) -> dict:
        return links.profile(u, s, keys, uuid=uuid, used_month=db.traffic_by_user(time.strftime("%Y-%m")).get(u.id, 0))

    def traffic_view() -> dict:
        collect_traffic()  # свежие цифры на момент открытия админки
        month = time.strftime("%Y-%m")
        return {"month": db.traffic_by_user(month), "total": db.traffic_by_user(),
                "sum_month": db.traffic_total(month), "sum_total": db.traffic_total()}

    async def ticker():
        while True:
            await asyncio.sleep(s.sync_interval)
            await asyncio.to_thread(sync)  # отключает просроченных + перезапускает упавший xray
            await asyncio.to_thread(collect_traffic)

    @asynccontextmanager
    async def lifespan(_app):
        sync()
        task = asyncio.create_task(ticker())
        yield
        task.cancel()
        with contextlib.suppress(asyncio.CancelledError):
            await task
        collect_traffic()  # не терять последнюю минуту при остановке панели
        runner.stop()

    app = FastAPI(lifespan=lifespan, docs_url=None, redoc_url=None, openapi_url=None)
    app.state.db, app.state.runner, app.state.keys, app.state.settings = db, runner, keys, s

    @app.middleware("http")
    async def origin_check(request: Request, call_next):
        if request.method == "POST":
            origin = request.headers.get("origin") or request.headers.get("referer")
            if origin and urlsplit(origin).netloc != request.headers.get("host"):
                return PlainTextResponse("bad origin", status_code=403)
        resp = await call_next(request)
        resp.headers.setdefault("X-Frame-Options", "DENY")
        resp.headers.setdefault("X-Content-Type-Options", "nosniff")
        resp.headers.setdefault("Referrer-Policy", "same-origin")
        return resp

    app.add_middleware(SessionMiddleware, secret_key=s.secret_key, session_cookie="sid",
                       same_site="strict", https_only=s.cookie_secure, max_age=30 * 86400)
    app.mount("/static", StaticFiles(directory=HERE / "static"), name="static")

    def client_ip(request: Request) -> str:
        return request.client.host if request.client else "?"

    def redirect(url: str) -> RedirectResponse:
        return RedirectResponse(url, status_code=303)

    def flash(request: Request, msg: str) -> None:
        request.session["flash"] = msg

    def pop_flash(request: Request) -> str | None:
        return request.session.pop("flash", None)

    # ---------- кабинет друга ----------
    def session_stamp(u) -> str:
        # меняется при «Новые ключи» и смене пароля -> старые cookie перестают работать
        return u.sub_token[-8:] + u.password_hash[-8:]

    def current_user(request: Request):
        uid = request.session.get("uid")
        u = db.get(uid) if uid else None
        if uid and (not u or request.session.get("stamp") != session_stamp(u)):
            request.session.pop("uid", None)
            request.session.pop("stamp", None)
            return None
        return u

    @app.get("/healthz")
    def healthz():
        return {"ok": True, "xray": runner.running()}

    @app.get("/", response_class=HTMLResponse)
    def home(request: Request):
        u = current_user(request)
        if not u:
            return tpl.TemplateResponse(request, "login.html", {"error": pop_flash(request)})
        # ссылки (подписка, Happ/v2RayTun, вход одной кнопкой) — только проверенным: их можно размножить
        return tpl.TemplateResponse(request, "cabinet.html", {
            "u": u, "has_apk": apk_path.exists(), "has_windows": windows_meta() is not None,
            "used_month": db.traffic_by_user(time.strftime("%Y-%m")).get(u.id, 0),
            "my_links": [{"id": d.id, "name": d.name, "url": links.link_url(d.token, s),
                          "deep": links.link_deep_links(links.link_url(d.token, s))}
                         for d in db.devices(u.id) if d.platform == LINK],
            "sub_url": links.sub_url(u, s) if u.trusted else None,
            "deep": links.deep_links(u, s) if u.trusted else {},
            "app_link": links.app_link(u, s) if u.trusted else None,
        })

    @app.post("/login")
    def login(request: Request, username: str = Form(...), password: str = Form(...)):
        if len(username) > MAX_CRED or len(password) > MAX_CRED:
            flash(request, "Неверный логин или пароль")
            return redirect("/")
        if not limiter.hit(f"u:{client_ip(request)}:{username.lower()}"):
            flash(request, "Слишком много попыток, подождите минуту")
            return redirect("/")
        # любой вход начинается с чистого листа: прежний вход (другой пользователь) не должен «просвечивать»
        request.session.pop("uid", None)
        request.session.pop("stamp", None)
        if is_admin_creds(username.strip(), password):  # одна страница входа для всех, как в приложении
            request.session["admin"] = True
            return redirect(A + "/")
        u = db.authenticate(username.strip(), password)
        if not u:
            flash(request, "Неверный логин или пароль")
            return redirect("/")
        request.session["uid"] = u.id
        request.session["stamp"] = session_stamp(u)
        return redirect("/")

    @app.post("/logout")
    def logout(request: Request):
        request.session.pop("uid", None)
        return redirect("/")

    @app.get("/qr.svg")
    def qr(request: Request):
        u = current_user(request)
        if not u or not u.trusted:
            raise HTTPException(401)
        buf = io.BytesIO()
        segno.make(links.sub_url(u, s), error="m").save(buf, kind="svg", scale=6, border=2, xmldecl=False)
        return Response(buf.getvalue(), media_type="image/svg+xml", headers={"cache-control": "no-store"})

    @app.get("/qr/link/{device_pk}.svg")
    def qr_link(request: Request, device_pk: int):
        u = current_user(request)
        d = next((d for d in db.devices(u.id) if d.id == device_pk and d.platform == LINK), None) if u else None
        if not d:
            raise HTTPException(404)
        buf = io.BytesIO()
        segno.make(links.link_url(d.token, s), error="m").save(buf, kind="svg", scale=6, border=2, xmldecl=False)
        return Response(buf.getvalue(), media_type="image/svg+xml", headers={"cache-control": "no-store"})

    @app.get("/sub/{token}")
    def subscription(token: str):
        found = db.by_link_token(token)
        if found:  # ссылка конкретного устройства — свой ключ, «последний раз» = последнее обновление подписки
            u, d = found
            if not u.is_active():
                raise HTTPException(404)
            if time.time() - d.last_seen > 300:
                db.touch_device(d.id)
            return PlainTextResponse(links.sub_body(u, s, keys, d.uuid, d.name), headers=links.sub_headers(u, s))
        u = db.by_token(token)
        if not u or not u.is_active() or not u.trusted:  # общая ссылка — только у «проверенных» (старый способ)
            raise HTTPException(404)
        return PlainTextResponse(links.sub_body(u, s, keys), headers=links.sub_headers(u, s))

    @app.get("/app.apk")
    def download_apk(request: Request):
        if not current_user(request):
            raise HTTPException(401)
        if not apk_path.exists():
            raise HTTPException(404)
        return FileResponse(apk_path, media_type="application/vnd.android.package-archive",
                            filename="VOOZDUH-VPN.apk")

    # ---------- версия APK (для кнопки «Обновить» в приложении) ----------
    def build_apk_meta(path: Path) -> dict:
        """Номер версии CI кладёт в assets/voozduh-version.json; у старых сборок его нет -> code 0."""
        h = hashlib.sha256()
        with path.open("rb") as f:
            while chunk := f.read(1024 * 1024):
                h.update(chunk)
        try:
            with zipfile.ZipFile(path) as z:
                v = json.loads(z.read("assets/voozduh-version.json"))
            code, name = int(v["code"]), str(v["name"])[:32]
        except (KeyError, ValueError, TypeError, zipfile.BadZipFile):
            code, name = 0, ""
        return {"version_code": code, "version_name": name, "size": path.stat().st_size, "sha256": h.hexdigest()}

    def file_meta(path: Path, code: int, name: str) -> dict:
        h = hashlib.sha256()
        with path.open("rb") as f:
            while chunk := f.read(1024 * 1024):
                h.update(chunk)
        return {"version_code": code, "version_name": name, "size": path.stat().st_size, "sha256": h.hexdigest()}

    class BadUpload(Exception):
        pass

    def verify_update_signature(path: Path, signature: bytes) -> bool:
        from cryptography.exceptions import InvalidSignature
        from cryptography.hazmat.primitives.serialization import load_der_public_key
        key = load_der_public_key(base64.b64decode(s.update_public_key))
        try:
            key.verify(signature, path.read_bytes())
            return True
        except InvalidSignature:
            return False

    def extract_windows(path: Path) -> tuple[Path, dict] | None:
        """Сборка Windows из CI: zip с установщиком .exe, подписью .exe.sig (Ed25519, ключ только у CI)
        и voozduh-version.json {"platform": "windows"}. None — это не Windows-сборка; BadUpload — сборка негодная."""
        try:
            with zipfile.ZipFile(path) as z:
                v = json.loads(z.read("voozduh-version.json"))
                if v.get("platform") != "windows":
                    return None
                flat = [i for i in z.infolist() if "/" not in i.filename.strip("/")]
                exes = [i for i in flat if i.filename.lower().endswith(".exe")]
                sigs = [i for i in flat if i.filename.lower().endswith(".exe.sig")]
                if len(exes) != 1:
                    raise BadUpload("В Windows-сборке должен быть ровно один .exe")
                if exes[0].file_size > MAX_WINDOWS_EXE:  # zip-бомба: размер после распаковки
                    raise BadUpload("Установщик слишком большой")
                if len(sigs) != 1 or sigs[0].file_size > 1024:
                    raise BadUpload("Windows-сборка без подписи — приложения её не установят")
                signature = z.read(sigs[0])
                out = win_path.with_suffix(".tmp")
                with z.open(exes[0]) as src, out.open("wb") as dst:
                    shutil.copyfileobj(src, dst)
            if not verify_update_signature(out, signature):
                out.unlink(missing_ok=True)
                raise BadUpload("Подпись Windows-сборки неверна — загрузка отклонена")
            meta = file_meta(out, int(v["code"]), str(v["name"])[:32])
            meta["signature"] = base64.b64encode(signature).decode()
            return out, meta
        except (KeyError, ValueError, TypeError, zipfile.BadZipFile):
            return None

    def windows_meta() -> dict | None:
        return json.loads(win_meta_path.read_text()) if win_path.exists() and win_meta_path.exists() else None

    def apk_meta() -> dict | None:
        if not apk_path.exists():
            return None
        if not apk_meta_path.exists():  # APK загружен до появления метаданных
            apk_meta_path.write_text(json.dumps(build_apk_meta(apk_path)))
        return json.loads(apk_meta_path.read_text())

    # ---------- API для Android-приложения ----------
    def api_error(code: int, msg: str) -> JSONResponse:
        return JSONResponse({"error": msg}, status_code=code)

    def device_label(d) -> str:
        """Название устройства для человека: «Телефон · Pixel 7», «Компьютер», «iPhone Маши (ссылка)»."""
        kind = {"android": "Телефон", "windows": "Компьютер", LINK: "Ссылка"}.get(d.platform, "Устройство")
        name = (d.name or "").strip()
        if d.platform == LINK:
            return f"{name} (ссылка)" if name else kind
        return f"{kind} · {name}" if name and name.lower() != kind.lower() else kind

    def bearer_auth(request: Request):
        """(пользователь, устройство) по токену; устройство None — ключ самого пользователя (ссылки, старое приложение)."""
        auth = request.headers.get("authorization", "")
        token = auth.removeprefix("Bearer ").strip() if auth.startswith("Bearer ") else ""
        if not token:
            return None
        found = db.by_device_token(token)
        if found:
            u, d = found
            if time.time() - d.last_seen > 3600:  # «давно не использовалось» — для выбора, кого вытеснить
                db.touch_device(d.id)
            return u, d
        u = db.by_token(token)
        return (u, None) if u else None

    def bearer_user(request: Request):
        found = bearer_auth(request)
        return found[0] if found else None

    @app.post("/api/login")
    def api_login(request: Request, body: LoginIn):
        username = body.username.strip()
        if len(username) > MAX_CRED or len(body.password) > MAX_CRED:
            return api_error(401, "Неверный логин или пароль")
        if not limiter.hit(f"u:{client_ip(request)}:{username.lower()}"):
            return api_error(429, "Слишком много попыток, подождите минуту")
        if is_admin_creds(username, body.password):
            # админ в приложении: свой VPN-профиль (создаётся один раз) + токен для управления
            u = db.by_username(s.admin_user)
            if not u:
                u = db.create_user(s.admin_user, generate_password(24), None, "админ", trusted=True)
                sync()
            return {"token": u.sub_token, "profile": prof(u),
                    "admin": True, "admin_token": admin_signer.dumps({"fp": admin_fingerprint()})}
        u = db.authenticate(username, body.password)
        if not u:
            return api_error(401, "Неверный логин или пароль")
        if u.trusted:  # проверенным — без лимита, общий ключ (как у ссылок)
            return {"token": u.sub_token, "profile": prof(u), "admin": False}
        if body.device_id:
            if not DEVICE_ID_RE.match(body.device_id):
                return api_error(400, "Неверный id устройства")
            # лимит устройств: своё устройство — свои ключи; сверх лимита отключается давно не использованное.
            # Старые версии приложения (без device_id) работают на общем ключе — он перевыпускается.
            db.rotate_legacy(u.id)
            try:
                d = db.device_login(u, body.device_id, body.platform.strip()[:16], body.device_name.strip()[:64])
            except DeviceLimit as e:
                return JSONResponse({
                    "error": f"Все места заняты: {len(e.devices)} из {e.limit}. Попроси админа отключить одно устройство",
                    "code": "device_limit", "limit": e.limit,
                    "devices": [{"name": device_label(d), "last_seen": d.last_seen} for d in e.devices],
                }, status_code=403)
            sync()
            return {"token": d.token, "profile": prof(u, d.uuid), "admin": False}
        # старая версия приложения: одно устройство на общем ключе
        db.rotate_legacy(u.id)
        sync()
        u = db.get(u.id)
        return {"token": u.sub_token, "profile": prof(u), "admin": False}

    @app.get("/api/profile")
    def api_profile(request: Request):
        found = bearer_auth(request)
        if not found:
            return api_error(401, "Вход выполнен на другом устройстве или доступ отключён — войди заново")
        u, d = found
        return prof(u, d.uuid if d else None)

    @app.get("/api/app/version")
    def api_app_version(request: Request, platform: str = "android"):
        if not bearer_user(request):
            return api_error(401, "Сессия недействительна, войдите заново")
        meta = windows_meta() if platform == "windows" else apk_meta()
        if not meta:
            return api_error(404, "Приложение не загружено")
        return meta

    @app.get("/api/app/windows.exe")
    def api_app_windows(request: Request):
        if not bearer_user(request):
            return api_error(401, "Сессия недействительна, войдите заново")
        if not windows_meta():
            return api_error(404, "Приложение не загружено")
        return FileResponse(win_path, media_type="application/octet-stream", filename="VOOZDUH-Setup.exe")

    @app.get("/app-windows.exe")
    def download_windows(request: Request):
        if not current_user(request):
            raise HTTPException(401)
        if not windows_meta():
            raise HTTPException(404)
        return FileResponse(win_path, media_type="application/octet-stream", filename="VOOZDUH-Setup.exe")

    @app.get("/api/app.apk")
    def api_app_apk(request: Request):
        if not bearer_user(request):
            return api_error(401, "Сессия недействительна, войдите заново")
        if not apk_path.exists():
            return api_error(404, "Приложение не загружено")
        return FileResponse(apk_path, media_type="application/vnd.android.package-archive", filename="VOOZDUH-VPN.apk")

    # ---------- API админки для приложения ----------
    def admin_fingerprint() -> str:
        # меняется вместе с паролем админа -> старые токены перестают работать
        return hashlib.sha256(f"{s.admin_user}:{s.admin_password}".encode()).hexdigest()[:16]

    def is_admin_creds(username: str, password: str) -> bool:
        return hmac.compare_digest(username.encode(), s.admin_user.encode()) & \
            hmac.compare_digest(password.encode(), s.admin_password.encode())

    def require_admin_api(request: Request) -> None:
        auth = request.headers.get("authorization", "")
        token = auth.removeprefix("Bearer ").strip() if auth.startswith("Bearer ") else ""
        try:
            data = admin_signer.loads(token, max_age=30 * 86400)
        except BadSignature:
            raise HTTPException(401, "Нужен вход администратора")
        if not hmac.compare_digest(str(data.get("fp", "")), admin_fingerprint()):
            raise HTTPException(401, "Нужен вход администратора")

    def user_json(u, traffic: dict | None = None) -> dict:
        d = {"id": u.id, "username": u.username, "enabled": u.enabled, "active": u.is_active(),
             "expires_at": u.expires_at, "note": u.note, "created_at": u.created_at, "trusted": u.trusted,
             "max_devices": u.max_devices, "devices": len(devs := db.devices(u.id)),
             "monthly_gb": u.monthly_gb, "quota_exceeded": u.quota_exceeded(),
             "device_list": [{"id": d.id, "platform": d.platform, "name": d.name, "last_seen": d.last_seen,
                              **({"link_url": links.link_url(d.token, s)} if d.platform == LINK else {})} for d in devs]}
        if traffic is not None:
            d["traffic_month"] = traffic["month"].get(u.id, 0)
            d["traffic_total"] = traffic["total"].get(u.id, 0)
        return d

    def check_new_user(username: str, password: str) -> None:
        if not USERNAME_RE.match(username):
            raise HTTPException(400, "Логин: 3–32 символа, латиница/цифры/._-")
        if password and len(password) < MIN_PASSWORD:
            raise HTTPException(400, f"Пароль минимум {MIN_PASSWORD} символов")
        if username.lower() == s.admin_user.lower():
            raise HTTPException(409, f"Логин «{username}» уже занят")

    def check_days(days: int | None) -> int | None:
        if days is not None and not 0 <= days <= 3650:
            raise HTTPException(400, "Дней: 0–3650")
        return days or None

    @app.exception_handler(HTTPException)
    async def http_error(request: Request, exc: HTTPException):
        # для /api/* — JSON {"error": ...}, как ждёт приложение; иначе стандартное поведение
        if request.url.path.startswith("/api/"):
            return JSONResponse({"error": exc.detail}, status_code=exc.status_code, headers=exc.headers)
        from fastapi.exception_handlers import http_exception_handler
        return await http_exception_handler(request, exc)

    @app.get("/api/admin/users")
    def api_admin_users(request: Request):
        require_admin_api(request)
        t = traffic_view()
        return {"users": [user_json(u, t) for u in db.list()], "xray": runner.running(),
                "traffic": {"month": t["sum_month"], "total": t["sum_total"]}}

    @app.post("/api/admin/renew")
    def api_admin_renew(request: Request):
        # приложение продлевает права админа при каждом открытии — 30 дней считаются от последнего запуска
        require_admin_api(request)
        return {"admin_token": admin_signer.dumps({"fp": admin_fingerprint()})}

    @app.post("/api/admin/users")
    def api_admin_create(request: Request, body: UserIn):
        require_admin_api(request)
        username, password = body.username.strip(), body.password.strip()
        check_new_user(username, password)
        password = password or generate_password()
        try:
            u = db.create_user(username, password, check_days(body.days), body.note.strip()[:200])
        except UserExists:
            raise HTTPException(409, f"Логин «{username}» уже занят")
        sync()
        return {"user": user_json(u), "password": password}

    def api_user(request: Request, user_id: int):
        require_admin_api(request)
        return get_user_or_404(user_id)

    @app.post("/api/admin/users/{user_id}/toggle")
    def api_admin_toggle(request: Request, user_id: int):
        u = api_user(request, user_id)
        db.set_enabled(u.id, not u.enabled)
        sync()
        return {"user": user_json(db.get(u.id))}

    @app.post("/api/admin/users/{user_id}/password")
    def api_admin_password(request: Request, user_id: int, body: PasswordIn):
        u = api_user(request, user_id)
        password = body.password.strip()
        if password and len(password) < MIN_PASSWORD:
            raise HTTPException(400, f"Пароль минимум {MIN_PASSWORD} символов")
        password = password or generate_password()
        db.set_password(u.id, password)
        sync()  # новый пароль = новые ключи, старые устройства отключаются
        return {"user": user_json(db.get(u.id)), "password": password}

    @app.post("/api/admin/users/{user_id}/expiry")
    def api_admin_expiry(request: Request, user_id: int, body: ExpiryIn):
        u = api_user(request, user_id)
        db.set_expiry(u.id, check_days(body.days))
        sync()
        return {"user": user_json(db.get(u.id))}

    def check_max_devices(n: int) -> int:
        if not 1 <= n <= MAX_DEVICES:
            raise HTTPException(400, f"Устройств: 1–{MAX_DEVICES}")
        return n

    @app.post("/api/admin/users/{user_id}/devices")
    def api_admin_devices(request: Request, user_id: int, body: DevicesIn):
        u = api_user(request, user_id)
        db.set_max_devices(u.id, check_max_devices(body.max))
        sync()
        return {"user": user_json(db.get(u.id))}

    class LinkIn(BaseModel):
        name: str = ""

    def create_link(u, name: str):
        name = name.strip()[:40] or "Устройство"
        try:
            d = db.create_link(u, name)
        except DeviceLimit:
            raise HTTPException(409, f"Лимит устройств ({u.max_devices}) занят — отключи одно или подними лимит")
        sync()
        return d

    class QuotaIn(BaseModel):
        gb: int | None = None

    def check_quota(gb: int | None) -> int | None:
        if gb is not None and not 1 <= gb <= 100_000:
            raise HTTPException(400, "Лимит: 1–100000 ГБ или пусто (без лимита)")
        return gb

    def apply_quota(u, gb: int | None) -> None:
        db.set_quota(u.id, check_quota(gb), time.strftime("%Y-%m"))
        collect_traffic()  # если лимит уже превышен — закрыть сразу
        sync()

    @app.post("/api/admin/users/{user_id}/quota")
    def api_admin_quota(request: Request, user_id: int, body: QuotaIn):
        u = api_user(request, user_id)
        apply_quota(u, body.gb)
        return {"user": user_json(db.get(u.id), traffic_view())}

    @app.post("/api/admin/users/{user_id}/links")
    def api_admin_create_link(request: Request, user_id: int, body: LinkIn):
        u = api_user(request, user_id)
        d = create_link(u, body.name)
        url = links.link_url(d.token, s)
        return {"user": user_json(db.get(u.id)), "link": {"name": d.name, "url": url, **links.link_deep_links(url)}}

    @app.delete("/api/admin/users/{user_id}/devices/{device_pk}")
    def api_admin_device_delete(request: Request, user_id: int, device_pk: int):
        u = api_user(request, user_id)
        if not db.delete_device(u.id, device_pk):
            raise HTTPException(404, "Устройство не найдено")
        sync()
        return {"user": user_json(db.get(u.id))}

    @app.post("/api/admin/users/{user_id}/trusted")
    def api_admin_trusted(request: Request, user_id: int):
        u = api_user(request, user_id)
        db.set_trusted(u.id, not u.trusted)
        sync()
        return {"user": user_json(db.get(u.id))}

    @app.post("/api/admin/users/{user_id}/rotate")
    def api_admin_rotate(request: Request, user_id: int):
        u = api_user(request, user_id)
        db.rotate(u.id)
        sync()
        return {"user": user_json(db.get(u.id))}

    @app.delete("/api/admin/users/{user_id}")
    def api_admin_delete(request: Request, user_id: int):
        u = api_user(request, user_id)
        db.delete(u.id)
        sync()
        return {"ok": True}

    # ---------- админка ----------
    A = s.admin_path

    def require_admin(request: Request) -> None:
        if not request.session.get("admin"):
            raise HTTPException(303, headers={"Location": f"{A}/login"})

    @app.get(A + "/login", response_class=HTMLResponse)
    def admin_login_page(request: Request):
        return tpl.TemplateResponse(request, "admin_login.html", {"error": pop_flash(request)})

    @app.post(A + "/login")
    def admin_login(request: Request, username: str = Form(...), password: str = Form(...)):
        if len(username) > MAX_CRED or len(password) > MAX_CRED or not limiter.hit(f"a:{client_ip(request)}"):
            flash(request, "Слишком много попыток, подождите минуту")
            return redirect(f"{A}/login")
        ok = hmac.compare_digest(username.encode(), s.admin_user.encode()) & \
            hmac.compare_digest(password.encode(), s.admin_password.encode())
        if not ok:
            flash(request, "Неверный логин или пароль")
            return redirect(f"{A}/login")
        request.session["admin"] = True
        return redirect(A + "/")

    @app.post(A + "/logout")
    def admin_logout(request: Request):
        request.session.pop("admin", None)
        return redirect(f"{A}/login")

    @app.get(A, include_in_schema=False)
    def admin_root():
        return redirect(A + "/")

    @app.get(A + "/", response_class=HTMLResponse)
    def admin_index(request: Request):
        require_admin(request)
        traffic = traffic_view()  # сначала сбор трафика: он может закрыть доступ по лимиту
        return tpl.TemplateResponse(request, "admin_users.html", {
            "users": db.list(), "msg": pop_flash(request), "xray": runner.running(),
            "panel_url": s.panel_url, "traffic": traffic, "devices": db.all_devices(),
            "apk": apk_path.stat() if apk_path.exists() else None, "apk_meta": apk_meta(), "win_meta": windows_meta(),
            "release_token": release_token(),
            "weak_admin_password": len(s.admin_password) < 12,
        })

    def store_upload(stream) -> tuple[bool, str]:
        """Принять APK или zip Windows-сборки (из веб-админки или от CI). (ok, сообщение)."""
        head = stream.read(4)
        if head != b"PK\x03\x04":
            return False, "Это не APK и не Windows-сборка"
        apk_path.parent.mkdir(parents=True, exist_ok=True)
        tmp = apk_path.with_suffix(".tmp")
        size = 4
        with tmp.open("wb") as f:
            f.write(head)
            while chunk := stream.read(1024 * 1024):
                size += len(chunk)
                if size > MAX_APK:
                    f.close()
                    tmp.unlink()
                    return False, "Файл слишком большой"
                f.write(chunk)
        try:
            win = extract_windows(tmp) if zipfile.is_zipfile(tmp) else None
        except BadUpload as e:
            tmp.unlink(missing_ok=True)
            return False, str(e)
        if win:  # сборка для Windows (zip из CI): кладём установщик
            exe, meta = win
            tmp.unlink(missing_ok=True)
            exe.replace(win_path)
            win_meta_path.write_text(json.dumps(meta))
            return True, (f"Windows-приложение загружено: версия {meta['version_name']} "
                          f"({meta['size'] // 1024 // 1024} МБ). Приложения на ПК предложат обновиться.")
        try:
            meta = build_apk_meta(tmp)
        except OSError:
            meta = None
        if meta is None or not zipfile.is_zipfile(tmp):
            tmp.unlink(missing_ok=True)
            return False, "Это не APK и не Windows-сборка"
        tmp.replace(apk_path)
        apk_meta_path.write_text(json.dumps(meta))
        if meta["version_code"]:
            return True, (f"APK загружен: версия {meta['version_name']} ({size // 1024 // 1024} МБ). "
                          "Приложения предложат обновиться.")
        return True, (f"APK загружен ({size // 1024 // 1024} МБ), но без номера версии — "
                      "кнопки «Обновить» в приложениях не будет.")

    @app.post(A + "/app")
    def admin_upload_apk(request: Request, file: UploadFile = File(...)):
        require_admin(request)
        flash(request, store_upload(file.file)[1])
        return redirect(A + "/")

    # ---------- автозагрузка сборок из CI ----------
    release_token_path = s.data_dir / "release_token"

    def release_token() -> str:
        if not release_token_path.exists():
            release_token_path.write_text(secrets.token_urlsafe(32))
            os.chmod(release_token_path, 0o600)
        return release_token_path.read_text().strip()

    @app.post("/api/release")
    def api_release(request: Request, file: UploadFile = File(...)):
        """CI после сборки кладёт APK / Windows-zip сюда (секрет GitHub PANEL_RELEASE_TOKEN)."""
        auth = request.headers.get("authorization", "")
        token = auth.removeprefix("Bearer ").strip() if auth.startswith("Bearer ") else ""
        if not token or not hmac.compare_digest(token.encode(), release_token().encode()):
            if not limiter.hit(f"release:{client_ip(request)}"):  # подбор токена
                raise HTTPException(429, "Слишком много попыток")
            raise HTTPException(401, "Неверный токен загрузки")
        ok, msg = store_upload(file.file)
        if not ok:
            raise HTTPException(400, msg)
        log.info("release uploaded by CI: %s", msg)
        return {"ok": True, "message": msg}

    @app.post(A + "/release-token")
    def admin_release_token_rotate(request: Request):
        require_admin(request)
        release_token_path.unlink(missing_ok=True)
        release_token()
        flash(request, "Токен автозагрузки перевыпущен — обнови секрет PANEL_RELEASE_TOKEN в GitHub")
        return redirect(A + "/")

    def parse_days(days: str) -> int | None:
        days = days.strip()
        if not days:
            return None
        if not days.isdigit() or int(days) > 3650:
            raise HTTPException(400, "Дней: 0–3650")
        return int(days) or None

    @app.post(A + "/users")
    def admin_create(request: Request, username: str = Form(...), password: str = Form(""),
                     days: str = Form(""), note: str = Form("")):
        require_admin(request)
        username, password = username.strip(), password.strip()
        if not USERNAME_RE.match(username):
            flash(request, "Логин: 3–32 символа, латиница/цифры/._-")
            return redirect(A + "/")
        if password and len(password) < MIN_PASSWORD:
            flash(request, f"Пароль минимум {MIN_PASSWORD} символов")
            return redirect(A + "/")
        if username.lower() == s.admin_user.lower():
            flash(request, f"Логин «{username}» уже занят")
            return redirect(A + "/")
        password = password or generate_password()
        try:
            db.create_user(username, password, parse_days(days), note.strip()[:200])
        except UserExists:
            flash(request, f"Логин «{username}» уже занят")
            return redirect(A + "/")
        sync()
        flash(request, f"Создан: {username} / {password} — вход: {s.panel_url}/")
        return redirect(A + "/")

    def get_user_or_404(user_id: int):
        u = db.get(user_id)
        if not u:
            raise HTTPException(404)
        return u

    @app.post(A + "/users/{user_id}/toggle")
    def admin_toggle(request: Request, user_id: int):
        require_admin(request)
        u = get_user_or_404(user_id)
        db.set_enabled(u.id, not u.enabled)
        sync()
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/password")
    def admin_password(request: Request, user_id: int, password: str = Form("")):
        require_admin(request)
        u = get_user_or_404(user_id)
        password = password.strip()
        if password and len(password) < MIN_PASSWORD:
            flash(request, f"Пароль минимум {MIN_PASSWORD} символов")
            return redirect(A + "/")
        password = password or generate_password()
        db.set_password(u.id, password)
        sync()  # новый пароль = новые ключи, старые устройства отключаются
        flash(request, f"Новый пароль {u.username}: {password} — его устройства отключены, войти можно только с ним")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/expiry")
    def admin_expiry(request: Request, user_id: int, days: str = Form("")):
        require_admin(request)
        u = get_user_or_404(user_id)
        db.set_expiry(u.id, parse_days(days))
        sync()
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/devices")
    def admin_devices(request: Request, user_id: int, max: str = Form("")):
        require_admin(request)
        u = get_user_or_404(user_id)
        try:
            n = check_max_devices(int(max.strip()))
        except (ValueError, HTTPException):
            flash(request, f"Устройств: число 1–{MAX_DEVICES}")
            return redirect(A + "/")
        db.set_max_devices(u.id, n)
        sync()
        flash(request, f"{u.username}: до {n} устройств")
        return redirect(A + "/")

    # ---------- состояние сервера ----------
    speed = {"bps": None, "at": None, "error": None, "running": False}

    @app.get(A + "/status", response_class=HTMLResponse)
    def admin_status(request: Request):
        require_admin(request)
        snap = sysinfo.snapshot(s.data_dir, s.vless_port)
        users = db.list()
        devs = db.all_devices()
        month = time.strftime("%Y-%m")
        collect_traffic()
        return tpl.TemplateResponse(request, "admin_status.html", {
            "snap": snap, "xray": runner.running(), "speed": speed, "msg": pop_flash(request),
            "ru_exit": bool(s.ru_exit), "ru_exit_error": ru_exit_state["error"],
            "users_total": len(users), "users_active": sum(u.is_active() for u in users),
            "devices_total": sum(len(v) for v in devs.values()),
            "traffic_month": db.traffic_total(month), "traffic_total": db.traffic_total(),
            "fmt_bps": sysinfo.fmt_bps, "fmt_uptime": sysinfo.fmt_uptime,
        })

    @app.post(A + "/status/speedtest")
    def admin_speedtest(request: Request):
        require_admin(request)
        if speed["running"] or (speed["at"] and time.time() - speed["at"] < 60):
            flash(request, "Тест скорости можно запускать раз в минуту")
            return redirect(A + "/status")
        speed["running"] = True
        try:
            speed["bps"], speed["error"] = sysinfo.speedtest(), None
        except Exception as e:  # сеть/хостинг недоступен — показываем причину
            speed["error"] = str(e)[:200]
        finally:
            speed["at"], speed["running"] = time.time(), False
        return redirect(A + "/status")

    @app.post(A + "/users/{user_id}/quota")
    def admin_quota(request: Request, user_id: int, gb: str = Form("")):
        require_admin(request)
        u = get_user_or_404(user_id)
        try:
            value = int(gb.strip()) if gb.strip() else None
            apply_quota(u, value)
        except (ValueError, HTTPException):
            flash(request, "Лимит: число ГБ (1–100000) или пусто — без лимита")
            return redirect(A + "/")
        flash(request, f"{u.username}: лимит {value} ГБ в месяц" if value else f"{u.username}: без лимита трафика")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/links")
    def admin_create_link(request: Request, user_id: int, name: str = Form("")):
        require_admin(request)
        u = get_user_or_404(user_id)
        try:
            d = create_link(u, name)
        except HTTPException as e:
            flash(request, str(e.detail))
            return redirect(A + "/")
        flash(request, f"Ссылка для «{d.name}» ({u.username}): {links.link_url(d.token, s)} — отправь её, "
                       "добавляется в Happ или v2RayTun")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/devices/{device_pk}/delete")
    def admin_device_delete(request: Request, user_id: int, device_pk: int):
        require_admin(request)
        u = get_user_or_404(user_id)
        if db.delete_device(u.id, device_pk):
            sync()
            flash(request, f"{u.username}: устройство отключено")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/trusted")
    def admin_trusted(request: Request, user_id: int):
        require_admin(request)
        u = get_user_or_404(user_id)
        db.set_trusted(u.id, not u.trusted)
        sync()
        flash(request, f"{u.username}: ссылки для iPhone и любые устройства разрешены" if not u.trusted else
              f"{u.username}: ссылки отключены, ключи перевыпущены — только приложение, одно устройство")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/rotate")
    def admin_rotate(request: Request, user_id: int):
        require_admin(request)
        u = get_user_or_404(user_id)
        db.rotate(u.id)
        sync()
        flash(request, f"Ключи {u.username} перевыпущены — старые устройства отключены, нужно заново импортировать подписку")
        return redirect(A + "/")

    @app.post(A + "/users/{user_id}/delete")
    def admin_delete(request: Request, user_id: int):
        require_admin(request)
        u = get_user_or_404(user_id)
        db.delete(u.id)
        sync()
        flash(request, f"Удалён: {u.username}")
        return redirect(A + "/")

    return app


def run() -> FastAPI:  # точка входа uvicorn --factory
    os.umask(0o077)  # БД с хешами и токенами — только для владельца
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(name)s %(levelname)s %(message)s")
    return create_app()
