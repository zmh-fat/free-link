# 一键恢复「云空间」通路（电脑重启 / 设备重插后跑一次）
#
# 链路：手机 --WiFi--> 本机 192.168.1.92:18000 --端口代理--> 127.0.0.1:8000 --adb 转发--> NAS 设备:8000
#
# 用法：右键「使用 PowerShell 运行」，或在终端里执行 powershell -ExecutionPolicy Bypass -File start_nas_bridge.ps1

$ErrorActionPreference = 'Stop'
$adb = 'C:\Users\Administrator\AppData\Local\Android\Sdk\platform-tools\adb.exe'
$serial = '0123456789'     # NAS 设备（Debian 那台）的 adb 序列号
$lanPort = 18000           # 手机访问用的端口
$nasPort = 8000            # 设备上 simple_server.py 的端口

function Say($m) { Write-Host "[*] $m" -ForegroundColor Cyan }
function Ok($m)  { Write-Host "[OK] $m" -ForegroundColor Green }
function Bad($m) { Write-Host "[!!] $m" -ForegroundColor Red }

# 1) 找到设备
$devices = & $adb devices 2>&1 | Select-String -Pattern '^\S+\s+device' | ForEach-Object { ($_ -split '\s+')[0] }
if (-not $devices) { Bad '没有检测到任何 adb 设备，先把 NAS 那台插到电脑上'; exit 1 }
if ($devices -notcontains $serial) {
    Bad "没找到 NAS 设备（$serial）。当前设备：$($devices -join ', ')"
    exit 1
}
Ok "找到 NAS 设备 $serial"

# 2) 确保 NAS 服务在跑
$state = & $adb -s $serial shell systemctl is-active nas.service 2>&1
if ($state.Trim() -ne 'active') {
    Say 'nas.service 没在运行，启动它'
    & $adb -s $serial shell systemctl start nas.service 2>&1 | Out-Null
    Start-Sleep -Seconds 2
}
Ok 'nas.service 运行中'

# 3) adb 端口转发（本机 127.0.0.1:8000 -> 设备 8000）
& $adb -s $serial forward tcp:$nasPort tcp:$nasPort 2>&1 | Out-Null
Ok "adb 转发 tcp:$nasPort 已建立"

# 4) 端口代理（局域网 0.0.0.0:18000 -> 127.0.0.1:8000）
& netsh interface portproxy delete v4tov4 listenport=$lanPort listenaddress=0.0.0.0 2>&1 | Out-Null
& netsh interface portproxy add v4tov4 listenport=$lanPort listenaddress=0.0.0.0 connectport=$nasPort connectaddress=127.0.0.1 2>&1 | Out-Null
Ok "端口代理 0.0.0.0:$lanPort -> 127.0.0.1:$nasPort 已配置"

# 5) 防火墙
$rule = & netsh advfirewall firewall show rule name="FreeNet NAS" 2>&1
if (-not ($rule -join '').Contains('FreeNet NAS')) {
    & netsh advfirewall firewall add rule name="FreeNet NAS" dir=in action=allow protocol=TCP localport=$lanPort 2>&1 | Out-Null
    Ok '防火墙规则已添加'
}

# 6) 自检
$ip = (Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
       Where-Object { $_.InterfaceAlias -eq 'WLAN' } | Select-Object -First 1).IPAddress
try {
    $s = Invoke-RestMethod -Uri "http://$ip`:$lanPort/api/status" -TimeoutSec 8
    Ok "云空间已就绪：http://$ip`:$lanPort"
    Write-Host ("    服务：{0} v{1}   主机：{2}" -f $s.service, $s.version, $s.host)
    $gb = 1GB
    Write-Host ("    容量：已用 {0:N2} GB / 共 {1:N2} GB，可用 {2:N2} GB，{3} 个文件" -f `
        ($s.usedBytes / $gb), ($s.totalBytes / $gb), ($s.freeBytes / $gb), $s.fileCount)
    Write-Host ''
    Write-Host "在 App 里：⋮ → 云空间（NAS）" -ForegroundColor Yellow
} catch {
    Bad "自检失败：$($_.Exception.Message)"
    exit 1
}
