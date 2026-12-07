# Reach Muse Reach — GitHub 现成方案审计

审计日期：2026-12-05。方法：只读 README、许可证、文档与源码树/关键源码（浅克隆只读查看），未安装、未运行任何下载的代码。Star 数为审计时公开页面约数，会变动；活跃度以默认分支最近提交为准。

项目目标回顾：让个人 Muse（云端）直接操作用户安卓手机——看屏 + 模拟点击/输入，解决国内 App 无 API 的下单等问题。一期主屏无障碍操控，二期虚拟屏不占用主屏。

## 一句话结论

**不要整仓 fork 任何一个现成 agent 产品；以 ClosePaw（Apache-2.0）为安卓端骨架候选做薄改造（把它的本机 LLM 循环换成 Muse 中继客户端），安全门设计借 dsh-go + nanoMuse，虚拟屏二期直接对接/借鉴 Agent-VScreen（MIT）的 MCP/HTTP 协议与权限模型；研究型框架（AutoGLM/AppAgent/MobiAgent/mobile-use）只借动作空间与提示词，不作产品底座。**

理由：所有现成产品的大脑都是「手机本机跑的 BYO 模型」，而Reach的大脑是云端个人 Muse，整仓 fork 等于把不需要的聊天/引擎/沙箱全背上；真正稀缺且难写的是三块——无障碍操控层、虚拟屏层、安全门——这三块都有可借鉴甚至可摘的成熟实现。

## 对比表

| 候选 | 许可证 | 活跃（最近提交） | 操控方式 | 看屏方式 | 安全门 | 虚拟屏 | 可复用程度 |
|---|---|---|---|---|---|---|---|
| [ccch1mneyyy/dsh-go](https://github.com/ccch1mneyyy/dsh-go)（~38k★） | AGPL-3.0（品牌/吉祥物素材不在授权内） | 2026-12-05 当天，极活跃 | 无障碍（主屏）；Shizuku/Sui/root/自连 ADB（后台屏、shell） | 控件树文字 + 截图（视觉模型时）；银行卡/身份证号本地打码 | **最成熟**：三档确认（默认每次问：进新 App/发送/删除/付款）、支付银行券商默认禁碰、微信每步确认、密码/验证码/支付/系统设置默认交还用户、解除限制需长按确认、悬浮条暂停/长按停止、任务 3 分钟无动作自停 | ✅ Android 14+「不打扰模式」，Shizuku 或自连 ADB，带实时预览小窗 | 摘模块/借设计；整仓不建议（Flutter+本机引擎极重，AGPL 传染，品牌素材禁用） |
| [nano-muse/nanoMuse](https://github.com/nano-muse/nanoMuse)（~3.9k★） | GPL-3.0-or-later | 2026-12-03，活跃 | 无障碍；后台 Hands 显示走 Shizuku 特权服务 | 截图为主 + 控件树为辅（密码字段可识别） | **Sentinel**：工具风险分级、敏感词（确认支付/转账/提交订单/发送/删除）升级审批、无控件命中的坐标点击保守送审、胶囊 Stop、阶梯原则（API/CLI/MCP 优先，屏幕最后） | ⚠️ 代码里已有 BackgroundHandsDisplay + Shizuku 显示服务，但文档口径仍以主屏为主，成熟度待真机验证 | 借设计（Sentinel/阶梯/中文敏感词）；整仓不建议（GPL、全平台大仓、基于 OpenMinis） |
| [OpenMinis/OpenMinis](https://github.com/OpenMinis/OpenMinis)（~6.3k★） | GPL-3.0 | 2026-10-26 | 无障碍 + Shizuku（shell/装卸/权限） | 控件树（NodeRegistry 节点注册表）+ 无障碍截图 | 权限分层与受限设置引导；无支付级细粒度门 | ❌ 未发现 | 借设计（节点注册表、offload 工具 API 形状）；nanoMuse 的上游，二选一借鉴即可 |
| [yxq953/MuseLite](https://github.com/yxq953/MuseLite)（~93★） | GPL-3.0 | 2026-10-11，近两月无提交 | 无障碍 + 前台任务服务 | 控件树 + 无障碍截图 | 默认关闭、需手动开启；无细粒度审批 | ❌ | 只借鉴：单个 PhoneAccessibilityService.java 可读性好，适合当无障碍 API 入门参考；Python/BeeWare 打包、debug APK，不作底座 |
| [imoonkey/closepaw](https://github.com/imoonkey/closepaw)（71★） | **Apache-2.0** | 2026-06-04，约半年未更新 ⚠️ | 无障碍（主屏）；Shizuku（虚拟屏、Chrome CDP） | 控件树默认 + 可选截图/混合 | 银行/验证器/加密钱包硬封禁不可覆盖、新 App 逐个审批（始终/本次/拒绝）、FLAG_SECURE 不可见、悬浮胶囊暂停/接管/停止、点击可视化 | ✅ VirtualDisplayPlatform（Shizuku），与 AccessibilityPlatform 同抽象 | **最佳 fork 骨架候选**：纯 Kotlin 原生、平台抽象干净、许可证宽松；风险是小项目停更、Android 12+、无支付级审批（需自加） |
| [kilolonion/agent-vscreen](https://github.com/kilolonion/agent-vscreen)（~215★） | **MIT**（可选图标检测模型为独立 AGPL 数据，默认不启用） | 2026-12-05 当天，极活跃 | Shizuku/兼容分支或 root（虚拟屏）；只读无障碍 | 无障碍树 + 离线 OCR（PP-OCRv6/ML Kit）+ 截图，动作后回报变化 | **细粒度**：每 agent 独立令牌、六行权限表（只看/稳妥/省心/全权）、App 禁止/只读、付款高风险须手机端生物识别/PIN 强确认、悬浮窗长按接管/一键叫停、密码步骤 handoff 回主屏 | ✅ **专做虚拟屏**，CLI/MCP/HTTP 三接口，本机仅监听 127.0.0.1，远程走 Tailscale，公网 MCP 实验性默认关 | **二期直接对接或摘协议**：不绑模型、为外部 agent 而生，与Reach架构天然契合；注意 main 为 beta、小项目、需审计令牌存储与远程面 |
| [droidrun/mobilerun](https://github.com/droidrun/mobilerun)（~10k★） | MIT | 2026-12-03 前后，活跃 | 电脑 ADB + 手机 Portal 无障碍 App | 控件树 + 截图 | 弱：公开对比称代码内无确认门 | ❌ | 借设计（Portal 协议、节点引用）；主机拴 ADB，不适合云端 Muse 直连用户手机 |
| [zai-org/Open-AutoGLM](https://github.com/zai-org/Open-AutoGLM)（~26.6k★） | Apache-2.0 | 2026-03-06，趋缓 | 电脑 ADB/HDC + ADB Keyboard 输入法 | 纯截图（视觉模型） | 敏感操作确认回调、登录/验证码人工接管 | ❌ | 只借鉴：国内 App 覆盖与动作空间、安全确认回调形状；研究框架+专用模型，非产品底座 |
| [TencentQQGYLab/AppAgent](https://github.com/TencentQQGYLab/AppAgent)（~6.8k★） | MIT | 2025-03-19，基本停更 | 电脑 ADB | 纯截图（网格定位） | 无成型安全门 | ❌ | 只借鉴：探索/演示学习、元素知识库思路；研究代码 |
| [IPADS-SAI/MobiAgent](https://github.com/IPADS-SAI/MobiAgent)（~1.9k★） | Apache-2.0 | 2026-07-17 | 电脑 ADB 为主，另有安卓 App（无障碍） | 截图为主 | 无成型安全门 | ❌ | 只借鉴：国内 App 任务样例（美团/支付宝/微信/小红书等 workflow 示例）、记录回放思路 |
| [MadeAgents/mobile-use](https://github.com/MadeAgents/mobile-use)（~274★） | MIT | 2026-07-10 | 电脑 ADB + UIAutomator2 | 截图 | 无 | ❌ | 只借鉴：分层反思 agent 结构；研究代码 |

## 逐个要点

### dsh-go：安全门与虚拟屏的参考答案，但别整仓 fork
- 手机操控是独立子系统（`app/android/.../phone/`，含 SafetyGate、SensitiveWords、悬浮条、后台显示、MCP server 等数十个文件），成熟度全场最高，且当天仍在提交。
- 三档确认 + 应用分层名单（禁碰/每步确认/始终允许）+ 解除限制长按 + 本地脱敏，这套直接作为Reach安全门的设计蓝本。
- 虚拟屏已落地：Android 14+，Shizuku/自连 ADB/root/Sui 四通道，带只读实时预览小窗与暂停/停止。证明二期路线在国内机型上可走通。
- 不整仓 fork 的原因：AGPL-3.0 传染、品牌素材明文禁用、Flutter + 本机 Ubuntu 引擎与Reach（云端大脑、薄客户端）架构相反，摘模块也要先谈清许可证边界（自用无妨，公开发布须 AGPL 开源或只借设计重写）。

### nanoMuse Hands：产品哲学最接近Reach
- 出发点与Reach完全一致：国内 App（12306/微信/支付宝/美团）无 API，只能用手。阶梯原则（技能/CLI/MCP → 登录态抓取 → 浏览器 → 屏幕）值得原样采纳，避免什么都上屏。
- Sentinel 的判定细节可借：敏感词命中升级、坐标下无控件则保守送审、密码永不代输、付款未明确授权不确认。
- 看屏是截图为主、控件树为辅；Reach建议反过来或并重——控件树便宜且准，截图兜底自定义绘制界面（如淘宝/美团大量自绘控件）。
- GPL + 全平台大仓（基于 OpenMinis），借设计不摘代码；其后台显示代码存在但文档未主推，成熟度存疑。

### OpenMinis / MuseLite：参考实现
- OpenMinis 的 AccessibilityOffloadHandler + NodeRegistry 是「控件树 → 带编号节点 → 按节点点击」的干净范式，Reach一期工具 API 可照此形状设计（GPL，只借形状）。
- MuseLite 体量最小，单个 Java 无障碍服务文件把读树/点击/输入/截图/手势都演示了，适合开发时对照 API；其余（Python 打包、debug 签名、无安全门）不取。

### ClosePaw：唯一适合当骨架 fork 的
- 纯 Kotlin 原生安卓，`AccessibilityPlatform` 与 `VirtualDisplayPlatform`（Shizuku）共用同一平台抽象——正好对应Reach一期/二期，不用重构。
- 悬浮胶囊（暂停/接管/插话）、点击可视化、per-app 技能文件（SKILL.md 教 agent 操作特定 App）都是现成的好设计。
- Apache-2.0，可闭源改造商用，只需保留声明。
- 风险：71★、2026-06 后无提交、仅 1 个 release、要求 Android 12+；安全门只有硬封禁 + 逐 App 审批，缺支付/发送/删除级确认，必须按 dsh-go 蓝本补。
- 改造点明确：删/换本机 ReAct LLM 循环与 BYO 模型配置，换成「配对 Muse + 中继长连接 + 工具调用执行器」；保留平台层、胶囊、轨迹记录。

### Agent-VScreen：二期现成件，先对接验证再决定自研
- 它不做大脑、只做副屏，CLI/MCP/HTTP 给外部 agent 用——Reach云端 Muse 正是它的目标用户，甚至一期都不用等：装上它 + Shizuku，Muse 经 Tailscale/中继就能在虚拟屏操作，快速验证用户手机机型兼容性与国内 App 表现。
- 权限模型（独立令牌、权限表、生物识别强确认、handoff 密码回主屏、teach 演示存步骤）比多数 agent 产品都细，值得作为Reach二期标准。
- 注意：main 分支为 beta、项目年轻（2026-11 创建）；公网 MCP 为实验功能，Reach只走私有网络/自有中继，不开放公网面；正式集成前需源码审计令牌存储、签名校验与远程通道。

### 研究型框架：借动作空间，不借底座
- Open-AutoGLM / AppAgent / MobiAgent / mobile-use 共同点：电脑拴 ADB、纯截图、为论文/基准而生、无产品级安全门与常驻连接。价值在动作空间定义（tap/swipe/type/open/wait/ask_user/terminate）、国内 App 任务样例、失败反思与记录回放思路。
- Mobilerun 是其中最产品化的（MIT、Portal 无障碍 App、节点引用），但仍是主机 ADB 模型且安全门弱，借协议设计即可。

## 推荐路线

1. **一期（主屏）**：以 ClosePaw 为骨架 fork（Apache-2.0），保留无障碍平台层 + 悬浮胶囊 + 轨迹；大脑换成 Muse 中继客户端（手机主动外连、配对码绑定、工具调用往返）；安全门按 dsh-go 蓝本补齐（三档确认、应用名单、密码/验证码/支付交还、本地脱敏），判定细节借 nanoMuse Sentinel（敏感词、坐标无控件送审）；看屏用控件树 + 截图双通道，节点编号借 OpenMinis/Mobilerun 形状。
2. **二期（虚拟屏）**：先用 Agent-VScreen 在用户真机上验证（Shizuku + 虚拟屏 + 国内 App），验证通过后二选一：直接以 MCP/HTTP 对接它作为Reach的副屏组件（MIT，保留声明），或把其协议与权限模型移植进 ClosePaw 的 VirtualDisplayPlatform。不要从零写虚拟屏。
3. **自研部分**（现成方案没有的）：Muse 侧工具协议与中继（配对、令牌、审计日志、任务状态）、国内 App 的 per-app 技能与敏感词表、付款前停靠的下单流程模板、与 Muse 记忆/目标系统的衔接。
4. **许可证纪律**：可摘代码——ClosePaw（Apache-2.0）、Agent-VScreen（MIT）、Mobilerun/AutoGLM（MIT/Apache，借鉴为主）；只借设计不摘代码——dsh-go（AGPL+品牌禁用）、nanoMuse/OpenMinis/MuseLite（GPL）。若将来决定整仓 AGPL 开源，dsh-go 摘模块可重新评估。

## 待真机验证（审计无法替代）

- 用户手机品牌/安卓版本：虚拟屏与 Shizuku 在国产 ROM 上的存活与后台限制（dsh-go/Agent-VScreen 均有针对小米/华为/OPPO/vivo 的放行引导，说明这是主要坑）。
- 目标 App（美团/淘宝/12306 等）在虚拟屏上的风控表现：部分 App 检测副屏/无障碍并降级或拦截，需逐个实测。
- 无障碍服务被系统回收的频率与恢复策略（dsh-go 已做自动恢复，值得借鉴）。
