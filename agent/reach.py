#!/usr/bin/env python3
"""Reach Muse Reach —— Muse 侧工具。

环境变量：MUSE_REACH_RELAY（默认 http://127.0.0.1:18793）、
MUSE_REACH_TOKEN、MUSE_REACH_DEVICE（默认第一台在线设备）。

典型循环：observe 看屏 → tap-text/tap/swipe/type → 自动回新截图验证。
付款/提交等不可逆动作：停在确认页等用户确认，不要直接点。
"""
import argparse
import base64
import json
import os
import sys
import urllib.request

RELAY = os.environ.get("MUSE_REACH_RELAY", "http://127.0.0.1:18793").rstrip("/")
TOKEN = os.environ.get("MUSE_REACH_TOKEN", "")
SCREEN_OUT = "/tmp/muse-reach-screen.jpg"
NODES_OUT = "/tmp/muse-reach-nodes.json"


def req(method, path, body=None, timeout=40):
    r = urllib.request.Request(
        RELAY + path, method=method,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Content-Type": "application/json", "X-Reach-Token": TOKEN})
    try:
        with urllib.request.urlopen(r, timeout=timeout) as resp:
            return json.loads(resp.read())
    except urllib.error.HTTPError as e:
        return json.loads(e.read() or b'{"ok":false,"error":"http error"}')


def pick_device(explicit):
    if explicit or os.environ.get("MUSE_REACH_DEVICE"):
        return explicit or os.environ["MUSE_REACH_DEVICE"]
    devs = req("GET", "/v1/devices").get("devices", [])
    online = [d for d in devs if d["online"]]
    if not online:
        sys.exit("没有在线设备：手机 App 开了吗？中继地址/token 对吗？")
    return online[0]["id"]


def command(device, cmd_type, params=None, timeout_s=30):
    return req("POST", f"/v1/devices/{device}/commands",
               {"type": cmd_type, "params": params or {}, "timeout_s": timeout_s},
               timeout=timeout_s + 10)


def show_observe(data, out=SCREEN_OUT, nodes_out=NODES_OUT):
    shot = data.get("screenshot_b64")
    if shot:
        with open(out, "wb") as f:
            f.write(base64.b64decode(shot))
    nodes = data.get("nodes", [])
    with open(nodes_out, "w", encoding="utf-8") as f:
        json.dump(nodes, f, ensure_ascii=False, indent=1)
    print(f"package={data.get('package','?')} screen={data.get('width')}x{data.get('height')}"
          f" nodes={len(nodes)} screenshot={out if shot else '无'} nodes_file={nodes_out}")
    if data.get("sensitive"):
        print(f"⚠️ 敏感页标记：{data['sensitive']} —— 应暂停并交还用户")
    texts = []
    for n in nodes:
        t = (n.get("text") or n.get("desc") or "").strip()
        if t:
            mark = "👆" if n.get("clickable") else "  "
            texts.append(f"{mark} [{n['id']}] {t[:60]}")
    print("\n".join(texts[:80]))


def observe(device, out=SCREEN_OUT, nodes_out=NODES_OUT):
    r = command(device, "observe")
    if not r.get("ok"):
        sys.exit(f"observe 失败：{r.get('error')}")
    show_observe(r["data"], out, nodes_out)
    return r["data"]


def act(device, cmd_type, params, no_observe=False):
    r = command(device, cmd_type, params)
    print(json.dumps({k: v for k, v in r.items() if k != "data"},
                     ensure_ascii=False))
    if not r.get("ok"):
        sys.exit(1)
    if not no_observe:
        observe(device)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--device")
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("devices")
    o = sub.add_parser("observe")
    o.add_argument("--out", default=SCREEN_OUT)
    o.add_argument("--nodes", default=NODES_OUT)
    t = sub.add_parser("tap"); t.add_argument("x", type=int); t.add_argument("y", type=int)
    tn = sub.add_parser("tap-node"); tn.add_argument("node_id", type=int)
    tt = sub.add_parser("tap-text"); tt.add_argument("text")
    s = sub.add_parser("swipe")
    s.add_argument("direction", choices=["up", "down", "left", "right"])
    ty = sub.add_parser("type"); ty.add_argument("text")
    ty.add_argument("--submit", action="store_true")
    k = sub.add_parser("key"); k.add_argument("key", choices=["back", "home", "recents"])
    oa = sub.add_parser("open"); oa.add_argument("app", help="包名或应用名")
    w = sub.add_parser("wait"); w.add_argument("ms", type=int)
    for p in (t, tn, tt, s, ty, k, oa, w):
        p.add_argument("--no-observe", action="store_true")
    args = ap.parse_args()

    if args.cmd == "devices":
        print(json.dumps(req("GET", "/v1/devices"), ensure_ascii=False, indent=1))
        return
    device = pick_device(args.device)

    if args.cmd == "observe":
        observe(device, args.out, args.nodes)
    elif args.cmd == "tap":
        act(device, "tap", {"x": args.x, "y": args.y}, args.no_observe)
    elif args.cmd == "tap-node":
        act(device, "tap_node", {"node_id": args.node_id}, args.no_observe)
    elif args.cmd == "tap-text":
        data = observe(device)
        cands = [n for n in data.get("nodes", [])
                 if args.text in (n.get("text") or "") or args.text in (n.get("desc") or "")]
        if not cands:
            sys.exit(f"屏幕上没找到「{args.text}」，先看截图确认")
        # 优先可点击、面积最小（最具体）的节点
        def area(n):
            b = n["bounds"]; return max(1, (b[2]-b[0]) * (b[3]-b[1]))
        cands.sort(key=lambda n: (not n.get("clickable"), area(n)))
        print(f"点 [{cands[0]['id']}] {cands[0].get('text') or cands[0].get('desc')}")
        act(device, "tap_node", {"node_id": cands[0]["id"]}, args.no_observe)
    elif args.cmd == "swipe":
        pts = {"up": (500, 750, 500, 300), "down": (500, 300, 500, 750),
               "left": (800, 500, 200, 500), "right": (200, 500, 800, 500)}[args.direction]
        act(device, "swipe", {"x1": pts[0], "y1": pts[1], "x2": pts[2], "y2": pts[3],
                              "duration_ms": 350}, args.no_observe)
    elif args.cmd == "type":
        act(device, "type", {"text": args.text, "submit": args.submit}, args.no_observe)
    elif args.cmd == "key":
        act(device, "key", {"key": args.key}, args.no_observe)
    elif args.cmd == "open":
        act(device, "open_app", {"app": args.app}, args.no_observe)
    elif args.cmd == "wait":
        act(device, "wait", {"ms": args.ms}, args.no_observe)


if __name__ == "__main__":
    main()
