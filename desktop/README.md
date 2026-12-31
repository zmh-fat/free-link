# Free net · 反重力工作台（电脑端桌面 App）

住在这台电脑里的 AI Agent。**原生桌面窗口（不是浏览器标签页，也不是网页工作台）**，深空 / 极光 / 悬浮玻璃的「反重力」界面；看文件、写文件、跑 PowerShell、开应用、截屏都在本机真实执行。

> 版本：**2.0.0**（2026-12-31 反重力重做；虚拟公司已移除）

## 启动
- 双击桌面 **`Free net 电脑端.bat`**（或本目录 `启动Free net电脑端.bat` / `python app.py`）。
- 会拉起本机服务（`127.0.0.1:8788`）并打开无边框桌面窗口；关闭窗口时关闭本机服务与手机连接。
- 首次使用不需要登录，也不需要云端；本地 AI 默认用 FreeAI（`qwen/qwen3.8-max:free`），可在「设置」里换成自己的 OpenAI 兼容接口 / 本地模型。

## 界面
- **对话**：悬浮球首页；直接说「看看桌面有什么文件」「截个屏」「在桌面写个文件…」「打开记事本」「跑个命令…」。AI 调用工具在本机执行，截图直接显示在对话里。
- **能力**：已安装插件（MCP）与插件市场（安装软件）；在手机上连这台电脑的入口卡片在「已安装 / 插件市场」上方。
- **手机**：`手机连接` —— 手机 App「云端电脑」通过 `http://189.24.78.12` 中继连这台电脑，显示 6 位配对码，可启动/停止/刷新；不需要公网 IP 或端口映射。
- **设置**：本地 AI 接口 / 模型 / Key、允许执行命令开关、工作区、版本信息。
- 虚拟公司（多智能体）已彻底移除：UI、`core/company.py`、`data/company.json`、`workspace/company/`、相关接口都没了。

## 本地 AI（不依赖云端）
- `local_agent.py`：FreeAI / OpenAI 兼容接口 → 工具 JSON → `cloud_link.EXECUTORS` 执行；快路径（截屏/列桌面/打开应用）+ Agent 多步工具。
- 配置保存在 `data/local_ai.json`（含 API Key，已 gitignore）；设置页可改。
- 工具：`list_files` / `read_file` / `write_file` / `run_command` / `open_app` / `open_url` / `screenshot` / `system_info`。

## 手机连接（保留）
- 连接器：`cloud_link.py`（长轮询出站连 VPS，不需要入站端口）；配对密钥在 `data/cloud.json`（已 gitignore）。
- 中继：`/www/wwwroot/ocean/cloud_api.py`（`/api/cloud/*`）；手机端 App 26.0.6.86+ 的「云端电脑」。
- 打开 App 会自动恢复手机连接；关闭 App 会停掉，手机显示离线。
- 文件范围：用户目录 + E 盘；PowerShell 黑名单（格式化/关机/改系统等）；命令执行可在设置里关闭。

## 后端接口（本机 127.0.0.1:8788）
| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/api/app/chat` | 本地 AI 对话 + 工具执行（返回 reply/cards/steps） |
| GET/POST | `/api/app/config` | 本地 AI 设置（Key 只回显掩码） |
| GET | `/api/app/shot/<file>` | 本机截屏图片 |
| GET | `/api/plugins`、`/api/market` | 已装插件 / 插件市场 |
| POST | `/api/plugins`、`/toggle`、`/delete` | 安装 / 停用启用 / 卸载 |
| GET | `/api/cloud/status`、POST `/start` `/stop` `/refresh_code` | 手机连接状态与控制 |
| GET | `/api/status` | 健康检查 |

## 目录
```
desktop/
├─ app.py            # 桌面 App 入口（pywebview 无边框窗口 + 拖拽/最小化/关闭）
├─ server.py         # 本机服务（静态 UI + API + 插件 + 手机连接）
├─ local_agent.py    # 本地 AI Agent（FreeAI → 工具 → 本机执行）
├─ cloud_link.py     # 手机中继连接器 + 执行器
├─ core/             # 配置 / 插件(MCP) / LLM 适配 / 工具
├─ web/              # app_ui.html / app_ui.css / app_ui.js（反重力 UI）
└─ data/             # 配置、插件、截图缓存、local_ai.json / cloud.json（后两个 gitignore）
```
旧的网页工作台（`index.html/app.js/style.css`）和虚拟公司已删除；需要时从 git 历史（提交 `e2b421c` 及以前）找回。
