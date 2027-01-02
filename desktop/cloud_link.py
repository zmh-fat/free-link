# -*- coding: utf-8 -*-
"""Ocean 电脑端 · 手机连接器

电脑主动出站连中继（VPS），不需要公网 IP / 端口映射。
  · 首次启动向中继注册，拿到 6 位配对码；手机 App 输入配对码绑定。
  · 之后长轮询取指令：列目录 / 读文件 / 写文件 / 跑命令 / 开应用 / 开网址 / 截屏。
  · 结果（含截屏 base64）回传中继；中继上的 AI 负责理解自然语言。
"""
import base64
import json
import os
import platform
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
import traceback
import webbrowser

try:
    import requests
except Exception:  # pragma: no cover
    requests = None

from pc_input import INPUT_EXECUTORS

APP_DIR = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(APP_DIR, "data")
CFG_FILE = os.path.join(DATA_DIR, "cloud.json")
LOG_FILE = os.path.join(DATA_DIR, "cloud.log")
SHOT_CACHE = os.path.join(DATA_DIR, "cloud_shots")
HOME = os.path.expanduser("~")
DEFAULT_RELAY = "http://189.24.78.12"
DEFAULT_NAME = "家里的电脑"

ROOTS = [os.path.realpath(HOME)]
if os.path.isdir("E:\\"):
    ROOTS.append(os.path.realpath("E:\\"))

BLACKLIST = [
    r"\bformat\s+[a-z]:", r"\bdiskpart\b", r"\bbcdedit\b", r"\bshutdown\b",
    r"\brestart-computer\b", r"\bstop-computer\b", r"\bcipher\s+/w\b",
    r"\bvssadmin\s+delete\b", r"\breg\s+delete\s+hklm\b",
    r"\bremove-item\b.*\b(c:|d:|e:)\\\s*$", r"\bdel\s+/[fsq]+\s+[a-z]:\\",
    r"\brm\s+-rf\s+/(\s|$)", r"\b(wbadmin|wevtutil)\b", r"\bnet\s+user\b",
    r"\btakeown\b", r"\bicacls\b.*/reset\b",
]

APP_ALIASES = {
    "微信": ["wechat", "weixin"],
    "wechat": ["wechat"], "weixin": ["wechat"],
    "记事本": ["notepad.exe"], "notepad": ["notepad.exe"],
    "计算器": ["calc.exe"], "calc": ["calc.exe"],
    "edge": ["msedge.exe"], "浏览器": ["msedge.exe"],
    "chrome": ["chrome.exe"],
    "资源管理器": ["explorer.exe"], "explorer": ["explorer.exe"], "文件管理器": ["explorer.exe"],
    "终端": ["wt.exe", "powershell.exe"], "terminal": ["wt.exe", "powershell.exe"],
    "cmd": ["cmd.exe"], "命令提示符": ["cmd.exe"],
    "powershell": ["powershell.exe"],
    "任务管理器": ["taskmgr.exe"], "taskmgr": ["taskmgr.exe"],
    "设置": ["ms-settings:"], "settings": ["ms-settings:"],
    "word": ["winword.exe"], "excel": ["excel.exe"], "powerpoint": ["powerpnt.exe"],
    "wps": ["wps.exe"], "qq": ["QQ.exe"], "steam": ["steam.exe"],
    "vscode": ["code.cmd"], "code": ["code.cmd"],
    "音乐": ["cloudmusic.exe"], "bilibili": ["bilibili.exe"],
}


def log(msg):
    line = "[%s] %s" % (time.strftime("%Y-%m-%d %H:%M:%S"), msg)
    try:
        os.makedirs(DATA_DIR, exist_ok=True)
        with open(LOG_FILE, "a", encoding="utf-8") as f:
            f.write(line + "\n")
    except Exception:
        pass
    print("[cloud] " + msg, flush=True)


def _resolve(path, prefer_home=True):
    p = str(path or "").strip()
    low = p.lower()
    if p in ("", ".", "home", "~"):
        p = HOME
    elif low in ("desktop", "桌面"):
        p = os.path.join(HOME, "Desktop")
    elif low in ("documents", "文档"):
        p = os.path.join(HOME, "Documents")
    elif low in ("downloads", "下载"):
        p = os.path.join(HOME, "Downloads")
    elif not os.path.isabs(p):
        p = os.path.join(HOME, p)
    real = os.path.realpath(p)
    if not any(real == r or real.startswith(r + os.sep) for r in ROOTS):
        raise PermissionError("只能访问用户目录和 E 盘（%s 不在范围内）" % p)
    return real


def _human(n):
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return ("%d %s" % (n, unit)) if unit == "B" else ("%.1f %s" % (n, unit))
        n /= 1024.0


# ------------------------------------------------------------------ 执行器
def ex_list_files(args):
    target = _resolve(args.get("path") or "desktop")
    depth = max(1, min(4, int(args.get("depth") or 2)))
    root = HOME
    if not os.path.isdir(target):
        raise FileNotFoundError("目录不存在：%s" % target)
    lines = []

    def walk(d, level):
        if level > depth:
            return
        try:
            entries = sorted(os.listdir(d), key=lambda s: (not os.path.isdir(os.path.join(d, s)), s.lower()))
        except OSError:
            return
        for name in entries:
            if name.startswith(".") or name in ("__pycache__", "node_modules", "$RECYCLE.BIN", "System Volume Information"):
                continue
            full = os.path.join(d, name)
            rel = os.path.relpath(full, root).replace(os.sep, "/")
            if os.path.isdir(full):
                lines.append("%s/  [目录]" % rel)
                walk(full, level + 1)
            else:
                try:
                    sz = os.path.getsize(full)
                except OSError:
                    sz = 0
                lines.append("%s  %s" % (rel, _human(sz)))
            if len(lines) >= 250:
                return
    walk(target, 1)
    head = "目录：%s\n" % target
    return head + ("\n".join(lines) if lines else "（空目录）")


def ex_read_file(args):
    target = _resolve(args.get("path"))
    if not os.path.isfile(target):
        raise FileNotFoundError("文件不存在：%s" % target)
    with open(target, "r", encoding="utf-8", errors="replace") as f:
        text = f.read(20001)
    if len(text) > 20000:
        text = text[:20000] + "\n…（已截断）"
    return text


def ex_write_file(args):
    target = _resolve(args.get("path"))
    content = str(args.get("content") or "")
    os.makedirs(os.path.dirname(target) or HOME, exist_ok=True)
    with open(target, "w", encoding="utf-8") as f:
        f.write(content)
    return "已写入 %s（%d 字）" % (target, len(content))


def ex_run_command(args):
    cmd = str(args.get("command") or "").strip()
    if not cmd:
        raise ValueError("命令为空")
    low = cmd.lower()
    for pat in BLACKLIST:
        if re.search(pat, low, re.I):
            raise PermissionError("命令被安全策略拦截（%s）" % pat)
    timeout = max(3, min(60, int(args.get("timeout") or 20)))
    try:
        proc = subprocess.run(["powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-Command", cmd],
                              cwd=HOME, capture_output=True, timeout=timeout,
                              text=True, encoding="utf-8", errors="replace",
                              creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))
    except subprocess.TimeoutExpired:
        raise RuntimeError("命令超时（%ds）" % timeout)
    out = (proc.stdout or "")[:6000]
    err = (proc.stderr or "")[:1500]
    return "退出码 %s\n%s%s" % (proc.returncode, out, ("\n[stderr]\n" + err) if err else "")


def ex_open_app(args):
    name = str(args.get("app") or "").strip()
    if not name:
        raise ValueError("要打开哪个应用？")
    keys = [name.lower(), name]
    targets = []
    for k in keys:
        if k in APP_ALIASES:
            targets = APP_ALIASES[k]
            break
    if not targets:
        targets = [name]
    for t in targets:
        if t.startswith("ms-settings:"):
            os.startfile(t)
            return "已打开「%s」" % name
        # 常见路径
        cands = []
        if t.endswith((".exe", ".cmd", ".bat")):
            w = shutil.which(t)
            if w:
                cands.append(w)
            for base in (os.environ.get("ProgramFiles", r"C:\Program Files"),
                         os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)"),
                         os.path.join(os.environ.get("LOCALAPPDATA", ""), "Programs")):
                if not base:
                    continue
                if t.lower().startswith("wechat"):
                    cands += [os.path.join(base, "Tencent", "WeChat", "WeChat.exe"),
                              os.path.join(base, "Tencent", "Weixin", "Weixin.exe")]
                elif t.lower().startswith("qq"):
                    cands += [os.path.join(base, "Tencent", "QQNT", "QQ.exe")]
                elif t.lower().startswith("wps"):
                    cands += [os.path.join(base, "Kingsoft", "WPS Office", "ksolaunch.exe")]
                else:
                    cands += [os.path.join(base, t)]
        else:
            w = shutil.which(t)
            if w:
                cands.append(w)
        for c in cands:
            if c and os.path.exists(c):
                subprocess.Popen(["cmd", "/c", "start", "", c], shell=False)
                return "已打开「%s」" % name
    # 最后尝试直接 start（可能走注册表/App Paths）
    try:
        subprocess.Popen(["cmd", "/c", "start", "", targets[0]], shell=False)
        return "已尝试打开「%s」" % name
    except Exception:
        raise RuntimeError("没找到应用：%s（可以在命令里用 run_command 启动）" % name)


def ex_open_url(args):
    url = str(args.get("url") or "").strip()
    if not re.match(r"^https?://", url, re.I):
        raise ValueError("只支持 http/https 网址")
    try:
        webbrowser.open(url)
    except Exception:
        os.startfile(url)
    return "已在浏览器打开：%s" % url


def ex_screenshot(args):
    try:
        from PIL import ImageGrab
    except Exception:
        raise RuntimeError("缺少 Pillow，无法截屏")
    img = ImageGrab.grab(all_screens=True)
    os.makedirs(SHOT_CACHE, exist_ok=True)
    fn = os.path.join(SHOT_CACHE, "cloud_%s.png" % time.strftime("%Y%m%d_%H%M%S"))
    img.save(fn, "PNG")
    with open(fn, "rb") as f:
        b64 = base64.b64encode(f.read()).decode("ascii")
    return {"text": "已截屏（%dx%d）" % img.size, "image_b64": b64}


def ex_system_info(args):
    du = shutil.disk_usage(HOME)
    return ("主机：%s\n系统：%s %s\n用户：%s\n用户目录：%s\n桌面：%s\n工作区(E盘可用)：%.1f GB / %.1f GB" % (
        socket.gethostname(), platform.system(), platform.release(), os.environ.get("USERNAME", ""),
        HOME, os.path.join(HOME, "Desktop"), du.free / 1e9, du.total / 1e9))


def ex_read_image(args):
    target = _resolve(args.get("path"))
    if not os.path.isfile(target):
        raise FileNotFoundError("图片不存在：%s" % target)
    ext = os.path.splitext(target)[1].lower()
    if ext not in (".png", ".jpg", ".jpeg", ".webp", ".bmp"):
        raise ValueError("只能看 png / jpg / jpeg / webp / bmp 图片")
    try:
        from PIL import Image
        import io
        img = Image.open(target)
        w, h = img.size
        if img.mode not in ("RGB", "RGBA"):
            img = img.convert("RGB")
        if max(w, h) > 1600:
            img.thumbnail((1600, 1600))
        buf = io.BytesIO()
        img.save(buf, "PNG")
        b64 = base64.b64encode(buf.getvalue()).decode("ascii")
        return {"text": "已读取图片 %s（%dx%d）" % (os.path.basename(target), w, h), "image_b64": b64}
    except Exception as e:
        raise RuntimeError("读图片失败：%s %s" % (type(e).__name__, str(e)[:100]))


EXECUTORS = {
    "list_files": ex_list_files,
    "read_file": ex_read_file,
    "write_file": ex_write_file,
    "run_command": ex_run_command,
    "open_app": ex_open_app,
    "open_url": ex_open_url,
    "screenshot": ex_screenshot,
    "read_image": ex_read_image,
    "system_info": ex_system_info,
}
# 电脑「鼠标/键盘」computer-use 工具（点击/双击/右键/拖动/滚动/输入/组合键/等待/状态）
EXECUTORS.update(INPUT_EXECUTORS)
RETRY_ONCE = {"mouse_move", "mouse_click", "mouse_drag", "mouse_scroll", "key_type", "key_press", "pc_state"}


# ------------------------------------------------------------------ 连接器
class CloudLink:
    def __init__(self):
        self.lock = threading.RLock()
        self._reg_lock = threading.Lock()
        self._thread = None
        self._stop = threading.Event()
        self.cfg = self._load()
        self.state = {"paired": False, "pair_code": self.cfg.get("pair_code", ""), "expires_in": 0,
                      "last_error": "", "last_seen": 0, "online": False}

    # ---- config
    def _load(self):
        base = {"enabled": False, "name": DEFAULT_NAME, "relay": DEFAULT_RELAY,
                "pc_id": "", "secret": "", "pair_code": ""}
        try:
            with open(CFG_FILE, encoding="utf-8") as f:
                base.update(json.load(f) or {})
        except Exception:
            pass
        return base

    def _save(self):
        try:
            os.makedirs(DATA_DIR, exist_ok=True)
            with open(CFG_FILE, "w", encoding="utf-8") as f:
                json.dump(self.cfg, f, ensure_ascii=False, indent=1)
        except Exception:
            pass

    def _headers(self):
        return {"x-cloud-secret": self.cfg.get("secret", ""), "Content-Type": "application/json"}

    def _relay(self):
        return (self.cfg.get("relay") or DEFAULT_RELAY).rstrip("/")

    # ---- 生命周期
    def start_thread(self):
        with self.lock:
            if self._thread and self._thread.is_alive():
                return
            self._stop.clear()
            self._thread = threading.Thread(target=self._loop, daemon=True, name="cloud-link")
            self._thread.start()

    def start(self, name=None):
        with self.lock:
            if name:
                self.cfg["name"] = str(name)[:40] or DEFAULT_NAME
            self.cfg["enabled"] = True
            self._save()
        self.start_thread()
        self._ensure_registered()
        return self.status()

    def stop(self):
        with self.lock:
            self.cfg["enabled"] = False
            self._save()
            self.state["online"] = False
        return self.status()

    def refresh_code(self):
        self._ensure_registered()
        try:
            r = requests.post(self._relay() + "/api/cloud/pc/refresh_code", headers=self._headers(), timeout=12)
            j = r.json() if r.status_code == 200 else {}
            if j.get("paired"):
                self.state["paired"] = True
            elif j.get("pair_code"):
                self.cfg["pair_code"] = j["pair_code"]
                self.state["pair_code"] = j["pair_code"]
                self.state["expires_in"] = j.get("expires_in", 0)
                self.state["paired"] = False
                self._save()
        except Exception as e:
            self.state["last_error"] = "%s: %s" % (type(e).__name__, str(e)[:80])
        return self.status()

    def status(self):
        with self.lock:
            c = dict(self.cfg)
            s = dict(self.state)
        return {
            "ok": True,
            "enabled": bool(c.get("enabled")),
            "running": bool(self._thread and self._thread.is_alive()),
            "name": c.get("name") or DEFAULT_NAME,
            "relay": c.get("relay") or DEFAULT_RELAY,
            "pc_id": c.get("pc_id") or "",
            "pair_code": s.get("pair_code") or c.get("pair_code") or "",
            "paired": bool(s.get("paired")),
            "expires_in": int(s.get("expires_in") or 0),
            "online": bool(s.get("online")),
            "last_seen": int(s.get("last_seen") or 0),
            "last_error": s.get("last_error") or "",
        }

    # ---- 共享线程（电脑 ↔ 手机同步消息/进度）
    def push_thread(self, role, text, meta="", source="pc"):
        if not (self.cfg.get("secret") and self.cfg.get("pc_id")):
            return None
        try:
            r = requests.post(self._relay() + "/api/cloud/pc/thread", headers=self._headers(),
                              json={"role": role, "text": str(text or "")[:10000],
                                    "meta": str(meta or "")[:300], "source": source}, timeout=10)
            if r.status_code == 200:
                return (r.json() or {}).get("id")
        except Exception as e:
            log("push_thread fail: %s" % str(e)[:80])
        return None

    def fetch_thread(self, after=0, limit=60):
        if not self.cfg.get("secret"):
            return {"ok": False, "entries": [], "last": after}
        try:
            r = requests.get(self._relay() + "/api/cloud/thread?after=%d&limit=%d" % (int(after), int(limit)),
                             headers=self._headers(), timeout=10)
            if r.status_code == 200:
                return r.json()
        except Exception as e:
            log("fetch_thread fail: %s" % str(e)[:80])
        return {"ok": False, "entries": [], "last": after}

    def _ensure_registered(self):
        # 串行化：HTTP 线程和轮询线程都可能同时调用，之前会注册出两台电脑、配对码对不上
        with self._reg_lock:
            with self.lock:
                if self.cfg.get("pc_id") and self.cfg.get("secret"):
                    return True
                name = self.cfg.get("name") or DEFAULT_NAME
                relay = self._relay()
            if requests is None:
                self.state["last_error"] = "缺少 requests 库（pip install requests）"
                return False
            try:
                r = requests.post(relay + "/api/cloud/pc/begin", json={"name": name}, timeout=15)
                j = r.json()
                if r.status_code != 200 or not j.get("secret"):
                    raise RuntimeError("HTTP %s %s" % (r.status_code, r.text[:120]))
                with self.lock:
                    self.cfg["pc_id"] = j["pc_id"]
                    self.cfg["secret"] = j["secret"]
                    self.cfg["pair_code"] = j.get("pair_code", "")
                    self.state["pair_code"] = j.get("pair_code", "")
                    self.state["expires_in"] = j.get("expires_in", 0)
                    self.state["paired"] = False
                    self._save()
                log("registered pc_id=%s pair_code=%s" % (j.get("pc_id"), j.get("pair_code")))
                return True
            except Exception as e:
                self.state["last_error"] = "注册失败：%s %s" % (type(e).__name__, str(e)[:80])
                log("register fail: %s" % self.state["last_error"])
                return False

    def _loop(self):
        log("cloud loop start, relay=%s" % self._relay())
        last_status = 0.0
        while not self._stop.is_set():
            if not self.cfg.get("enabled"):
                time.sleep(0.4)
                continue
            try:
                if not self._ensure_registered():
                    time.sleep(2)
                    continue
                now = time.time()
                if now - last_status > 5:
                    last_status = now
                    try:
                        r = requests.get(self._relay() + "/api/cloud/pc/status", headers=self._headers(), timeout=10)
                        if r.status_code == 200:
                            j = r.json()
                            self.state["paired"] = bool(j.get("paired"))
                            if j.get("pair_code"):
                                self.cfg["pair_code"] = j["pair_code"]
                                self.state["pair_code"] = j["pair_code"]
                            self.state["expires_in"] = j.get("pair_expires_in", j.get("expires_in", 0))
                            self.state["last_error"] = ""
                    except Exception:
                        pass
                r = requests.post(self._relay() + "/api/cloud/pc/poll", headers=self._headers(), timeout=25)
                if r.status_code == 401:
                    with self.lock:
                        self.cfg["secret"] = ""
                        self.cfg["pc_id"] = ""
                        self._save()
                    time.sleep(1)
                    continue
                if r.status_code != 200:
                    time.sleep(1.5)
                    continue
                j = r.json()
                self.state["paired"] = bool(j.get("paired"))
                self.state["online"] = True
                self.state["last_seen"] = int(time.time())
                cmd = j.get("command")
                if not cmd:
                    continue
                self._handle(cmd)
            except Exception as e:
                self.state["last_error"] = "%s: %s" % (type(e).__name__, str(e)[:100])
                if "Connection" in type(e).__name__ or "Timeout" in type(e).__name__:
                    time.sleep(1.2)
                else:
                    log("loop err: %s" % traceback.format_exc()[:400])
                    time.sleep(1.5)

    def _handle(self, cmd):
        cid = cmd.get("id")
        kind = cmd.get("kind")
        args = cmd.get("args") or {}
        log("cmd %s %s %s" % (cid, kind, json.dumps(args, ensure_ascii=False)[:160]))
        ok, result, image_b64 = False, "", ""
        t0 = time.time()
        try:
            fn = EXECUTORS.get(kind)
            if not fn:
                raise RuntimeError("未知指令：%s" % kind)
            attempts = 2 if kind in RETRY_ONCE else 1
            last_err = None
            for attempt in range(attempts):
                try:
                    out = fn(args)
                    last_err = None
                    break
                except Exception as e:
                    last_err = e
                    if attempt + 1 < attempts:
                        time.sleep(0.28)
            if last_err is not None:
                raise last_err
            if isinstance(out, dict):
                result = str(out.get("text") or "")
                image_b64 = out.get("image_b64") or ""
            else:
                result = str(out or "")
            ok = True
        except Exception as e:
            result = "%s: %s" % (type(e).__name__, str(e)[:300])
            log("cmd fail: %s" % result)
        payload = {"id": cid, "ok": ok, "result": result[:12000]}
        if image_b64:
            payload["image_b64"] = image_b64
        try:
            requests.post(self._relay() + "/api/cloud/pc/result", headers=self._headers(), json=payload, timeout=45)
        except Exception as e:
            log("result post fail: %s" % str(e)[:100])
        log("cmd done %s ok=%s %.2fs" % (cid, ok, time.time() - t0))


# 供 server.py 使用
LINK = CloudLink()


def start_if_enabled():
    if LINK.cfg.get("enabled"):
        LINK.start_thread()
        LINK._ensure_registered()


if __name__ == "__main__":
    # 独立运行（调试）：python cloud_link.py
    LINK.start()
    print(json.dumps(LINK.status(), ensure_ascii=False, indent=1))
    try:
        while True:
            time.sleep(2)
    except KeyboardInterrupt:
        LINK.stop()
