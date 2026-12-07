#!/usr/bin/env python3
"""Reach Muse Reach 中继：手机长轮询取指令，agent 发指令等结果。

零依赖（Python 标准库）。鉴权：请求头 X-Reach-Token 与环境变量
MUSE_REACH_TOKEN 比对。公网部署请置于 HTTPS 反代之后。
"""
import argparse
import hmac
import json
import os
import threading
import time
import uuid
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlparse

TOKEN = os.environ.get("MUSE_REACH_TOKEN", "")
AUDIT_PATH = os.environ.get("MUSE_REACH_AUDIT", "")
MAX_BODY = 8 * 1024 * 1024
DEVICE_ONLINE_S = 30

lock = threading.Lock()
cond = threading.Condition(lock)
devices = {}  # id -> {last_seen, info, queue: deque, results: {}}


def audit(event, device, cmd_type="", ok=None):
    if not AUDIT_PATH:
        return
    line = {"ts": int(time.time()), "event": event, "device": device,
            "type": cmd_type, "ok": ok}
    try:
        with open(AUDIT_PATH, "a", encoding="utf-8") as f:
            f.write(json.dumps(line, ensure_ascii=False) + "\n")
    except OSError:
        pass


def get_device(device_id):
    d = devices.get(device_id)
    if d is None:
        d = {"last_seen": 0.0, "info": {}, "queue": deque(), "results": {}}
        devices[device_id] = d
    return d


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args):
        pass

    def _send(self, code, obj):
        body = json.dumps(obj, ensure_ascii=False).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _body(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > MAX_BODY:
            raise ValueError("body too large")
        raw = self.rfile.read(n) if n else b"{}"
        return json.loads(raw or b"{}")

    def _authed(self):
        if not TOKEN:
            return False
        return hmac.compare_digest(self.headers.get("X-Reach-Token", ""), TOKEN)

    def do_GET(self):
        path = urlparse(self.path).path
        if path == "/health":
            return self._send(200, {"ok": True, "service": "muse-reach-relay"})
        if not self._authed():
            return self._send(401, {"ok": False, "error": "bad token"})
        if path == "/v1/devices":
            now = time.time()
            with lock:
                out = [{"id": k, "online": now - v["last_seen"] < DEVICE_ONLINE_S,
                        "last_seen_ago_s": round(now - v["last_seen"], 1),
                        "info": v["info"], "queued": len(v["queue"])}
                       for k, v in devices.items()]
            return self._send(200, {"ok": True, "devices": out})
        return self._send(404, {"ok": False, "error": "not found"})

    def do_POST(self):
        path = urlparse(self.path).path
        if not self._authed():
            return self._send(401, {"ok": False, "error": "bad token"})
        parts = [unquote(p) for p in path.split("/") if p]
        # /v1/devices/{id}/{poll|result|heartbeat|commands}
        if len(parts) != 4 or parts[0] != "v1" or parts[1] != "devices":
            return self._send(404, {"ok": False, "error": "not found"})
        device_id, action = parts[2], parts[3]
        try:
            body = self._body()
        except Exception as e:
            return self._send(400, {"ok": False, "error": str(e)})

        if action == "heartbeat":
            with cond:
                d = get_device(device_id)
                d["last_seen"] = time.time()
                d["info"] = body.get("info", {})
            return self._send(200, {"ok": True})

        if action == "poll":  # 手机取指令
            wait_ms = min(int(body.get("wait_ms", 20000)), 30000)
            deadline = time.time() + wait_ms / 1000
            with cond:
                d = get_device(device_id)
                d["last_seen"] = time.time()
                if body.get("info"):
                    d["info"] = body["info"]
                while not d["queue"]:
                    remain = deadline - time.time()
                    if remain <= 0:
                        return self._send(200, {"ok": True, "command": None})
                    cond.wait(remain)
                    d["last_seen"] = time.time()
                cmd = d["queue"].popleft()
            return self._send(200, {"ok": True, "command": cmd})

        if action == "result":  # 手机回结果
            cmd_id = body.get("command_id", "")
            with cond:
                d = get_device(device_id)
                d["last_seen"] = time.time()
                d["results"][cmd_id] = body
                cond.notify_all()
            audit("result", device_id, body.get("type", ""), body.get("ok"))
            return self._send(200, {"ok": True})

        if action == "commands":  # agent 发指令并等结果
            cmd_type = body.get("type", "")
            if not cmd_type:
                return self._send(400, {"ok": False, "error": "missing type"})
            timeout = min(float(body.get("timeout_s", 30)), 120)
            cmd = {"command_id": uuid.uuid4().hex, "type": cmd_type,
                   "params": body.get("params", {}),
                   "issued_at": int(time.time())}
            with cond:
                d = get_device(device_id)
                if time.time() - d["last_seen"] > DEVICE_ONLINE_S:
                    return self._send(503, {"ok": False, "error": "device_offline",
                                            "device": device_id})
                d["queue"].append(cmd)
                cond.notify_all()
                deadline = time.time() + timeout
                while cmd["command_id"] not in d["results"]:
                    remain = deadline - time.time()
                    if remain <= 0:
                        # 过期指令若还没被取走就撤掉，防重连后误执行
                        try:
                            d["queue"].remove(cmd)
                        except ValueError:
                            pass
                        audit("timeout", device_id, cmd_type, False)
                        return self._send(504, {"ok": False, "error": "timeout",
                                                "command_id": cmd["command_id"]})
                    cond.wait(remain)
                result = d["results"].pop(cmd["command_id"])
            audit("command", device_id, cmd_type, result.get("ok"))
            return self._send(200, result)

        return self._send(404, {"ok": False, "error": "not found"})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=18793)
    args = ap.parse_args()
    if not TOKEN:
        raise SystemExit("必须设置环境变量 MUSE_REACH_TOKEN")
    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"muse-reach relay on {args.host}:{args.port}", flush=True)
    server.serve_forever()


if __name__ == "__main__":
    main()
