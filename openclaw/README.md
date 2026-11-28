# OpenClaw

本机常驻的**自主长任务 agent**：接一句任务，自己规划、连续调工具，一直干到完成。支持 cron 定时任务。

## 启动

```powershell
cd AIBrowser\openclaw
C:\Users\Administrator\.dsh\dsh-runtimes\dsh-primary-runtime\dependencies\python\python.exe openclaw.py
```

默认监听 `0.0.0.0:8790`，手机在同一局域网可直连。

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| GET | `/health` | 存活检查 |
| POST | `/task` | `{"prompt":"..."}` 跑一个长任务（同步返回结果） |
| GET | `/tasks` | 最近 50 个任务 |
| GET | `/task/<id>` | 单个任务详情（含每步） |
| POST | `/schedule` | `{"cron":"0 8 * * *","prompt":"..."}` |
| GET | `/schedule` | 定时任务列表 |
| DELETE | `/schedule/<id>` | 删除 |

## 能力

工具：`run_command` / `read_file` / `write_file` / `list_dir`，工作目录由 `workdir` 决定。

## 安全

- 默认只监听本机；改成 `0.0.0.0` 才能被手机访问
- `token` 非空时，请求必须带 `Authorization: Bearer <token>`
- 进程跑在你自己账号下，能执行 shell —— 别把这个端口暴露到公网