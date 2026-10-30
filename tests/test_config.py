import pytest

from app.config import Settings


def test_from_env(monkeypatch):
    monkeypatch.setenv("ADMIN_PASSWORD", "longenough")
    monkeypatch.setenv("ADMIN_PATH", "/secret-path/")
    monkeypatch.setenv("PANEL_URL", "https://x.sslip.io:8443/")
    monkeypatch.setenv("XRAY_ENABLED", "false")
    s = Settings.from_env()
    assert s.admin_path == "/secret-path" and s.panel_url == "https://x.sslip.io:8443"
    assert s.xray_enabled is False and s.cookie_secure is True and len(s.secret_key) == 64


def test_from_env_requires_admin_password(monkeypatch):
    monkeypatch.setenv("ADMIN_PASSWORD", "short")
    with pytest.raises(RuntimeError):
        Settings.from_env()
