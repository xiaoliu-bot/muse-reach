# 真机联调（一期）

## 1. 起中继

中继要手机能连到。两个选择：
- 云服务器：中继只听本机 `127.0.0.1:18793`，前面套 HTTPS 反代再对外。不要把 18793 明文 HTTP 直接放行公网——联调时 token 和手机截图也会明文过网。
- 本机 + 内网穿透/Tailscale：更安全，首选。

## 2. 手机装 App

装 `muse-reach-debug.apk`（Android 11+）。侧载后开无障碍可能遇到
「受限设置」：设置 → 应用 → Reach → 右上角菜单 → 允许受限设置，再去开无障碍。
国产 ROM 还要允许自启动、后台运行、关电池优化。

App 里填：中继地址、token、设备名 → 保存 → ① 开无障碍「Reach操控」→ ② 启动操控。

## 3. Muse 侧验证

```bash
export MUSE_REACH_RELAY=http://<中继>:18793 MUSE_REACH_TOKEN=<同上>
python3 agent/reach.py devices     # 看到手机 online
python3 agent/reach.py observe     # 截图存 /tmp/muse-reach-screen.jpg
python3 agent/reach.py open 美团
python3 agent/reach.py tap-text 搜索
```

## 4. 一期验收

「帮我在某 App 搜个东西、加到购物车、停在确认页」全程 agent 自己看屏、
点击、纠错，停在付款前等用户确认。通知栏「停止」随时掐断。

## 二期虚拟屏验证顺序

1. 电脑 scrcpy `--new-display` 先验证真机+目标 App（不写代码）。
2. 审计/对接 Agent-VScreen（MIT，Shizuku）。
3. 端上最小原型：造屏、启动 App、回一帧、注入一次点击。
清单见 `research/virtual-display.md`。
