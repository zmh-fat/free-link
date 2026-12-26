# 批量编译历史版本并发布到 GitHub Releases
#
# 用法（在仓库根目录）：
#   .\tools\build-all-versions.ps1                  # 全部版本，编译 + 发布
#   .\tools\build-all-versions.ps1 -Max 3           # 只处理最近 3 个版本
#   .\tools\build-all-versions.ps1 -NoUpload        # 只编译，不发布
#   .\tools\build-all-versions.ps1 -Only v26.0.6.19 # 单个版本
#
# 原理：
#   每个 tag 检出到独立的 worktree 编译，避免污染当前工作区；
#   产物拷到 build-versions\out\<版本>.apk；
#   然后用 GitHub API 建 Release 并上传 APK（不写进 git，否则仓库会爆）。

param(
    [int]$Max = 0,
    [string]$Only = "",
    [switch]$NoUpload,
    [switch]$Force
)

$ErrorActionPreference = 'Continue'

# ---------------------------------------------------------------- 路径与环境
$RepoRoot = Split-Path -Parent $PSScriptRoot
$WorkRoot = Join-Path (Split-Path -Parent $RepoRoot) 'build-versions'
$OutDir   = Join-Path $WorkRoot 'out'
$LogFile  = Join-Path $WorkRoot 'build-log.txt'

New-Item -ItemType Directory -Force -Path $WorkRoot, $OutDir | Out-Null

$env:JAVA_HOME    = 'D:\jdk'
$env:ANDROID_HOME = 'C:\Users\Administrator\AppData\Local\Android\Sdk'

function Log([string]$msg) {
    $line = "[{0}] {1}" -f (Get-Date -Format 'HH:mm:ss'), $msg
    Write-Host $line
    Add-Content -Path $LogFile -Value $line -Encoding UTF8
}

# ---------------------------------------------------------------- GitHub 信息
$remoteUrl = (git -C $RepoRoot remote get-url origin 2>$null)
$token = ""
if ($remoteUrl -match '^https://[^:]+:([^@]+)@') { $token = $Matches[1] }
$slug = if ($remoteUrl -match 'github\.com/([^/]+)/([^/.]+)') { "$($Matches[1])/$($Matches[2])" } else { "" }

$headers = @{
    Authorization = "Bearer $token"
    'User-Agent'  = 'free-link-release'
    Accept        = 'application/vnd.github+json'
}

# ---------------------------------------------------------------- 工具函数
function Ensure-Release([string]$tag, [string]$name, [string]$notes) {
    $api = "https://api.github.com/repos/$slug/releases"
    # 已存在就返回
    try {
        $existing = Invoke-RestMethod -Uri "$api/tags/$tag" -Headers $headers -Method Get
        if ($existing.id) { return $existing }
    } catch { }

    $payload = @{
        tag_name   = $tag
        name       = $name
        body       = $notes
        draft      = $false
        prerelease = $false
    } | ConvertTo-Json -Depth 3
    try {
        return Invoke-RestMethod -Uri $api -Headers $headers -Method Post `
            -Body ([Text.Encoding]::UTF8.GetBytes($payload)) `
            -ContentType 'application/json; charset=utf-8'
    } catch {
        Log "    建 Release 失败: $($_.Exception.Message)"
        return $null
    }
}

function Upload-Asset($release, [string]$apkPath, [string]$assetName) {
    if (-not $release) { return $false }
    $asset = (Split-Path $apkPath -Leaf)
    $url = "https://uploads.github.com/repos/$slug/releases/$($release.id)/assets?name=$assetName"
    try {
        Invoke-RestMethod -Uri $url -Headers $headers -Method Post `
            -InFile $apkPath -ContentType 'application/vnd.android.package-archive' | Out-Null
        return $true
    } catch {
        Log "    上传 $asset 失败: $($_.Exception.Message)"
        return $false
    }
}

# ---------------------------------------------------------------- 版本清单
$tags = git -C $RepoRoot tag -l 'v26.*' |
    Sort-Object { [version](($_ -replace '^v','') -replace '^(\d+\.\d+\.\d+)\.(\d+)$','$1.$2') }

if ($Only) { $tags = $tags | Where-Object { $_ -eq $Only } }
if ($Max -gt 0) { $tags = $tags | Select-Object -Last $Max }

Log "共 $($tags.Count) 个版本待处理；输出目录 $OutDir"

$ok = 0; $fail = 0; $skip = 0
$failed = @()

foreach ($tag in $tags) {
    $ver = $tag -replace '^v', ''
    $apk = Join-Path $OutDir "free-net-$ver.apk"
    if ((Test-Path $apk) -and -not $Force) {
        Log "[$tag] 已有 APK，跳过编译"
        $skip++
    }
    else {
        $wt = Join-Path $WorkRoot "wt-$ver"
        if (Test-Path $wt) { git -C $RepoRoot worktree remove --force $wt 2>$null | Out-Null }
        Log "[$tag] 检出 worktree…"
        git -C $RepoRoot worktree add --force --detach $wt $tag 2>&1 | Out-Null

        # 老提交里没有 local.properties（被忽略），必须补上，否则找不到 SDK
        Copy-Item (Join-Path $RepoRoot 'local.properties') (Join-Path $wt 'local.properties') -Force
        # 签名文件同样被 gitignore，缺了会卡在 validateSigningRelease
        $ks = Join-Path $RepoRoot 'app\shared.keystore'
        if (Test-Path $ks) {
            New-Item -ItemType Directory -Force -Path (Join-Path $wt 'app') | Out-Null
            Copy-Item $ks (Join-Path $wt 'app\shared.keystore') -Force
        }

        Log "[$tag] 编译中…"
        $buildLog = Join-Path $WorkRoot "build-$ver.log"
        Push-Location $wt
        & "$wt\gradlew.bat" assembleStandardRelease --console=plain *> $buildLog
        $code = $LASTEXITCODE
        Pop-Location

        if ($code -eq 0 -and (Test-Path (Join-Path $wt 'app\build\outputs\apk\standard\release\app-standard-release.apk'))) {
            Copy-Item (Join-Path $wt 'app\build\outputs\apk\standard\release\app-standard-release.apk') $apk -Force
            Log "[$tag] 编译成功 -> $apk"
            $ok++
        }
        else {
            Log "[$tag] ❌ 编译失败（退出码 $code），详见 build-$ver.log"
            $fail++
            $failed += $tag
        }
        git -C $RepoRoot worktree remove --force $wt 2>$null | Out-Null
    }

    # ---------------- 发布
    if (-not $NoUpload -and (Test-Path $apk)) {
        $notes = (git -C $RepoRoot log -1 --pretty=%B $tag 2>$null) -join "`n"
        if ([string]::IsNullOrWhiteSpace($notes)) { $notes = "版本 $ver" }
        $rel = Ensure-Release $tag "Free net $ver" $notes
        if ($rel) {
            $done = Upload-Asset $rel $apk "free-net-$ver.apk"
            if ($done) { Log "[$tag] 已发布到 Releases" }
        }
    }
}

Log "===== 完成：成功 $ok，失败 $fail，跳过 $skip ====="
if ($failed.Count -gt 0) { Log ("失败版本: " + ($failed -join ', ')) }
