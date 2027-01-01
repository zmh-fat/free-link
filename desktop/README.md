# Ocean · 电脑端桌面 App

住在这台电脑里的 AI Agent。**原生桌面窗口**（不是浏览器标签页）、深海的「简约反重力」界面；看文件、写文件、跑 PowerShell、开应用、截屏、**看屏幕/看图片（多模态）** 都在本机真实执行。

> 当前：**Ocean 2.2.0**（2027-01-01：云端默认 / 权限审批 / 跨端消息同步 / 多命令排队）

## 启动
- 双击桌面 **`Ocean 电脑端.bat`**（或本目录 `启动Ocean电脑端.bat` / `python app.py`）。
- 自动拉起本机服务（`127.0.0.1:8788`）+ 无边框桌面窗口；关闭窗口时停服务、断手机连接；重开自动恢复。
- 本地 AI 默认 FreeAI：文本 `qwen/qwen3.8-max:free`，视觉 `qwen/qwen3-vl-plus:free`；可在「设置」里换接口/模型/Key。

## 界面（深海简约 + 悬浮动效）
- **对话**：悬浮珍珠球、星尘上浮、鼠标视差；快捷：桌面文件 / **看屏幕** / 截个屏 / 写个文件 / 打开记事本。
- **能力**：已安装插件、插件市场（安装软件）；「手机连接」卡片在两者上方。
- **手机**：手机 App「Ocean 云端」通过 `http://189.24.78.12` 中继连这台电脑；6 位配对码，启动/停止/刷新。
- **消息同步**：电脑本地对话与手机云端对话共用中继线程；双方互相同步消息与「已执行 N 个动作」进度（3 秒轮询）；电脑端启动自动拉最近 60 条。
- **云端权限审批**：手机云端模式下，电脑每次操作（看文件/命令/截屏/看屏幕/开应用等）先发审批到手机，手机弹窗/高优先级通知允许或拒绝后才执行。
- **设置**：本地 AI 接口/模型/Key、允许执行命令、工作区、版本。

## 能力
- 工具：`list_files` / `read_file` / `write_file` / `run_command` / `open_app` / `open_url` / `screenshot` / `read_image` / `system_info` / `look_screen` / `look_image`。
- 多模态：`look_screen`（截图 → 视觉模型读屏幕文字/报错/界面）、`look_image`（看电脑里的 png/jpg 等图片）；本地 AI 与手机云端 Agent 都支持。
- 安全：用户目录 + E 盘；PowerShell 黑名单（格式化/关机/改系统等）；命令执行可在设置里关闭。
- 虚拟公司（多智能体）已删除：`core/company.py`、`data/company.json`、`workspace/company/`、`/api/company*`、`/api/events`、旧网页工作台均已移除。

## 接口（127.0.0.1:8788）
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/app/chat` | 本地 AI 对话 + 工具（含 look_screen/look_image） |
| GET/POST | `/api/app/config` | 本地 AI 设置（Key 只回显掩码） |
| GET | `/api/app/shot/<file>` | 截屏/图片 |
| GET | `/api/plugins`、`/api/market` | 已装插件 / 市场 |
| POST | `/api/plugins`、`/toggle`、`/delete` | 安装 / 停用启用 / 卸载 |
| GET | `/api/cloud/status`，POST `/start` `/stop` `/refresh_code` | 手机连接 |
| GET | `/api/status` | 健康检查 |

## 目录
```
desktop/
├─ app.py            # 桌面 App 入口（pywebview 无边框窗口；原生拖拽/最小化/关闭）
├─ server.py         # 本机服务（UI + API + 插件 + 手机连接）
├─ local_agent.py    # 本地 AI Agent（文本 + 视觉 + 工具）
├─ cloud_link.py     # 手机中继连接器 + 执行器
├─ core/             # 配置 / 插件(MCP) / LLM 适配 / 工具
├─ web/              # app_ui.html / app_ui.css / app_ui.js（Ocean 简约 UI）
└─ data/             # 配置、插件、截图缓存、local_ai.json / cloud.json（后两个 gitignore）
```
