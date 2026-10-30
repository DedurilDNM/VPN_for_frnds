import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from app.xray import NullRunner

ADMIN = ("boss", "admin-pass-123")


@pytest.fixture
def settings(tmp_path):
    return Settings(data_dir=tmp_path, server_addr="1.2.3.4", panel_url="https://vpn.test",
                    admin_user=ADMIN[0], admin_password=ADMIN[1], admin_path="/adm",
                    secret_key="x" * 32, xray_enabled=False, cookie_secure=False)


@pytest.fixture
def runner():
    return NullRunner()


@pytest.fixture
def app(settings, runner):
    return create_app(settings, runner)


@pytest.fixture
def client(app):
    with TestClient(app, base_url="https://vpn.test", follow_redirects=False) as c:
        yield c


@pytest.fixture
def admin(client):
    r = client.post("/adm/login", data={"username": ADMIN[0], "password": ADMIN[1]})
    assert r.status_code == 303 and r.headers["location"] == "/adm/"
    return client
