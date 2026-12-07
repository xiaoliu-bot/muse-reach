# Muse Reach

Muse, reaching into your phone. 让个人 Muse 直接操作用户安卓手机：
看屏、模拟点击、滑动、输入，解决国内 App 围墙花园（无 API、账号在手机上）
导致 agent 无法下单/办事的问题。

> muse-go 这个名字保留给之后对标 dsh-go 的手机客户端项目。

## 两期目标

- **一期（主屏）**：Android 无障碍服务读屏（截图 + 控件树）+ 模拟手势，
  手机主动连中继，Muse 侧用 CLI 工具 observe → act → verify 循环操作。
  付款/提交等不可逆动作停下等用户确认；密码/验证码页交还用户。
- **二期（虚拟屏）**：agent 在后台虚拟屏操作，不占用用户主屏。
  技术路线见 `research/virtual-display.md`（Shizuku/ADB 等权限验证中）。

## 结构

- `android/` — 安卓 App（Kotlin，无障碍服务 + 前台轮询服务）
- `relay/` — 中继服务（Python 标准库，HTTP 长轮询，无第三方依赖）
- `agent/` — Muse 侧工具 CLI（observe/tap/swipe/type/open…）
- `docs/` — 架构、协议、安全门
- `research/` — 现成方案审计与虚拟屏调研

## 快速开始（开发）

```bash
# 1. 起中继（本机或腾讯云）
MUSE_REACH_TOKEN=<自己定一个长随机串> python3 relay/relay.py --port 18793

# 2. 手机装 App，填中继地址 + token + 设备名，开启无障碍与操控开关

# 3. Muse 侧操作
export MUSE_REACH_RELAY=http://<中继地址>:18793
export MUSE_REACH_TOKEN=<同上>
python3 agent/reach.py devices
python3 agent/reach.py observe --out /tmp/screen.jpg --nodes /tmp/nodes.json
python3 agent/reach.py tap-text "加入购物车"
```

安全边界见 `docs/safety.md`。本项目为个人自用工具，非 Meta 官方产品。

## 实测记录（2026-12-07，Android 14 容器）

- observe（截图+控件树）、open、tap、tap-text、swipe、key（back/home）、wait 均实测通过
- 敏感页标记（验证码等关键词）实测触发
- 已知问题：WebView 网页输入框里无障碍 `type` 写入失败（ACTION_SET_TEXT 不生效），原生 App 输入框正常；网页场景需走键盘事件注入
- 修复：targetSdk 34 需声明 `FOREGROUND_SERVICE_DATA_SYNC` 权限，否则启动操控崩溃
