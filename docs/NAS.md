# 云空间（NAS）部署说明

> 这台设备是**高通 MSM8916 的 4G 随身路由板**，跑 Debian 12。
> 由于硬件限制（后述），它不能独立接入局域网，只能**通过 USB 挂在电脑上**用。

---

## 一、硬件实测结论（决定方案的部分）

| 项目 | 实测结果 | 影响 |
|---|---|---|
| WiFi 芯片 | `wcn36xx: hal_start response failed err=-5` / `Failed to start chip` | **起不来**，无法连 WiFi |
| 有线网口 | 0 个（没有 eth0） | 无法插网线 |
| USB 主机口 | 没有（`/sys/bus/usb/devices` 为空） | 插不了硬盘/U盘/网卡 |
| SD 卡槽 | 没有（只有 mmcblk0） | 无法扩存储 |
| 存储 | 3.2 GB eMMC，可用 ≈ 620 MB | 只能当"小仓库" |
| USB 网卡 | gadget 是 **CDC-ECM**（`Class_02&SubClass_06`），而 **Windows 不支持 ECM** | 这条网卡在 Windows 上永远驱动不起来 |
| 4G 模块 | `mmcli -L` → No modems | 没有 4G 上网 |

试过但无效：重载 `wcn36xx` 驱动、重启 WCNSS 协处理器（`remoteproc0` stop/start）、确认固件完整（`wcnss.b06` 主体 2.8 MB 在）。
**结论：这台机器无法独立入网，也无法外接存储。**

---

## 二、实际采用的架构

```
手机 App（云空间）
      │  WiFi
      ▼
电脑 192.168.1.92:18000          ← netsh 端口代理
      │
      ▼
127.0.0.1:8000                   ← adb forward
      │  USB
      ▼
NAS 设备 192.168.1.100:8000      ← /nas/simple_server.py
```

**依赖**：电脑开着、NAS 设备插在电脑上、adb 连得上。

---

## 三、设备上部署了什么

### 文件服务：`/nas/simple_server.py`

纯 Python 标准库实现（不需要联网装任何东西），由 `nas.service` 开机自启。

| 接口 | 说明 |
|---|---|
| `GET /api/status` | 服务与容量状态（主机名、IP、总/已用/可用、文件数、运行时长） |
| `GET /api/list?path=/dir` | 列目录 |
| `GET /api/download?path=/dir/a.txt` | 下载 |
| `POST /api/upload?path=/dir&name=a.txt` | 上传（请求体即文件内容，支持流式） |
| `POST /api/mkdir?path=/dir/new` | 新建目录 |
| `POST /api/delete?path=/dir/a.txt` | 删除（目录只删空的） |
| `GET /` | 浏览器直接打开的文件列表页 |

所有路径都限制在 `/nas` 内，`../` 穿越会被拒绝（403）。

### 目录结构

```
/nas
├── backups/     # 备份
├── documents/   # 文档
├── media/       # 媒体
└── public/      # 公共
```

---

## 四、电脑重启 / 设备重插后怎么恢复

**跑一次这个脚本就行**（它会自动检查设备、启动服务、重建转发和端口代理、并自检）：

```powershell
powershell -ExecutionPolicy Bypass -File AIBrowser\tools\start_nas_bridge.ps1
```

正常输出：

```
[OK] 找到 NAS 设备 0123456789
[OK] nas.service 运行中
[OK] adb 转发 tcp:8000 已建立
[OK] 端口代理 0.0.0.0:18000 -> 127.0.0.1:8000 已配置
[OK] 云空间已就绪：http://192.168.1.92:18000
```

> `adb forward` 和 `netsh portproxy` **都不会自动持久化**，重启电脑后必须重跑。
> 想开机自动执行：把脚本的快捷方式放进「启动」文件夹（`shell:startup`）。

---

## 五、App 里怎么用

`⋮` → **云空间（NAS）**

- 状态卡：在线/离线、主机名与 IP、容量条、已用/总共/可用、文件数、运行时长、版本
- 文件列表：点文件夹进入，点文件下载到缓存并唤起系统"打开方式"
- **长按文件/文件夹 = 删除**（会二次确认）
- 底部：**上传文件**（系统文件选择器，流式上传）／**新建文件夹**
- 右上 `⋮` 或点状态卡：**修改 NAS 地址**（默认 `http://192.168.1.92:18000`）

---

## 六、已知限制

1. **必须挂在电脑上**——WiFi 坏、无网口、ECM 在 Windows 上驱动不了，没有别的入网方式。
2. **容量只有约 620 MB**——没有 USB 主机口和卡槽，无法扩存储。
3. **电脑不能关机 / 不能拔线**，否则 App 显示"离线"。
4. 电脑的局域网 IP 变了的话，要在 App 里改一次地址（或改 `start_nas_bridge.ps1` 里的端口映射并重跑）。
5. 想真正当 NAS 用（大容量、能独立入网、SMB 共享），建议换一台有网口或 WiFi 正常的设备——App 端不用改，改个地址就行。
