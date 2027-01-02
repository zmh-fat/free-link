# Ocean 手机端 App · 转接文档

> 更新：2027-01-02 15:10 · 当前版本 **26.0.8.0**（版本码 26000800，tag `v26.0.8.0`）；电脑端 **Ocean 2.2.0**
> 26.0.8.0：JoyAI-VL-Interaction 实时交互页（截屏/选图、会话、主动说话/保持沉默/委托）；委托→电脑 Agent；电脑鼠标键盘 Computer Use（点击/双击/右键/拖动/滚动/输入/组合键，手机审批+重试+画面变化验证）；需在 App 填 JD Cloud sk- Key。

---

## 1. 一句话

Android 原生 AI 助手（Kotlin + 经典 View + Material 3）。后端是自研的
「Ocean」系列模型服务（云端 Cadence + 手机端 Homer），另有全屋智能面板
「多点智能」、命令行 CLI、以及 OpenID Connect 登录「TouchFish Auth」。

仓库分两个版本（同一套代码，两个 applicationId）：
- **主版** `com.aibrowser.app`，应用名「Free net悦联」
- **特别版** `com.touchfish.ai`，应用名「touchfish AI」，用彩色小鱼图标

---

## 2. 工作目录（本机）

```
D:\Documents\deepseek-harness\default-workspace\AIBrowser
```

| 东西 | 完整路径 |
|---|---|
| 工程根 | `D:\Documents\deepseek-harness\default-workspace\AIBrowser` |
| Gradle 工程 | `...\AIBrowser\app` |
| 源码 | `...\AIBrowser\app\src\main\java\com\aibrowser\app` |
| 资源 | `...\AIBrowser\app\src\main\res` |
| 特别版专属资源 | `...\AIBrowser\app\src\touchfish\res` |
| 构建配置 | `...\AIBrowser\app\build.gradle.kts` |
| 最新安装包 | `...\AIBrowser\dist\latest\standard-latest.apk` / `touchfish-latest.apk` |
| 归档安装包 | `...\AIBrowser\dist\双版本-26.0.6.XX\` |
| 回档说明 | `...\AIBrowser\LTS.md`（LTS 标记 `lts-26.0.6.61`） |
| CLI 源码 | `E:\ocean ai\cli\`（ocean.py / ocean.cmd / README.md） |
| 服务端 | `http://189.24.78.12`，SSH root@189.24.78.12（密码见第 12 节） |

### 环境

```
JDK      D:\jdk
Android  C:\Users\Administrator\AppData\Local\Android\Sdk
Python   C:\Users\Administrator\AppData\Local\Programs\Python\Python312\python.exe
         （注意：带 paramiko 的是这个；.dsh 自带 python 没有 paramiko）
```

### Git

```
远端      https://github.com/zmh-fat/free-link.git
本地分支  master
推送到    main（git push origin master:main）
```

---

## 3. 构建（必须同时构建两个版本）

```powershell
$env:JAVA_HOME='D:\jdk'
$env:ANDROID_HOME='C:\Users\Administrator\AppData\Local\Android\Sdk'
cd D:\Documents\deepseek-harness\default-workspace\AIBrowser
.\gradlew.bat assembleStandardRelease assembleTouchfishRelease
```

产物：

```
app\build\outputs\apk\standard\release\app-standard-release.apk
app\build\outputs\apk\touchfish\release\app-touchfish-release.apk
```

构建完成后 Gradle 任务 **syncLatest** 自动复制到：

```
dist\latest\standard-latest.apk
dist\latest\touchfish-latest.apk
```

> 老的 `assembleRelease` 现在不产出标准 flavor 的包；那个路径的
> `app\build\outputs\apk\release\app-release.apk` 只是手动拷过去的兼容副本。
> 出现 R8/classes.dex 被占用时：先 `.\gradlew.bat --stop` 再构建。

---

## 4. 版本号规则

- **只能升，不能复用**：`versionCode = 26000683`（升到 26.0.6.82 对应 26000683）
- 版本名格式 `26.0.6.N`（`N` 递增）
- 改代码就必须升版本号，否则装不上去
- 每次发布：`git tag v26.0.6.XX` + 推到 GitHub
- 有 LTS 标记：`lts-26.0.6.61`（回档点）

---

## 5. 发布流程（客户端）

```powershell
# 1) 改版本号（app\build.gradle.kts）
# 2) 构建两个 flavor
# 3) 上传服务器 + 改清单（用 Python paramiko 脚本，见下）
# 4) 更新本地 update.json / dist 归档
# 5) 提交 + 打 tag + 推送
git add -A -- . ':!glass'
git commit -F <消息文件>        # 注意：-m 带大括号/换行会被 PowerShell 弄坏
git tag v26.0.6.XX
git push origin master:main
git push origin v26.0.6.XX
```

服务器端发布要做的事（**两个版本都要做**）：

| 文件 | 内容 |
|---|---|
| `/www/wwwroot/ocean/download/ocean-android-<ver>.apk` | 主版 APK |
| `/www/wwwroot/ocean/download/touchfish-ai-<ver>.apk` | 特别版 APK |
| `/www/wwwroot/ocean/version.json` | 主版更新清单 |
| `/www/wwwroot/ocean/touchfish.json` | 特别版更新清单 |

清单格式（**build 必须递增**，App 按 build 比较）：

```json
{
  "latest": "26.0.6.82",
  "build": 26000683,
  "min_supported": "26.0.6.76",
  "min_build": 26000677,
  "url": "http://189.24.78.12/download/ocean-android-26.0.6.82.apk",
  "notes": "…",
  "force": false
}
```

App 行为：启动时 `checkUpdateOnLaunch()`，6 小时内只查一次；
主版读 `version.json`（备用 `/api/app/version`），特别版读 `touchfish.json`；
`min_build` 大于本地 build 或 `force:true` → 强制更新；否则可「稍后」。
下载后可走系统安装器（同一签名）。

---

## 6. 服务端布局（只读参考，不动他的代码）

```
/www/wwwroot/ocean/
├─ api.py                FastAPI（训练师维护，别改）
├─ config.json           app_version / app_* / slots_per_week / prompt_ai …
├─ ocean.db              登录与会话
├─ index.html            官网首页（含登录/对话/画图/下载/控制台/管理）
├─ version.json          主版更新清单（我们维护）
├─ touchfish.json        特别版更新清单（我们维护）
├─ cli.json              CLI 更新清单（我们维护）
├─ download/
│   ├─ ocean-android-26.0.6.XX.apk
│   ├─ touchfish-ai-26.0.6.XX.apk
│   └─ ocean-cli-1.1.1.zip
├─ hub_mock.py            多点智能 mock 中枢（8081；systemd ocean-hub；nginx /hub/ → 8081；assistant 已接 Jarvis）
└─ config.json.bak
```

接口速查：

| 接口 | 说明 |
|---|---|
| `POST /api/login {"contact":"手机号或邮箱"}` | 返回 x-token（30 天） |
| `GET /api/slot` | 名额与开放时间（`next_open`） |
| `POST /api/slot/reserve` | 抢名额 |
| `GET /api/models` | 模型目录（权威来源） |
| `POST /v1/chat/completions` | 云端模型（需要周六窗口；root 不受限） |
| `POST /phone/v1/chat/completions` | 手机端 Homer（不需要名额） |
| `GET /api/app/version` | 训练师版更新接口（我们用静态 version.json 为主） |
| `GET /api/images/generate` 等 | 画图队列（见桌面文档） |

**重要：不要动 api.py / nginx / 数据库**。我们只维护静态文件
（version.json / touchfish.json / cli.json / download/*）。

---

## 7. Ocean 服务行为（踩过的坑，必读）

- **开放时间**：每周六全天（00:00–24:00），名额 100，先到先得；
  **普通账号在非周六会拿到 HTTP 403**
  `{"detail":"接口每周六全天开放","open":false,"next_open":"2027-01-02T00:00+08:00"}`
  root 账号 `00000000000` 不受限（App 里同样可以登录它）。
- 登录：`POST /api/login`，**不发验证码**；token 放 `x-token` 头。
- 模型 id（以 `/api/models` 为准，别硬编码）：
  目前 `ocean-cadence-2.8`（Cadence 2.8 Green，App 默认官方模型）、`cadence-homer`（Cadence Blue）；
  旧的 `ocean-cadence-1` / `ocean-cadence-code-1` 仍能用（网关别名）。
- **流式帧**：服务端发的是 `data: {"delta":"…"}`（顶层 delta），
  也兼容 OpenAI 格式 `choices[0].delta.content`。解析器两套都要支持，
  否则 UI 空白（历史大坑）。
- **SSE 被 gzip 压住会把流式变成「等完再出」**：请求头固定
  `Accept-Encoding: identity`；逐行读 + 按 `\n\n` 分块解析。
- **工具调用（26.0.6.83 已修）**：Ocean 云端模型 `supportsTools` 已开；26.0.6.83 起：
  - `performWithToolFallback()` 只在「既无 content 也无 toolCalls」时才去掉 tools 重试（之前只判断 content，导致只返回 tool_calls 时被误重试）；
  - 服务端 `ocean-cadence-2.8` 带 `tools` 时原样转发到支持 function calling 的本地 80B 通道（不再走编码 Agent）；不带 tools 的编码请求才走 2.8 Agent；
  - App 默认全部工具开放：`buildTools()` 不再按模式隐藏 shell / script / self_patch；`shell_exec` / `script_run` / `self_patch` 永远弹确认；
  - 真机验证：`帮我打开微信` → 弹「AI 想要操控手机」→ 允许 → 微信启动；`用 shell 执行 echo hello_jarvis` → 确认 → 返回 `hello_jarvis`。
- **上下文（26.0.6.84 已修）**：80B `-c` 从 32768 提到 **49152**（48K）。
  - 之前长对话（实测请求 35004 tokens）超过 32K，llama 报 `exceeds the available context size (32768)`，VPS 又把它当「云端算力未启动」回 503，App 显示「服务器暂时无法使用」。
  - App 侧：`AiProfile.contextTokens=49152`；`OpenAiClient.trimForContext()` 按估算 token 裁剪（保留 system + 最近若干轮，tool_calls/tool 成组保留；截断超长 tool 结果/用户文本），发送前自动压缩历史。
  - 服务端：`/v1` 转发本地 80B 前按 40K 估算裁剪；仍超时返回 400 + 明确「上下文太长」；不再一律 503。
  - 实测：37K token 请求 200（6.2s）；100K 字符极端请求自动丢弃最早轮次后 200；App 不再报「服务器暂时无法使用」。
- **241K（26.0.6.85）**：App `contextTokens=241664`；服务端 `_trim_chat_for_context` 目标 237000；80B 需用 `-c 241664 -ctk q8_0 -ctv q8_0 --flash-attn on --no-mmap`（脚本 `E:\ocean ai\build\start_qcn_241k.sh`；KV 估算约 5.9GB fp16 / q8 约 3.1GB，48GB 显存可行；启动失败则回退 32768/49152）。**注意：当前 AutoDL 80B 实例/网关未运行（上游 404），开机后需应用该脚本并验证 241K 实际启动。**
- **手机端 Homer**：
  - 路径 `/phone/v1/chat/completions`，**不要传 model 字段**（单模型接口）
  - 上下文只有 **1024 tokens** → `trimForPhone()` 按 700 token 预算裁剪历史
  - 请求体只发 `messages + stream`（`max_tokens`/`temperature` 曾导致 502）
  - 输出是 4 字/秒，超时 300 秒；服务端回 503 表示「手机上的 AI 没在运行」
- 服务端曾出现 **UTF-8 双重编码**（requests `decode_unicode=True` 按 Latin-1 猜），
  客户端 `TextRepair.fix()` 会自愈 `ä¸­` 这类乱码。
- 身份过滤：服务端会拦截「你是什么模型」类问题并替换文案（正常，不报错）。

---

## 8. TouchFish Auth（OIDC 登录）

- Issuer：`https://auth.ils.touchfish.xin`
- 发现文档：`/.well-known/openid-configuration`
- 端点：`/authorize` · `/token` · `/api/userinfo` · `/.well-known/jwks.json`
- 协议：Authorization Code + **PKCE（S256）**，公开客户端（token_endpoint_auth_methods 含 `none`）
- 我们使用的回调（loopback）：`http://127.0.0.1:18930/callback`
- **需要在控制台「新建应用」拿到 client_id**，App 里：
  `设置 → 账号与登录` → 底部 client_id 一行点击填写。
- 登录方式：TouchFish 账号密码 / TouchFish V5 / **GitHub** / **Google** / CP-OAuth
  - GitHub 直连：`/api/auth/oauth/github/start?redirect=<authorize URL>`
  - Google 同：`/api/auth/oauth/google/start?redirect=...`
- App 实现：`ui/AuthActivity.kt`（登录页）+ `ui/AuthWebActivity.kt`（WebView 拦截回调）
  + `data/TouchFishAuth.kt`（PKCE 与 token 交换、userinfo）
- 两个版本都有同一套登录方式（共享 `src/main` 代码）。

---

## 9. 客户端关键文件

```
app/src/main/java/com/aibrowser/app/
├─ Brand.kt                    品牌名（Free net悦联 / touchfish AI），读 BuildConfig.EDITION
├─ ui/MainActivity.kt          主界面（底部四 tab：对话/工具/多点智能/设置）
├─ ui/StartPage.kt             对话页
├─ ui/SettingsActivity.kt      设置详情（分组 + 自绘图标 ic_set_*.xml）
├─ ui/AuthActivity.kt          账号与登录页（毛玻璃）
├─ ui/AuthWebActivity.kt       TouchFish Auth WebView
├─ ui/SmartHomePanel.kt        多点智能控制面板（设备/场景/assistant）
├─ ui/DrawerPanel.kt           侧边抽屉
├─ ui/AiProfileActivity.kt     AI 接口配置列表
├─ ai/ChatController.kt        发送、分段气泡、看门狗、错误显示
├─ ai/OpenAiClient.kt          OpenAI 兼容客户端 + SSE 解析 + 工具回退 + 429/503 重试
├─ ai/LolitaClient.kt          Lolita 专用 SSE（split_messages）
├─ ai/AiProfile.kt             接口配置模型（customPath 用于 Homer）
├─ ai/TextRepair.kt            乱码自愈
├─ ai/Prompts.kt / DeviceTools 等（系统提示词、工具）
├─ data/OceanPresets.kt        Ocean 预设、健康检查、applyModel
├─ data/OceanModels.kt         /api/models 同步（6 小时一次）
├─ data/OceanAccount.kt        登录 / 名额 / reserve
├─ data/TouchFishAuth.kt       OIDC 客户端
├─ smart/SmartHomeClient.kt    全屋中枢 HTTP 客户端（/health /devices /scenes /assistant /pair）
├─ update/UpdateChecker.kt     更新清单（version.json / touchfish.json）
├─ diag/NetLog.kt              网络日志（设置 → 诊断）
└─ tools/…                     10 个工具模块（网络/文件/传感器/bot/任务/设备/系统/脚本/shell）
```

资源：`res/drawable/ic_set_*.xml` 是自绘设置图标（24dp stroke 1.7）；
`res/values/colors_glass.xml` 与 `values-night` 是毛玻璃配色；
`bg_glass_card / bg_glass_input / bg_glass_button / bg_glass_pill` 是玻璃样式。

---

## 10. 已知限制 / 待办

1. **真机验证（2026-12-27）**：华为 P50 Pro（JAD-AL00，Android 12 / EMUI 14.2）已装 26.0.6.83 并验证：默认模型显示 `Cadence 2.8 Green`、`帮我打开微信` 工具调用成功、`shell_exec` 执行 `echo hello_jarvis` 成功；touchfish 特别版仅构建验证。
2. **多点智能 mock 中枢已部署（2026-12-27）**：`/hub/v1/*` 反代到 `127.0.0.1:8081`（systemd `ocean-hub`，代码 `/www/wwwroot/ocean/hub_mock.py`）；6 设备 + 4 场景，状态真实可变。
   `/hub/v1/assistant` 已接入 **Jarvis**（App 里「对全屋说一句话」= 直接跟 Jarvis 说话，能控家居/电脑/文件/搜索）；实测 0.1s。Jarvis 也有 `smart_home_devices / smart_home_control / smart_home_scene` 工具与家居快路径。
   仍为 mock：接真实家庭中枢时只换 base URL/token。
3. **Google OAuth 起始端点**从本机测超时（GitHub 正常）；需要网络可达性验证。
4. **TouchFish Auth client_id 未填**：两个 App 各自要填一次。
5. 警告：Gradle 里 `buildDir` 弃用；`UpdateChecker.minBuild` 未使用（可清理）。
6. 服务器上旧 APK 未清理（26.0.6.56~…，各约 11 MB）。
7. 工具调用全部开放；如某次模型选错工具，可切「聊天」模式（无工具）或「完全权限/询问」控制确认；shell/脚本/self_patch 始终需要确认。
8. Lolita 仍用 `supportsTools=false`（只聊天）。

---

## 11. 近期版本（26.0.6.60 → 26.0.6.82）

| 版本 | 内容 |
|---|---|
| 60 | 设置页重排（登录置顶、全部图标） |
| 61 | LTS 标记 `lts-26.0.6.61`，LTS.md |
| 62 | 多点智能 tab + 控制面板骨架（毛玻璃） |
| 63 | 多点智能按规范 v1.0 完整实现（设备/场景/assistant/pair） |
| 64 | `/api/models` 同步 + Cadence Homer 手机端 |
| 65 | Homer 配置校验修复（customPath） |
| 66 | Homer 配置自愈 + 报错带实际字段 |
| 67 | 手机端最小请求体（去 max_tokens/temperature） |
| 69 | 支持顶层 `{"delta":...}` 流式帧（核心 bug） |
| 70 | 乱码自愈（UTF-8 双重编码） |
| 71 | Homer 改非流式（后于 73 恢复流式） |
| 72 | 手机端 1024 上下文裁剪 |
| 73 | 关 gzip（Accept-Encoding: identity）+ 手机端恢复流式 |
| 74 | Ocean 云端默认开工具调用（空回复自动去 tools 重试） |
| 75 | 删除内置 Candy 官方模型；新增 touchfish AI flavor |
| 76 | touchfish 新图标、设置页自绘矢量图标、双版本归档 |
| 77 | 新玻璃登录页 + 毛玻璃/高斯模糊 + TouchFish Auth |
| 78 | 修自动更新：启动时真正检查、双版本各读清单 |
| 79 | 两个版本都支持 TouchFish/GitHub/Google 一键登录 |
| 80 | 构建自动同步 dist/latest；老路径恢复 |
| 81 | 全局毛玻璃/高斯模糊；设置页去重 |
| 82 | 非开放时段显示「下次开放」时间 |
| 83 | **默认官方模型改为 Cadence 2.8 Green（ocean-cadence-2.8）；全部工具调用（40+ 工具，含 shell/脚本/设备操作）；修复只返回 tool_calls 时被误去工具重试的 bug；模型名友好显示；旧模型自动迁移到 2.8** |
| 84 | **修复长对话上下文溢出：80B 48K；App 自动按 token 裁剪历史；服务端安全裁剪 + 真实错误提示；默认 2.8 与全部工具保持** |
| 85 | **上下文目标 241K（241664）；待 80B 以 `-c 241664` 启动生效；当前 48K 下 App 不再主动裁剪** |

---

## 12. 敏感信息（仅本机使用，别提交到仓库）

```
服务器   root@189.24.78.12    SSH 密码：<见桌面完整版，不要提交>
后台     config.json → admin_password: <见服务器 config.json>
root 账号：见桌面完整版
```

> 完整敏感信息见桌面《AI浏览器-转接文档.md》（未提交到仓库）。

---

## 13. 参考文档（桌面）

```
C:\Users\Administrator\Desktop\多点智能-开发对接文档.md   （最新，含 OIDC 之外的设备规范）
C:\Users\Administrator\Desktop\多点智能-接口规范.md
C:\Users\Administrator\Desktop\多点智能-参数清单.md
C:\Users\Administrator\Desktop\流式输出对接要点.md
C:\Users\Administrator\Desktop\Homer-排查回复.md
C:\Users\Administrator\Desktop\Homer-排查清单.md
```

命令行：# Ocean CLI
`E:\ocean ai\cli\ocean.py`（v1.1.1，零依赖），桌面副本 `C:\Users\Administrator\Desktop\Ocean-CLI\`。


## 附：Jarvis 语音（2026-12-27）
- 本地语音默认只开 Realtek 物理麦；说完静音 **0.9s 自动停**并执行（PTT 1.0s 自动停）；长句上限 12s。
- 唤醒识别期间的语音会保留（不会因提示音/清队列丢掉）；ASR 指令 beam=5 + hotwords + 同音纠错；唤醒/一句直达 beam=1 提速。
- TTS 逐设备取消静音（Realtek 95% + UU 100%）；实测扬声器出声（Realtek 麦回环 RMS≈413）。
- 多点智能 `/hub/v1/assistant` 已接 Jarvis；家居指令快路径 0.1s。
- 详细：桌面《Jarvis-多点智能-语音TTS-修复.md》。

### Jarvis 语音交互（17:30 更新）
- TTS 每次最多约 40 字/2 句，多行列表只念第一行+「详情看屏幕」；提示词要求 1–2 句 ≤60 字。
- 朗读中：点一下球 / 按 Esc / 空格 / 按住球 / 开始打字 → 立即停嘴（~80ms）；`/local/stop_say`。
- 打断提问：点一下后自动打开输入框；按住球直接说新问题；打字发送即停；语音人声打断（阈值检测）；说「停/别说了」只停嘴。
- TTS 改为 Windows SAPI 直接合成（修 pyttsx3 第二次卡死）。
- 详见桌面《Jarvis-多点智能-语音TTS-修复.md》第七节。

---

## 附：云端电脑（26.0.6.86，2026-12-31）
- 手机开始页**左上角云朵按钮「云端」**（`btnStartCloud`）→ `CloudPcActivity`；工具页新增「云端电脑」卡片；抽屉也有入口。
- 通过 `http://189.24.78.12` 中继连**家里的电脑**（PC 端 = `desktop/` Free net 工作台；开始页左上角「☁ 云端」/ 插件页云端区块启动，显示 6 位配对码）。
- 中继接口 `/api/cloud/*`（`cloud_api.py`）；电脑端连接器 `desktop/cloud_link.py`；支持：列目录/读/写/跑 PowerShell/打开应用/打开网址/截屏（图片回传）/系统信息 + 自然语言 Agent。
- 实测：配对在线、列文件 0.3s、写文件/读回、命令、截屏、自然语言写文件 11.6s 成功；手机 26.0.6.86 已装（测试时锁屏，UI 待解锁自测）。
- 详细：桌面《Ocean 项目/云端电脑-方案与进展.md》。

---

## 附：电脑端反重力桌面 App 2.0.0（2026-12-31）
- 电脑端改为**原生桌面 App**（`desktop/app.py`，pywebview 无边框窗口；桌面 `Free net 电脑端.bat` 启动），不再是网页工作台/浏览器。
- 全新**反重力 UI**：深空极光、上浮星尘、悬浮粒子球、玻璃卡片；页面：对话 / 能力（插件·安装软件）/ 手机 / 设置。
- **虚拟公司已删除**：`core/company.py`、`data/company.json`、`workspace/company/`、`/api/company*`；旧 `web/index.html|app.js|style.css` 已删。
- **本地 AI**：`local_agent.py`（FreeAI qwen3.8-max:free，可设置里换接口/模型/Key）；文件/命令/开应用/截屏本机真实执行；截图 `data/app_shots` + `/api/app/shot/*`。
- 手机连接保留：PC 端「手机」胶囊/手机页显示配对码；打开 App 自动连中继，关闭自动停；手机 26.0.6.86「云端电脑」不变。
- 实测：本地看桌面 0.0s、截屏 0.2s、AI 写文件 10.0s；手机→中继→PC 系统信息 10.9s；`/api/company` 404。
- 详细：桌面《Ocean 项目/FreeNet-反重力桌面App.md》《Ocean 项目/FreeNet截图/》。

### 反重力 App 窗口修复（23:55）
- 窗口改 1180×760 @(36,36)（DPI 后约 1457×903，完整在 1080p 内）；`easy_drag=True` 原生拖拽；自定义「—/✕」可用；关闭 → 停服务 + 手机约 25–30s 后离线；重开自动恢复。
- 实测拖拽 (45,45)→(156,143)、最小化、关闭/重开全链路通过。

---

## 附：Ocean 简约版 + 云端/本地模式 + 多模态（2026-12-31 深夜 / App 26.0.6.87）
- **电脑端 2.1.0**：改 Ocean 品牌 + 更简约深海 UI（保留悬浮球/轨道/星尘/视差/玻璃动效）；启动器 `Ocean 电脑端.bat`；虚拟公司保持删除。
- **手机 26.0.6.87**：模式选择新增「云端 / 本地」；选云端后主页面直接经中继让家里电脑干活；**删除左上角云朵图标**；顶部新增**半透明电脑状态条**（进入显示、滑动自动隐去、回顶/切云端再出现）；Ocean 云端页改深海简约圆角；快捷「看屏幕」；云端对话带最近 8 条上下文。
- **多模态**：视觉模型 FreeAI `qwen/qwen3-vl-plus:free`；`look_screen`（截图→读屏幕文字/界面/报错）、`look_image`（看电脑图片）；云端 Agent + PC 本地 AI 均支持；快捷「看屏幕」。
- 实测：云端看屏幕 19.6s、看图片 36.2s、截屏 1.0s、历史追问 6.9s；本地看屏幕 11.6s、看图片 24.6s。手机测试时锁屏（PIN），UI 点按未验证；APK 已装 26.0.6.87。
- 详细：桌面《Ocean 项目/Ocean-简约版-云端模式-多模态.md》《Ocean 项目/Ocean截图/》。

---

## 附：云端默认 · 权限审批 · 跨端同步 · 多命令修复（2027-01-01）
- 版本：电脑端 Ocean **2.2.0**；手机 **26.0.6.88 / 26000689**（双版本 APK 已构建/上传/装机）。
- 手机每次进入 App 默认云端模式（onCreate + onStop→onStart 重置）；仍可在模式里切本地。
- 云端逐动作权限审批：中继 approvals；手机 App 内弹窗 + `CloudNotifyService` 高优先级通知；允许/拒绝实测（1.5s / 0.9s）。
- 电脑↔手机共享线程同步：`thread` 表 + `/api/cloud/thread` + `/api/cloud/pc/thread`；PC `/api/app/thread`；PC/手机 UI 每 3s 拉取；消息带「已执行 N 个动作（工具）· 模型 · 耗时」进度；实测 6 条两端一致。
- 修复连续多命令只执行第一条：手机 `ChatController.sendCloud` 加 `cloudQueue`；电脑 JS 加 `S.queue`；结束后自动逐条执行。
- 待验收：手机锁屏（PIN）→ UI 点按（模式/状态条/审批弹窗/通知/排队）未真机验证；APK 已装 26.0.6.88。
- Cadence 3.0 发布筹备：桌面《Ocean 项目/Cadence3.0发布筹备/》（8 份文档）；见下方/总案；需用户拍板 D1–D5。
- 详细：桌面《Ocean 项目/Ocean-云端默认-审批-同步-多命令修复.md》。

---

## Cadence 3.0 Thinking（2027-01-01 发布）
- 模型 ID：`ocean-cadence-3.0-thinking`（`ocean-cadence-2.8` 保留兼容）；**底座仍是 Cadence 2.8、无新权重**。
- 3.0 Thinking：编码走思考式 Coding Agent（Coder-Plus + Qwen3.7/Qwen3.8 候选 + 双自测 + 可信失败修复 + 重试/并发上限）；一般对话走 Qwen3.7-Max 思考式回答；带 tools 仍走本地 80B 通道。
- App 26.0.6.89：默认模型改 3.0 Thinking（首次启动迁移旧 2.8/2.7/2.6/Lolita）；其余承接 26.0.6.88（默认云端模式、审批弹窗/通知、消息同步、排队、看屏幕）。
- 网站/模型列表：`index.html`、`/api/models`、`/v1/models` 均为 3.0 Thinking；APK 26.0.6.89 已上传；版本清单已更新。
- Coding 验证：旧 47/50；实验 A（coder 优先）45/50 退步；实验 B（hybrid）目标 7 题 5/7；全量低并发结果见《Cadence3.0发布筹备/Cadence3.0-Thinking-发布记录.md》（只报真实结果）。
- 风险/回滚：旧流水线备份 `cadence28_v28_backup.py/json`；App 上一版 26.0.6.88；`/v1` 普通账号周六 00:00 开放（API Key/root 今天可用）。

---

## Ocean Glass 3.0（26.0.7.0，2027-01-01）
- UI：全 App 深色 Ocean 液态玻璃 + 动态极光（AuroraBackdropView）+ 能量球 + 浮动 Dock + 弹簧按压/入场/转场；主界面、工具、设置、对话、抽屉、登录、云端、多点智能已重排；其余页继承全局主题/组件/转场。
- Blue：`ocean-cadence-3.0-thinking-fast` 闲聊接 **Qwen3.8-Flash-Next**（3.6–5.1s），手机隧道 8082 兜底；编程走 3.0 Thinking 快通道（13.4s 实测）。
- 长思考：`ReasoningPref` 默认深度；3.0/Blue/云端/PC/App 角色卡加长思考激励；编码 reward 选优；云端/PC 最多 6 步并显示「长思考奖励 +N」；云端 `_brain` 修复为 Qwen3.8-Flash-Next/27B。
- 产物：App 26.0.7.0（P50 Pro 已装；双 APK 已上传）；截图 `Ocean 项目/UI重构-26.0.7.0/`；记录 `Ocean 项目/Ocean Glass-UI重构与长思考激励-记录.md`。

---

## Ocean Glass 3.0.1（26.0.7.1，2027-01-02）
- 主页：移除蓝色能量球（OceanOrbView 已删）；快捷提问接云端（看看屏幕/截个屏/桌面文件/打开微信），本地模式仍为写代码/整理桌面/长思考。
- 云端合并进主页面：`openCloudPc()` 改为回主页面开云端模式，仅配对/管理用 `openCloudPcPairing()` 进原 CloudPcActivity；云端截图 `images` 直接在聊天气泡内展示（CloudImageLoader，内存缓存 + 点击全屏）；`cloud_api` 线程 meta 带 `imgs=`，`syncThreadEntries` 解析后带图并入主页面；多轮/多命令排队沿用 `cloudQueue`。
- 修复回答框上下跳动：ChatAdapter 只对新 key 做一次入场动画，流式/重绑定不再重置 translationY；`dropThinking` / 空气泡改为 `notifyItemRemoved` 局部刷新；`scrollToBottom` 改瞬时；`onItemRemoved` 观察者补齐。
- 视觉：推理分段控件深色对比度修正（「深度」可见）；云端思考文案改「正在连家里的电脑 / 仍在处理（权限确认/截图）」，不再误报直连问题。
- 构建 26.0.7.1（26000701）；P50 Pro 已装；双 APK 已上传；`version.json`/`touchfish.json` 已更新。
- 已知：FreeAI 视觉模型今晚大面积 500（`qwen/qwen3-vl-plus:free` 不可用），「看看屏幕」的视觉描述会走“截图已返回/稍后再试”，视觉额度恢复后自动恢复；截图本身仍会显示在主页面。

---

## JoyAI 实时交互 + 电脑操作（26.0.8.0，2027-01-02）
- `joyai_client.py` + `api.py` `/api/joyai/{status,config,reset,frame}`：JD Cloud JoyRouter（JoyAI-VL-Interaction）客户端；session；speak/silence/delegate 解析；delegate → cloud Agent；Key 存 `joyai_secrets.json`（App 内配置）；视觉兜底 `cloud_api._vision → JoyAI`。
- App `JoyAiActivity`：截屏（无障碍）/选图、主动说话/保持沉默/委托电脑、自动监听、交互记录卡、审批弹窗、Key 配置、会话复位；入口工具/抽屉。
- 电脑：`desktop/pc_input.py` + `cloud_link.py` 注册 `pc_state/mouse_move/mouse_click/mouse_drag/mouse_scroll/key_type/key_press/wait`；云端 Agent 6→10 步 + 电脑操作工作流；每动作手机审批（pc_state/wait 免）；失败重试一次；返回前台窗口与画面变化。
- 验证：本机 Notepad 点击/中文输入/Enter；云端 `mouse_move(500,520)` 审批后成功；JoyAiActivity 内审批弹窗允许后截图成功；JoyAI mock 验证 speak/silence/delegate/reset；**mock 已移除**，生产等 Key。
- 待办：用户提供 `sk-` Key、SkyDive 链接/截图、手机开启无障碍；详见 `Ocean 项目/JoyAI实时交互-与电脑操作-记录.md`。
