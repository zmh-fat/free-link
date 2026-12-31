# -*- coding: utf-8 -*-
"""Free net · 反重力工作台 —— 桌面 App 入口（pywebview 原生窗口）

双击「启动Free net电脑端.bat」或运行 `python app.py`：
  · 自动拉起本机服务（如果还没开）
  · 用原生无边框窗口打开反重力 UI（不是浏览器标签页）
  · 关闭窗口时，如果服务是本 App 拉起的，会一并关掉
"""
import json
import os
import subprocess
import sys
import time
import urllib.request

APP_DIR = os.path.dirname(os.path.abspath(__file__))
PORT = 8788
BASE = "http://127.0.0.1:%d" % PORT


def _alive():
    try:
        with urllib.request.urlopen(BASE + "/api/status", timeout=1.2) as r:
            return r.status == 200
    except Exception:
        return False


def _post(path, timeout=12):
    try:
        req = urllib.request.Request(BASE + path, data=b"{}", headers={"Content-Type": "application/json"}, method="POST")
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return r.status == 200
    except Exception:
        return False


def ensure_server():
    """返回 (进程 or None, 是否由本 App 启动)。"""
    if _alive():
        return None, False
    flags = getattr(subprocess, "CREATE_NO_WINDOW", 0)
    proc = subprocess.Popen(
        [sys.executable, "server.py"],
        cwd=APP_DIR,
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
        creationflags=flags,
    )
    for _ in range(80):
        time.sleep(0.25)
        if _alive():
            return proc, True
    return proc, True


class Api:
    def __init__(self):
        self.win = None
        self._lx = None
        self._ly = None
        self._wx = None
        self._wy = None

    def drag_start(self, x, y):
        try:
            self._lx, self._ly = float(x), float(y)
            self._wx = float(self.win.x)
            self._wy = float(self.win.y)
        except Exception:
            self._wx = None
        return True

    def drag_move(self, x, y):
        if self._wx is None or self.win is None:
            return False
        try:
            nx = int(self._wx + (float(x) - self._lx))
            ny = int(self._wy + (float(y) - self._ly))
            self.win.move(nx, ny)
        except Exception:
            pass
        return True

    def drag_end(self):
        self._wx = None
        return True

    def win_min(self):
        try:
            self.win.minimize()
        except Exception:
            pass
        return True

    def win_close(self):
        try:
            self.win.destroy()
        except Exception:
            pass
        return True


def main():
    proc, owned = ensure_server()
    if not _alive():
        print("本机服务没起来，请检查端口 %d 是否被占用。" % PORT)
        try:
            proc and proc.terminate()
        except Exception:
            pass
        return 1
    # 打开 App 时恢复手机连接（如果之前配过对），关闭时停掉，保证手机会同步显示离线
    _post("/api/cloud/start")

    try:
        import webview
    except Exception as e:
        print("缺少 pywebview：pip install pywebview（%s）" % e)
        return 1

    api = Api()
    win = webview.create_window(
        "Free net · 反重力工作台",
        BASE + "/app",
        width=1180,
        height=760,
        x=36,
        y=36,
        min_size=(1000, 660),
        frameless=True,
        easy_drag=True,
        resizable=True,
        background_color="#04050b",
        js_api=api,
        text_select=True,
    )
    api.win = win
    try:
        webview.start(private_mode=False, debug=False)
    finally:
        _post("/api/cloud/stop", timeout=6)
        if owned and proc is not None:
            try:
                proc.terminate()
            except Exception:
                pass
    return 0


if __name__ == "__main__":
    sys.exit(main())
