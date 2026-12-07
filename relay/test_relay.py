#!/usr/bin/env python3
"""中继自测：假手机轮询执行 observe/tap，agent 发指令拿结果。"""
import json
import os
import subprocess
import sys
import threading
import time
import urllib.request

os.environ["MUSE_REACH_TOKEN"] = "test-token"
sys.path.insert(0, os.path.dirname(__file__))
import relay  # noqa: E402
from http.server import ThreadingHTTPServer  # noqa: E402

BASE = "http://127.0.0.1:18794"


def req(path, body=None, token="test-token"):
    r = urllib.request.Request(BASE + path, method="POST" if body is not None else "GET",
                               data=json.dumps(body).encode() if body is not None else None,
                               headers={"Content-Type": "application/json",
                                        "X-Reach-Token": token})
    try:
        with urllib.request.urlopen(r, timeout=15) as resp:
            return resp.status, json.loads(resp.read())
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read())


def fake_phone():
    for _ in range(3):
        _, r = req("/v1/devices/fake-phone/poll",
                   {"wait_ms": 10000, "info": {"model": "Fake", "enabled": True}})
        cmd = r.get("command")
        if not cmd:
            continue
        if cmd["type"] == "observe":
            data = {"package": "com.example", "width": 1080, "height": 2400,
                    "nodes": [{"id": 1, "text": "加入购物车", "bounds": [0, 0, 100, 50],
                               "clickable": True}]}
        else:
            data = {"done": cmd["type"], "params": cmd["params"]}
        req("/v1/devices/fake-phone/result",
            {"command_id": cmd["command_id"], "type": cmd["type"],
             "ok": True, "data": data})


def main():
    relay.TOKEN = "test-token"
    server = ThreadingHTTPServer(("127.0.0.1", 18794), relay.Handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    threading.Thread(target=fake_phone, daemon=True).start()
    time.sleep(0.3)

    code, _ = req("/v1/devices", token="wrong")
    assert code == 401, code
    code, r = req("/v1/devices/fake-phone/commands", {"type": "observe"})
    assert code == 200 and r["ok"] and r["data"]["nodes"][0]["text"] == "加入购物车", r
    code, r = req("/v1/devices/fake-phone/commands",
                  {"type": "tap", "params": {"x": 500, "y": 500}})
    assert code == 200 and r["data"]["params"]["x"] == 500, r
    code, r = req("/v1/devices/ghost/commands", {"type": "observe"})
    assert code == 503 and r["error"] == "device_offline", r

    env = dict(os.environ, MUSE_REACH_RELAY=BASE, MUSE_REACH_TOKEN="test-token")
    out = subprocess.run([sys.executable, "../agent/reach.py", "devices"],
                         capture_output=True, text=True, env=env,
                         cwd=os.path.dirname(__file__))
    assert "fake-phone" in out.stdout, out.stdout + out.stderr
    print("relay tests OK")
    server.shutdown()


if __name__ == "__main__":
    main()
