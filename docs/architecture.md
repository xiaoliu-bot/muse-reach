# 架构

```
用户一句话
   │
个人 Muse（云电脑）── agent/reach.py ──HTTP──▶ relay（腾讯云/本机）
                                                      ▲ 长轮询（手机主动连出，无入站端口）
                                                      │
                                              安卓 App「Reach」
                                              ├─ 无障碍服务：截图/控件树/手势/输入
                                              └─ 前台服务：轮询指令、回传结果、停止开关
                                                      │
                                              国内 App（美团/淘宝/12306…）
```

## 为什么长轮询不用 WebSocket

GUI agent 一步要几秒（截图→模型看→决策），500ms 级轮询延迟无感；
HTTP 长轮询穿 NAT、过代理、断线重连都简单，中继零依赖。
以后要做实时看屏流再上 WebSocket。

## 观察模型

每次 `observe` 回传两样东西，互补：

- **截图**（JPEG，宽≤1080）：模型看布局、图片、价格。
- **控件树**（节点：id/text/desc/bounds/clickable/editable/package，上限 400）：
  精确点文字、找输入框，不靠坐标猜。

动作优先 `tap-text` / `tap-node`（按控件），坐标 `tap x y`（0–1000 归一化）兜底。
每步动作后自动回一张新截图验证（`--no-observe` 可关）。

## 指令集（一期）

| 指令 | 参数 | 说明 |
|---|---|---|
| observe | — | 截图 + 控件树 + 当前包名 + 敏感页标记 |
| tap | x, y (0–1000) | 坐标点击 |
| tap_node | node_id | 点上次 observe 的控件 |
| swipe | x1,y1,x2,y2,duration_ms | 滑动 |
| type | text, submit | 写入当前聚焦输入框（密码框拒绝） |
| key | back/home/recents | 全局动作 |
| open_app | package 或 name | 按包名或应用名打开 |
| wait | ms | 等页面加载 |

## 二期虚拟屏（待验证）

普通 App + 无障碍只能操作主屏。虚拟屏独立启动 App + 注入输入
通常需要 Shizuku/ADB shell、设备管理员或 root。调研见
`research/virtual-display.md`，验证通过后在 App 内加 DisplayBackend 抽象：
MainDisplayBackend（一期）/ VirtualDisplayBackend（二期），协议不变。
