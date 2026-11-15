#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
Free net 云空间 —— NAS 文件服务（纯标准库，无需联网安装任何东西）

接口：
  GET  /api/status                      服务与容量状态
  GET  /api/list?path=/dir              列目录（JSON）
  GET  /api/download?path=/dir/a.txt    下载
  POST /api/upload?path=/dir&name=a.txt 上传（请求体就是文件内容）
  POST /api/mkdir?path=/dir/new         新建目录
  POST /api/delete?path=/dir/a.txt      删除（文件或空目录）
  GET  /                                浏览器里看的文件列表

所有路径都被限制在 ROOT 之内，不会被 ../ 穿越出去。
"""
import json
import os
import shutil
import socket
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, quote

ROOT = "/nas"
PORT = 8000
VERSION = "1.0.0"
SERVICE_NAME = "Free net 云空间"
START_TIME = time.time()

MIME = {
    ".txt": "text/plain; charset=utf-8", ".md": "text/plain; charset=utf-8",
    ".json": "application/json; charset=utf-8", ".html": "text/html; charset=utf-8",
    ".css": "text/css; charset=utf-8", ".js": "application/javascript; charset=utf-8",
    ".png": "image/png", ".jpg": "image/jpeg", ".jpeg": "image/jpeg",
    ".gif": "image/gif", ".webp": "image/webp", ".svg": "image/svg+xml",
    ".mp3": "audio/mpeg", ".m4a": "audio/mp4", ".wav": "audio/wav",
    ".mp4": "video/mp4", ".webm": "video/webm", ".mkv": "video/x-matroska",
    ".pdf": "application/pdf", ".zip": "application/zip",
    ".apk": "application/vnd.android.package-archive",
}


def safe_path(rel):
    """把请求里的相对路径解析成 ROOT 下的绝对路径，越界一律拒绝。"""
    rel = (rel or "/").strip()
    if not rel.startswith("/"):
        rel = "/" + rel
    target = os.path.realpath(os.path.join(ROOT, rel.lstrip("/")))
    root_real = os.path.realpath(ROOT)
    if target != root_real and not target.startswith(root_real + os.sep):
        raise PermissionError("路径越界")
    return target


def rel_of(abs_path):
    root_real = os.path.realpath(ROOT)
    if abs_path == root_real:
        return "/"
    return "/" + os.path.relpath(abs_path, root_real).replace(os.sep, "/")


def disk_status():
    st = os.statvfs(ROOT)
    total = st.f_blocks * st.f_frsize
    free = st.f_bavail * st.f_frsize
    used = total - st.f_bfree * st.f_frsize
    return total, used, free


def count_files(base, limit=100000):
    n = 0
    for _dirpath, _dirnames, filenames in os.walk(base):
        n += len(filenames)
        if n >= limit:
            break
    return n


def local_ip():
    """尽力拿到本机对外地址，拿不到就回退。"""
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


class Handler(BaseHTTPRequestHandler):
    server_version = "FreeNetNAS/" + VERSION
    protocol_version = "HTTP/1.1"

    # ---------------------------------------------------------------- 基础工具

    def log_message(self, fmt, *args):
        # 简化日志，避免刷屏
        print("%s %s" % (self.address_string(), fmt % args), flush=True)

    def _send_json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        self.wfile.write(body)

    def _fail(self, code, msg):
        self._send_json({"ok": False, "error": msg}, code)

    def _body(self):
        length = int(self.headers.get("Content-Length") or 0)
        return self.rfile.read(length) if length > 0 else b""

    # ---------------------------------------------------------------- GET

    def do_GET(self):
        parsed = urlparse(self.path)
        qs = parse_qs(parsed.query)
        path = parsed.path

        try:
            if path == "/api/status":
                return self.api_status()
            if path == "/api/list":
                return self.api_list(qs.get("path", ["/"])[0])
            if path == "/api/download":
                return self.api_download(qs.get("path", [""])[0])
            if path in ("/", "/index.html"):
                return self.page_index(qs.get("path", ["/"])[0])
            return self.page_index("/")
        except PermissionError as e:
            return self._fail(403, str(e))
        except FileNotFoundError:
            return self._fail(404, "没有这个文件或目录")
        except Exception as e:
            return self._fail(500, "%s: %s" % (type(e).__name__, e))

    def api_status(self):
        total, used, free = disk_status()
        try:
            files = count_files(ROOT)
        except Exception:
            files = -1
        self._send_json({
            "ok": True,
            "service": SERVICE_NAME,
            "version": VERSION,
            "host": socket.gethostname(),
            "ip": local_ip(),
            "port": PORT,
            "root": ROOT,
            "uptimeSec": int(time.time() - START_TIME),
            "totalBytes": total,
            "usedBytes": used,
            "freeBytes": free,
            "fileCount": files,
            "serverTime": int(time.time()),
        })

    def api_list(self, rel):
        target = safe_path(rel)
        if not os.path.isdir(target):
            raise FileNotFoundError(rel)
        entries = []
        with os.scandir(target) as it:
            for e in it:
                try:
                    is_dir = e.is_dir()
                    size = 0 if is_dir else e.stat().st_size
                    mtime = int(e.stat().st_mtime)
                except OSError:
                    continue
                entries.append({
                    "name": e.name,
                    "path": rel_of(os.path.join(target, e.name)),
                    "isDir": is_dir,
                    "size": size,
                    "mtime": mtime,
                })
        entries.sort(key=lambda x: (not x["isDir"], x["name"].lower()))
        self._send_json({"ok": True, "path": rel_of(target), "entries": entries})

    def api_download(self, rel):
        target = safe_path(rel)
        if os.path.isdir(target):
            return self._fail(400, "这是一个目录，不能直接下载")
        if not os.path.isfile(target):
            raise FileNotFoundError(rel)
        size = os.path.getsize(target)
        ext = os.path.splitext(target)[1].lower()
        self.send_response(200)
        self.send_header("Content-Type", MIME.get(ext, "application/octet-stream"))
        self.send_header("Content-Length", str(size))
        self.send_header(
            "Content-Disposition",
            "attachment; filename*=UTF-8''" + quote(os.path.basename(target)),
        )
        self.send_header("Access-Control-Allow-Origin", "*")
        self.end_headers()
        with open(target, "rb") as f:
            shutil.copyfileobj(f, self.wfile, 256 * 1024)

    # ---------------------------------------------------------------- POST

    def do_POST(self):
        parsed = urlparse(self.path)
        qs = parse_qs(parsed.query)
        try:
            if parsed.path == "/api/upload":
                return self.api_upload(qs.get("path", ["/"])[0], qs.get("name", [""])[0])
            if parsed.path == "/api/mkdir":
                return self.api_mkdir(qs.get("path", [""])[0])
            if parsed.path == "/api/delete":
                return self.api_delete(qs.get("path", [""])[0])
            return self._fail(404, "没有这个接口")
        except PermissionError as e:
            return self._fail(403, str(e))
        except FileNotFoundError:
            return self._fail(404, "没有这个文件或目录")
        except Exception as e:
            return self._fail(500, "%s: %s" % (type(e).__name__, e))

    def api_upload(self, rel_dir, name):
        if not name:
            return self._fail(400, "缺少文件名（name 参数）")
        name = os.path.basename(name).strip()
        if not name or name in (".", ".."):
            return self._fail(400, "文件名非法")
        target_dir = safe_path(rel_dir)
        if not os.path.isdir(target_dir):
            return self._fail(400, "目标目录不存在")
        data = self._body()
        dest = os.path.join(target_dir, name)
        with open(dest, "wb") as f:
            f.write(data)
        self._send_json({"ok": True, "path": rel_of(dest), "size": len(data)})

    def api_mkdir(self, rel):
        target = safe_path(rel)
        if os.path.exists(target):
            return self._fail(400, "已经存在")
        os.makedirs(target)
        self._send_json({"ok": True, "path": rel_of(target)})

    def api_delete(self, rel):
        target = safe_path(rel)
        if os.path.realpath(target) == os.path.realpath(ROOT):
            return self._fail(400, "不能删除根目录")
        if os.path.isdir(target):
            os.rmdir(target)          # 只删空目录，避免误删
        elif os.path.isfile(target):
            os.remove(target)
        else:
            raise FileNotFoundError(rel)
        self._send_json({"ok": True})

    # ---------------------------------------------------------------- HTML

    def page_index(self, rel):
        target = safe_path(rel)
        if not os.path.isdir(target):
            raise FileNotFoundError(rel)
        cur = rel_of(target)
        rows = []
        if cur != "/":
            parent = os.path.dirname(cur.rstrip("/")) or "/"
            rows.append('<li><a href="/?path=%s">⬆ 上一级</a></li>' % quote(parent))
        with os.scandir(target) as it:
            items = sorted(it, key=lambda e: (not e.is_dir(), e.name.lower()))
        for e in items:
            p = rel_of(os.path.join(target, e.name))
            if e.is_dir():
                rows.append('<li>📁 <a href="/?path=%s">%s/</a></li>' % (quote(p), e.name))
            else:
                size = e.stat().st_size
                rows.append(
                    '<li>📄 <a href="/api/download?path=%s">%s</a> <span class="s">%s</span></li>'
                    % (quote(p), e.name, human(size))
                )
        total, used, free = disk_status()
        html = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>%s</title><style>
body{font-family:system-ui,-apple-system,sans-serif;margin:0;padding:18px;background:#f6f7fb;color:#1b1d22}
h1{font-size:18px;margin:0 0 4px}
.meta{color:#6b7280;font-size:13px;margin-bottom:16px}
ul{list-style:none;padding:0;margin:0;background:#fff;border-radius:14px;overflow:hidden}
li{padding:13px 16px;border-bottom:1px solid #eef0f5;font-size:15px}
li:last-child{border-bottom:0}
a{color:#3d5afe;text-decoration:none}
.s{color:#9aa1ad;font-size:12px;margin-left:6px}
.bar{height:8px;background:#e6e9f2;border-radius:4px;overflow:hidden;margin:10px 0 6px}
.bar>i{display:block;height:100%%;background:#3d5afe}
</style></head><body>
<h1>%s</h1>
<div class="meta">%s · 当前目录 %s</div>
<div class="bar"><i style="width:%.1f%%"></i></div>
<div class="meta">已用 %s / 共 %s，可用 %s</div>
<ul>%s</ul>
</body></html>""" % (
            SERVICE_NAME, SERVICE_NAME, socket.gethostname(), cur,
            (used / total * 100.0) if total else 0,
            human(used), human(total), human(free),
            "".join(rows) or '<li class="meta">这个目录是空的</li>',
        )
        body = html.encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def human(n):
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if n < 1024 or unit == "TB":
            return ("%.1f %s" % (n, unit)) if unit != "B" else ("%d B" % n)
        n /= 1024.0


if __name__ == "__main__":
    os.makedirs(ROOT, exist_ok=True)
    server = ThreadingHTTPServer(("0.0.0.0", PORT), Handler)
    print("%s v%s 已启动：http://0.0.0.0:%d  根目录 %s" % (SERVICE_NAME, VERSION, PORT, ROOT), flush=True)
    server.serve_forever()
