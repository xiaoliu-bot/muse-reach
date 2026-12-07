# Reach Muse Reach：安卓虚拟屏技术验证调研

> 日期：2026-12-05
> 目标：agent 在后台虚拟屏上操作 App（看屏 + 点击 + 输入），不占用用户主屏，用户能同时正常用手机。
> 范围：只读资料调研，未安装、未运行任何下载的代码。结论分三档：**通 / 不通 / 待真机验证**。

## 一句话结论

**普通 App + 无障碍做不到虚拟屏；Shizuku/ADB shell 权限能做到，且已有多个开源项目实证（scrcpy、Extendroid、Ruto-GLM、Agent-VScreen、dsh-go 的“不打扰模式”）。** Reach Muse Reach 的虚拟屏路线应定为：**无障碍做主屏兜底 + Shizuku 特权助手做虚拟屏**，先用电脑 scrcpy 在用户真机上做最快验证，再做端上 Shizuku 版。

## 路线总览

| # | 路线 | 结论 | 所需权限 | 用户操作成本 |
|---|---|---|---|---|
| 1 | 普通 App + AccessibilityService 操作非主 display | **不通**（造不出能承载别人 App 的屏；屏已存在时手势/节点部分可用） | 无障碍授权 | 低，但达不到目标 |
| 2 | `createVirtualDisplay` + `setLaunchDisplayId`（普通 App 身份） | **不通** | 无（但会被系统拒绝） | — |
| 3 | Shizuku / ADB shell（UID 2000）虚拟屏 + 输入注入 | **通**（多项目实证，细节待真机验证） | Shizuku 授权（无线调试配对一次）或电脑 ADB | 中：开开发者选项、配对一次；重启后需重新启动 Shizuku |
| 4 | MediaProjection | **不通**（只能看、不能控，且看的是主屏镜像/单 App） | 每次会话用户同意弹窗 | 每次都要点同意 |
| 5 | 电脑 ADB + scrcpy `--new-display` | **通**（成熟） | USB/无线调试 | 中高：依赖电脑在线 |
| 6 | 工作资料夹 / 应用分身 | **不通**（隔离数据，不隔离屏幕） | 系统功能/Shelter 类 App | 低，但解决不了占屏 |
| 7 | 备用机 | **通** | 无 | 高：多一台设备、账号在备用机 |
| 8 | 云手机 | **通**（但账号/风控/费用问题） | 付费服务 | 中：月费 + 登录态迁移 |

---

## 1. 普通 App + AccessibilityService 能否操作非主 display

**结论：不通（作为虚拟屏方案）；部分能力在“屏已存在”时可用。**

拆开看无障碍的三件套：

- **手势**：`GestureDescription.Builder.setDisplayId(int)` 自 Android 10 起存在，手势可以指定发到某个 display。也就是说，如果一块副屏已经存在（外接屏、或别人用特权造的虚拟屏），无障碍理论上能往那块屏派发点击/滑动。
- **节点树**：`getWindows()` / `getWindowsOnAllDisplays()`（API 30+）能枚举多 display 的窗口，节点坐标带 display 归属。dsh-go 的后台屏读屏实测能读到目标 App 的 103 个元素，说明节点读取在虚拟屏上是通的（它走 Shizuku/UiAutomation 通道，见第 3 节）。
- **截图**：`AccessibilityService.takeScreenshot(displayId, ...)` 官方文档对 displayId 的描述仍写着 “must be `Display.DEFAULT_DISPLAY` for default display”，早期 AOSP 实现对非默认 display 直接抛 `IllegalArgumentException`；后来有 multi-display 支持的合并，但文档口径含糊，**不能指望它截虚拟屏**。虚拟屏看屏的正道是创建虚拟屏时把 `Surface` 接到 `ImageReader`/`MediaCodec`，自己拿像素——这不需要无障碍。

**真正的死结不在无障碍，而在造屏**：普通 App 造不出能承载其他 App 的虚拟屏（见第 2 节）。没有屏，手势和节点都无处落。所以无障碍单独用只能做主屏操控（这仍是Reach的一期兜底路线），虚拟屏必须叠加特权通道。

另外注意 Google Play 政策：无障碍服务在商店分发有严格审核（须声明为残障辅助等），侧载分发不受此限，但 Android 13+ 侧载 App 开无障碍会遇到“受限设置”，需用户手动放行。Reach若走侧载，安装引导要把这一步写清。

来源：
- AccessibilityService API 参考：https://developer.android.com/reference/android/accessibilityservice/AccessibilityService.html
- GestureDescription.setDisplayId 的 AOSP 合并记录：https://gitlab.e.foundation/e/os/android_frameworks_base/-/commit/e1e3273b10c53a618483c8f96075effe51a6b033?view=inline

## 2. createVirtualDisplay + setLaunchDisplayId 的限制

**结论：普通 App 身份不通，这是系统有意设的防线。**

AOSP 官方文档（Activity launch policy）写明安全限制：为防止恶意 App 造虚拟屏偷读用户敏感信息，App 只能在自己造的虚拟屏上启动**自己的** Activity（Android 10 口径）；系统组件（`INTERNAL_SYSTEM_WINDOW`）可任意 display 启动；持 `ACTIVITY_EMBEDDING` 的调用者可启动声明了 `FLAG_ALLOW_EMBEDDED` 的其他 App；私有 display 只允许属主或屏上已有 Activity 启动。

但实测比文档更严。一份在 Android 15 真机上逐项探针的记录显示：

- `VIRTUAL_DISPLAY_FLAG_PUBLIC | PRESENTATION` 造屏 → `SecurityException`，要求 `CAPTURE_VIDEO_OUTPUT`/`CAPTURE_SECURE_VIDEO_OUTPUT` 权限或 MediaProjection token；
- `OWN_CONTENT_ONLY` 能造出屏（无 `FLAG_TRUSTED`），但往上启动 Settings 被拒，**启动自己的 Activity 也被同样拒绝**；
- 加隐藏 flag `VIRTUAL_DISPLAY_FLAG_TRUSTED`（1<<10，不在公开 SDK 里）→ `SecurityException`，要求 `ADD_TRUSTED_DISPLAY` 权限（signature 级，普通 App 拿不到）；
- 同一块自造屏上 `Presentation.show()` 是可以的——即只能显示自己的内容，做不了“桌面”。

即：**`FLAG_TRUSTED` 是活动启动的门闩，而它需要特权**。这正是 shell/root 身份与普通 App 的分界线。

来源：
- AOSP Activity launch policy：https://source.android.com/docs/core/display/multi_display/activity-launch
- Android 15 真机探针记录：https://socket.dev/go/package/github.com/go-xrkit/android?version=v0.17.2

## 3. Shizuku / ADB shell 权限：虚拟屏 + 输入注入

**结论：通。这是Reach虚拟屏的主路线。**

原理：Shizuku 让普通 App 以 ADB shell 身份（UID 2000）调用系统 API，无需 root。shell 身份恰好握有关键权限：

- **造可信虚拟屏**：shell 可创建带 `TRUSTED` 等 flag 的虚拟屏（scrcpy 的服务端就是以 shell 身份通过 `app_process` 运行的，`--new-display` 造屏 + `--start-app` 往屏上启动任意 App，是成熟功能）；
- **启动 App 到指定屏**：`cmd activity start-activity --display N` 或特权进程内 `ActivityOptions.setLaunchDisplayId`；
- **输入注入**：`INJECT_EVENTS` 是 signature 权限普通 App 拿不到，但 shell 持有。注入走隐藏接口 `IInputManager.injectInputEvent(event, mode)`，事件先 `setDisplayId(虚拟屏id)` 再注入，触摸/按键/文本都可。scrcpy 的 Device 层就是这么做的，并注明副屏注入需 Android 10+；
- **看屏**：虚拟屏的 `Surface` 接 `ImageReader` 拿帧，或编码成视频流；
- **读节点**：经 UiAutomation/无障碍通道读虚拟屏窗口的节点树（dsh-go 实测可读）。

**现成项目实证（均为只读核查，未安装运行）：**

| 项目 | 形态 | 与Reach的关系 |
|---|---|---|
| scrcpy（Genymobile，Apache-2.0） | 电脑 ADB + 手机端 shell 服务端，`--new-display=1920x1080 --start-app=<包名>` | 最成熟的虚拟屏+注入实现；可作真机验证工具，也可参考其服务端做法 |
| Extendroid（GPL-3.0） | Shizuku RootService（AIDL）+ 虚拟屏浮窗 + WebRTC 远程 | 证明端上 Shizuku 全链路（造屏/启动/注入/串流）可行；小米需额外开弹窗权限 |
| Ruto-GLM（Apache-2.0） | Shizuku + 虚拟屏 + AutoGLM 视觉模型做自动化 | 与Reach目标最接近的形态之一：真后台自动化、主屏不受扰、多虚拟屏多开 |
| Agent-VScreen（MIT） | Shizuku 后台虚拟屏，给任意 agent 用，暴露 CLI/MCP/HTTP，带 OCR、节点解析、接管悬浮窗 | 几乎就是Reach虚拟屏层的现成件；MIT 许可友好，值得重点审计源码后决定复用/借鉴 |
| dsh-go“不打扰模式”（AGPL-3.0） | Shizuku/Sui/root/自连 ADB 多通道后台屏 | 已上线功能；其 Issue #135 提供了宝贵的失败样本（见下） |
| RedMagic-3D-Launcher、CarDeck 等 | Shizuku UserService 造可信虚拟屏 + `injectInputEvent(displayId)` | 小项目，但印证了同一套标准做法 |

**失败样本同样重要**：dsh-go Issue #135（Android 17、Shizuku 以 root 启动）中，后台屏能启动 App、能读屏，但 App 自身工具的 tap/scroll/key 全部失败；对照实验显示外部以 root/shell 身份 `input -d 13 tap/swipe/keyevent` 注入同一块屏完全成功，普通 App 身份则报 `INJECT_EVENTS` 权限错误。结论：**注入必须走特权进程，不能在 App 进程内调用**——这是实现时最容易踩的坑，Reach的特权助手必须是独立的 Shizuku UserService 进程，所有注入/启动都在那里面执行。

另一个警示：dsh-go 发布说明提到 Android 17 删除了后台屏下发输入所用的某个隐藏接口，四条通道一度只能读屏不能点，后改用其他接口解决。说明**隐藏 API 随版本变动是常态风险**，注入层要做多实现兜底（IInputManager 反射 / `input -d` 命令 / UiAutomation 注入），并在每个大版本发布时回归测试。

用户成本：装 Shizuku → 开开发者选项 → 无线调试配对（一次）→ 启动 Shizuku → 给Reach授权。手机重启后 Shizuku 需重新启动（无线调试可自启动的机型除外），这是日常使用的主要摩擦，要在产品里做状态检测和一键引导。

来源：
- scrcpy README（含虚拟屏与小米注入权限说明）：https://github.com/Genymobile/scrcpy/blob/master/README.md
- scrcpy 服务端注入实现解析：https://www.greptile.com/grepository/genymobile/scrcpy/docs/server-control-protocol-and-device-actions
- Extendroid 架构说明：https://deepwiki.com/legendsayantan/Extendroid
- Ruto-GLM 介绍：https://shizustore.com/apps/ruto-glm
- Agent-VScreen 介绍：https://skillsllm.com/skill/agent-vscreen
- dsh-go Issue #135（注入失败对照实验）：https://github.com/ccch1mneyyy/dsh-Go/issues/135
- dsh-go 发布说明（Android 17 隐藏接口变动）：https://github.com/ccch1mneyyy/dsh-Go/releases

## 4. MediaProjection 的边界

**结论：不通。它是“看主屏”的工具，不是“造第二块屏”的工具。**

- 它捕获的是**已有 display 或单个 App 窗口**的内容，投影到一个虚拟屏 Surface 上——虚拟屏只是承接镜像的画布，不能往上启动/运行别的 App，更不能注入输入；
- Android 14 起每次捕获会话都必须用户同意弹窗，token 只能用一次，`createVirtualDisplay` 重复调用抛 `SecurityException`；新增单 App 分享（只共享选定 App 窗口，不含状态栏/通知）；
- 安全窗口（支付密码、银行 App 的 `FLAG_SECURE`）截出来是黑屏；
- 适合Reach的用途只有一个：主屏模式下给 agent 看屏的备选通道（与无障碍截图二选一，无障碍截图免弹窗、更适合自动化）。

来源：https://developer.android.com/media/grow/media-projection

## 5. Android 版本差异与国产 ROM 限制

**版本线（与虚拟屏相关）：**

- **Android 10**：多 display 安全限制定型（第 2 节）；手势可指定 display；scrcpy 副屏注入的最低版本。
- **Android 11–13**：虚拟屏相关隐藏 API 相对稳定，Agent-VScreen 等项目以 11+ 为门槛、推荐 14+；13 起侧载 App 无障碍有“受限设置”放行步骤。
- **Android 14**：MediaProjection 每会话同意 + 单 App 分享；后台启动 Activity（BAL）的 PendingIntent 需显式 opt-in——Reach从后台拉起目标 App 时要注意，走 shell 启动可绕开大部分 BAL 限制。
- **Android 15**：普通 App 造屏/启动的拒绝行为有真机探针记录（第 2 节）；系统截图开始支持外接屏分别保存。
- **Android 16**：桌面模式推进，外接屏可录屏（但仅系统录屏 App，第三方仍受限）——对虚拟屏路线无直接放宽。
- **Android 17**（据 dsh-go 发布说明）：删除了后台屏输入下发用的某个隐藏接口，需换接口实现；官方 Shizuku 本体在 17 上曾出现兼容问题、社区有 fork。Reach要预留注入实现切换。

**国产 ROM（待真机逐项验证，以下为已知摩擦点）：**

- **小米/红米（MIUI/HyperOS）**：注入需额外开“USB 调试（安全设置）”且重启生效（scrcpy 官方说明点名）；Extendroid 要求开弹窗权限；后台杀进程激进，需自启动+电池白名单。
- **OPPO/一加（ColorOS）**：开发者选项里有“权限监控”可能拦截 ADB 权限；dsh-go 曾修复 OPPO/realme 确认卡按钮点不动的问题，说明其触摸/悬浮窗策略有特殊性。
- **华为（HarmonyOS/EMUI）**：需开“仅充电模式下允许 ADB 调试”；纯血鸿蒙已非安卓，不在范围。
- **vivo（OriginOS）**：无线调试配对、无障碍与后台策略各有开关，需实测。
- **通用**：各家对无障碍服务的风险提示、自动关闭、后台保活限制不同；目标 App（美团/淘宝等）本身也可能检测无障碍/注入环境并降级或拦截，支付环节大概率触发风控——产品策略上付款前停下等用户，本来就是既定设计。

## 6. 备选方案对比

| 方案 | 不占主屏 | 用主账号登录态 | 成本 | 评价 |
|---|---|---|---|---|
| Shizuku 虚拟屏（主路线） | ✅ | ✅ 本机 App | 配对一次，重启需重开 Shizuku | 唯一同时满足三者的端上方案 |
| 电脑 ADB + scrcpy 虚拟屏 | ✅ | ✅ | 电脑常在线、连线/同网 | 验证最快；可作桌面增强形态，非移动主形态 |
| 工作资料夹（Shelter 等） | ❌ 仍在主屏显示 | ❌ 独立数据/需重新登录 | 低 | 只隔离数据不隔离屏幕；可与虚拟屏叠加解决“同 App 双开/任务被移走”问题 |
| 应用分身（厂商功能） | ❌ | ❌ 第二账号 | 低 | 同上，且仅部分 App 支持 |
| 备用机 | ✅ | ⚠️ 账号登在备用机 | 购机+维护 | 最稳的兜底；适合高频/长任务，但登录态与主手机分离 |
| 云手机 | ✅ | ⚠️ 账号登在云端 | 月费 | 风控与账号安全风险最高，国内平台对云手机环境敏感，不推荐碰支付类账号 |

一个容易忽略的细节：**同 App 任务冲突**。把已在主屏运行的 App 启动到虚拟屏，系统可能把现有任务整体移过去（用户主屏上 App 就没了），或因单例/启动模式拒绝第二实例。对策是启动时用多任务 flag、或配合工作资料夹/分身开第二实例、或任务前检测并提示用户。此项必须进真机测试清单。

## 推荐验证顺序

1. **电脑 scrcpy 先行（半天内）**：用户真机开 USB 调试，`scrcpy --new-display=1080x1920/420 --start-app=<目标App>`，验证：虚拟屏能起、目标 App 能在屏上跑、鼠标点击/键盘输入有效、主屏同时可正常使用、同 App 任务冲突表现。这一步不写一行代码，先证明“这台手机+这个 App”在虚拟屏上成立。
2. **审计 Agent-VScreen 源码（MIT）**：看其 Shizuku UserService、造屏 flag、注入实现、节点/OCR 读取、接管悬浮窗，评估直接复用其虚拟屏层 vs 借鉴重写。Extendroid（GPL）只作思路参考，不抄代码。
3. **端上最小原型**：Reach App + Shizuku UserService，只做四件事——造屏、启动一个 App、回传一帧截图、注入一次点击。跑通即证明主路线在用户机型成立。
4. **补齐操控闭环**：节点树读取、滑动/输入/按键、IME 在虚拟屏上的行为、悬浮接管/停止、任务冲突处理、Shizuku 掉线恢复。
5. **目标 App 实测**：设置、B 站、美团、淘宝、12306 逐个走“搜索→详情→加购/选座→停在确认页”，记录风控与安全窗口表现。

## 真机测试清单

**环境记录**：品牌/型号、ROM 版本、Android 版本、Shizuku 版本与启动方式（无线调试/USB/root）、目标 App 版本。

**基础链路**
- [ ] Shizuku 配对、授权、重启手机后恢复流程耗时
- [ ] 造虚拟屏成功，displayId/分辨率/dpi 正确，释放后无残留
- [ ] 启动系统设置到虚拟屏，主屏同时刷视频/聊天不受影响
- [ ] 虚拟屏截图回传清晰、帧率/延迟可接受
- [ ] 注入点击/滑动/返回键生效，且只作用于虚拟屏（主屏不误触）
- [ ] 文本输入：中文 IME 在虚拟屏上是否弹出、能否注入文本、剪贴板粘贴是否可用
- [ ] 节点树能读到虚拟屏窗口元素，坐标与截图对齐

**冲突与边界**
- [ ] 目标 App 已在主屏运行时启动到虚拟屏：任务被移走还是双开？用户主屏表现如何
- [ ] 虚拟屏 App 弹权限窗、跳其他 App（如跳支付宝/微信支付）时落在哪块屏
- [ ] 安全窗口（支付密码页）截图是否黑屏、节点是否可读
- [ ] 锁屏/息屏时虚拟屏任务是否继续、唤醒后状态
- [ ] 来电、闹钟、系统弹窗是否抢占虚拟屏
- [ ] 音频焦点：虚拟屏 App 播放声音是否打断主屏
- [ ] 长时间运行（30 分钟）发热、耗电、被 ROM 杀后台情况
- [ ] Shizuku 被杀/授权撤销后Reach的报错与恢复引导

**目标 App 场景**（每个 App 记录：能启动/能读屏/能点击/能输入/风控提示）
- [ ] 美团：搜索→店铺→加购→停在确认订单页
- [ ] 淘宝/京东：搜索→详情→加购
- [ ] 12306：查票→选车次→停在乘车人确认前
- [ ] 微信小程序：打开→浏览（预期风控最严，单独记录）
- [ ] B 站/抖音：浏览类任务（低风险对照组）

**ROM 专项**
- [ ] 小米：“USB 调试（安全设置）”开关与重启、自启动/电池白名单、弹窗权限
- [ ] OPPO/vivo/华为：权限监控、ADB 相关开关、无障碍受限设置放行路径
- [ ] 无障碍服务被系统自动关闭的频率与恢复方式
