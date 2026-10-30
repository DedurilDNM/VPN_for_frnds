import json
import os
import stat
import sys
import time

import pytest

from app.xray import XrayError, XrayRunner

FAKE = """#!{py}
import sys, json, time, signal
args = sys.argv[1:]
cfg = json.load(open(args[args.index('-c') + 1]))
if '-test' in args:
    sys.exit(1 if cfg.get('bad') else 0)
signal.signal(signal.SIGTERM, lambda *a: sys.exit(0))
while True: time.sleep(0.1)
"""


@pytest.fixture
def fake_xray(tmp_path):
    p = tmp_path / "xray"
    p.write_text(FAKE.format(py=sys.executable))
    p.chmod(p.stat().st_mode | stat.S_IEXEC)
    return str(p)


def test_runner_lifecycle(tmp_path, fake_xray):
    r = XrayRunner(fake_xray, tmp_path / "xray.json")
    assert r.apply({"a": 1}) is True and r.running()
    pid = r._proc.pid
    assert json.loads((tmp_path / "xray.json").read_text()) == {"a": 1}
    assert oct((tmp_path / "xray.json").stat().st_mode & 0o777) == "0o600"
    assert r.apply({"a": 1}) is False and r._proc.pid == pid  # без изменений — без рестарта
    assert r.apply({"a": 2}) is True and r._proc.pid != pid
    r.stop()
    assert not r.running()


def test_runner_rejects_bad_config(tmp_path, fake_xray):
    r = XrayRunner(fake_xray, tmp_path / "xray.json")
    r.apply({"a": 1})
    pid = r._proc.pid
    with pytest.raises(XrayError):
        r.apply({"bad": True})
    assert r.running() and r._proc.pid == pid  # старый процесс продолжает работать
    assert json.loads((tmp_path / "xray.json").read_text()) == {"a": 1}
    r.stop()


def test_runner_restarts_dead_process(tmp_path, fake_xray):
    r = XrayRunner(fake_xray, tmp_path / "xray.json")
    r.apply({"a": 1})
    r._proc.kill()
    r._proc.wait()
    assert not r.running()
    assert r.apply({"a": 1}) is True and r.running()  # watchdog-тик поднимет упавший xray
    r.stop()
