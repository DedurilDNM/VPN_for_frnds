import pytest
from fastapi.testclient import TestClient

from app.config import Settings
from app.main import create_app
from app.xray import NullRunner

ADMIN = ("boss", "admin-pass-123")

# тестовый ключ подписи Windows-сборок (настоящий закрытый ключ — только в секретах GitHub)
from cryptography.hazmat.primitives.asymmetric.ed25519 import Ed25519PrivateKey  # noqa: E402
from cryptography.hazmat.primitives import serialization  # noqa: E402
import base64  # noqa: E402

TEST_UPDATE_KEY = Ed25519PrivateKey.generate()
TEST_UPDATE_PUB = base64.b64encode(TEST_UPDATE_KEY.public_key().public_bytes(
    serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()


@pytest.fixture
def settings(tmp_path):
    return Settings(data_dir=tmp_path, server_addr="1.2.3.4", panel_url="https://vpn.test",
                    admin_user=ADMIN[0], admin_password=ADMIN[1], admin_path="/adm",
                    secret_key="x" * 32, xray_enabled=False, cookie_secure=False,
                    update_public_key=TEST_UPDATE_PUB)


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
