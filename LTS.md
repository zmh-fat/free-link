# LTS 标记：26.0.6.61

> 这个版本被定为 **LTS（长期支持）**，同时作为**回档标记点**。
> 以后任何一次改动出问题，都可以一条命令回到这里。

## 为什么是 LTS

选定时的状态：

| 项 | 值 |
|---|---|
| versionName | `26.0.6.61` |
| versionCode | `26000662` |
| 构建提交 | 见 `git rev-parse lts-26.0.6.61` |
| 安装包 SHA256 | 见下方「校验」 |

选它做 LTS 的原因：

- Ocean 双模型（Lolita / Cadence）接入稳定，登录与名额制跑通
- 「有内容不显示」「工具定义导致空响应」两个致命 bug 已修
- 设置页重排完成（登录置顶、全部分组带图标）
- 自动更新链路改为自家服务器静态清单，不再受服务端改代码影响
- 命令行 `ocean-cli 1.1.1` 同期稳定（登录/问答/生图均验证过）

## 回档怎么做

### 只回代码（保留服务器与数据）

```bash
cd D:/Documents/deepseek-harness/default-workspace/AIBrowser
git checkout lts-26.0.6.61        # 或者：git reset --hard lts-26.0.6.61
```

### 回滚服务器上的安装包

```bash
# 服务器上已有的这个版本
/download/ocean-android-26.0.6.61.apk

# 把 version.json 的 latest / build 改回这一版即可
{
  "latest": "26.0.6.61",
  "build": 26000662,
  "url": "http://189.24.78.12/download/ocean-android-26.0.6.61.apk"
}
```

改完不用重启服务（接口每次读文件）。

### 只回某个文件

```bash
git checkout lts-26.0.6.61 -- app/src/main/java/com/aibrowser/app/ui/MainActivity.kt
```

### 在 LTS 基础上打补丁

```bash
git checkout -b hotfix/xxx lts-26.0.6.61
# 改完构建、验证、合并回 master
```

## 校验

```bash
# APK 是否与标记点一致
sha256sum ocean-android-26.0.6.61.apk
```

本机记录（构建时填入）：

```
SHA256  6b29a17e58424e1fe0918b69d62648fcc27fc405fa462bba40542d96fa1474dc
```

## 规矩

1. **不要在 LTS 提交上直接改**，要么开分支，要么另起提交
2. 每次发新版前，先确认 `versionCode` 比上一版大，否则装不上
3. 回档后记得同步服务器上的 `version.json`，否则用户会一直收到「有新版」提示
4. LTS 不等于「不再更新」，只是这个点永远不会消失，随时可回
