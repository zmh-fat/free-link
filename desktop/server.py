# -*- coding: utf-8 -*-
"""Ocean 电脑端 —— 本机服务（桌面 App 后端）。

启动：  python server.py [--port 8788]
本机访问： http://127.0.0.1:8788
开给局域网：设置里打开「局域网访问」，或启动参数 --lan
"""
import argparse
import json
import os
import socket
import sys
import threading
import time
import traceback
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from core import config, customize, llm, tools       # noqa: E402
from core.agent import build_toolset, run_agent         # noqa: E402
from core.mcp import PluginManager, MARKET              # noqa: E402
from cloud_link import LINK as CLOUD, start_if_enabled   # noqa: E402
from local_agent import LOCAL_AI, SHOT_DIR               # noqa: E402

VERSION = "2.2.0"
APP_NAME = "Ocean"


# ---------------------------------------------------------------------- 插件

PLUGINS = PluginManager()


# ---------------------------------------------------------------------- 工具

def _json_bytes(obj):
    return json.dumps(obj, ensure_ascii=False).encode("utf-8")


def _lan_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def _session_store():
    return config.load_sessions()


def _upsert_session(sid, messages, title=None):
    items = _session_store()
    now = int(time.time() * 1000)
    found = None
    for s in items:
        if s.get("id") == sid:
            found = s
            break
    if found is None:
        found = {"id": sid, "title": title or "新对话", "messages": [], "updatedAt": now}
        items.insert(0, found)
    found["messages"] = messages
    found["updatedAt"] = now
    if title:
        found["title"] = title
    items.sort(key=lambda s: s.get("updatedAt", 0), reverse=True)
    config.save_sessions(items[:100])


# ---------------------------------------------------------------------- HTTP

class Handler(BaseHTTPRequestHandler):
    server_version = "FreeNetDesk/" + VERSION
    protocol_version = "HTTP/1.1"

    # -------------------------------------------------------------- 基础

    def log_message(self, fmt, *args):
        pass

    def _remote_is_local(self):
        ip = self.client_address[0]
        return ip in ("127.0.0.1", "::1", "localhost")

    def _authorized(self, qs):
        cfg = config.load_config()
        if self._remote_is_local():
            return True
        if not cfg.get("lanAccess"):
            return False
        token = (cfg.get("token") or "").strip()
        if not token:
            return True
        given = self.headers.get("X-Token") or (qs.get("token", [""])[0] if qs else "")
        return given == token

    def _send_json(self, obj, code=200):
        body = _json_bytes(obj)
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except Exception:
            pass

    def _fail(self, code, msg):
        self._send_json({"ok": False, "error": msg}, code)

    def _body_json(self):
        raw = getattr(self, "_raw_body", None)
        if raw is None:
            n = int(self.headers.get("Content-Length") or 0)
            raw = self.rfile.read(n) if n > 0 else b""
        if not raw:
            return {}
        try:
            return json.loads(raw.decode("utf-8"))
        except Exception:
            return {}

    def _sse_start(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache, no-store")
        self.send_header("Connection", "keep-alive")
        self.send_header("X-Accel-Buffering", "no")
        self.end_headers()

    def _sse_send(self, obj):
        try:
            self.wfile.write(("data: " + json.dumps(obj, ensure_ascii=False) + "\n\n").encode("utf-8"))
            self.wfile.flush()
            return True
        except Exception:
            return False

    # -------------------------------------------------------------- GET

    def do_GET(self):
        parsed = urlparse(self.path)
        path = parsed.path
        qs = parse_qs(parsed.query)

        if path.startswith("/api/"):
            if not self._authorized(qs):
                return self._fail(403, "这是从局域网进来的请求，需要在设置里打开「局域网访问」并带上访问令牌")
            try:
                return self._api_get(path, qs)
            except Exception as e:
                traceback.print_exc()
                return self._fail(500, "%s: %s" % (type(e).__name__, e))

        # 静态文件
        return self._serve_static(path)

    def _api_get(self, path, qs):
        if path == "/api/cloud/status":
            return self._send_json(CLOUD.status())
        if path == "/api/app/thread":
            try:
                after = int(qs.get("after", ["0"])[0])
                limit = int(qs.get("limit", ["60"])[0])
            except Exception:
                after, limit = 0, 60
            j = CLOUD.fetch_thread(after, limit)
            return self._send_json({"ok": True, "entries": j.get("entries") or [], "last": j.get("last", after)})
        if path == "/api/app/config":
            return self._send_json({"ok": True, "config": LOCAL_AI.config_view(),
                                    "version": VERSION, "name": APP_NAME})
        if path.startswith("/api/app/shot/"):
            return self._app_shot(path[len("/api/app/shot/"):])
        if path == "/api/status":
            cfg = config.load_config()
            return self._send_json({
                "ok": True,
                "app": APP_NAME,
                "version": VERSION,
                "model": cfg.get("model") or "",
                "configured": bool(cfg.get("baseUrl") and cfg.get("model")),
                "lanAccess": bool(cfg.get("lanAccess")),
                "tokenRequired": bool((cfg.get("token") or "").strip()),
                "lanUrl": "http://%s:%d" % (_lan_ip(), self.server.server_address[1]),
                "workspace": config.workspace_dir(),
                "plugins": len(PLUGINS.list()),
                "app": "ocean",
            })
        if path == "/api/config":
            return self._send_json({"ok": True, "config": config.load_config()})
        if path == "/api/customize":
            return self._send_json({
                "ok": True,
                "customize": customize.load(),
                "defaults": customize.defaults(),
            })
        if path == "/api/market":
            return self._send_json({"ok": True, "items": MARKET})
        if path == "/api/plugins":
            return self._send_json({"ok": True, "items": PLUGINS.list()})
        if path == "/api/tools":
            schemas, _ = build_toolset(PLUGINS)
            return self._send_json({"ok": True, "items": schemas})
        if path == "/api/sessions":
            return self._send_json({"ok": True, "items": _session_store()})
        if path == "/api/files":
            rel = qs.get("path", ["."])[0]
            try:
                return self._send_json({"ok": True, "text": tools.list_files(rel, 3)})
            except Exception as e:
                return self._fail(400, str(e))
        return self._fail(404, "没有这个接口")

    def _app_shot(self, name):
        name = os.path.basename(name or "")
        full = os.path.realpath(os.path.join(SHOT_DIR, name))
        if not full.startswith(os.path.realpath(SHOT_DIR)) or not os.path.isfile(full):
            return self._fail(404, "图片不存在")
        with open(full, "rb") as f:
            data = f.read()
        self.send_response(200)
        self.send_header("Content-Type", "image/png")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(data)
        except Exception:
            pass

    def _serve_static(self, path):
        if path in ("/", "", "/app", "/index.html", "/app/"):
            path = "/app_ui.html"
        rel = path.lstrip("/").replace("\\", "/")
        if ".." in rel.split("/"):
            return self._fail(400, "路径非法")
        full = os.path.realpath(os.path.join(config.WEB_DIR, rel))
        if not full.startswith(os.path.realpath(config.WEB_DIR)):
            return self._fail(400, "路径非法")
        if not os.path.isfile(full):
            return self._fail(404, "文件不存在")
        ext = os.path.splitext(full)[1].lower()
        mime = {
            ".html": "text/html; charset=utf-8",
            ".css": "text/css; charset=utf-8",
            ".js": "application/javascript; charset=utf-8",
            ".json": "application/json; charset=utf-8",
            ".svg": "image/svg+xml",
            ".png": "image/png",
            ".ico": "image/x-icon",
            ".woff2": "font/woff2",
        }.get(ext, "application/octet-stream")
        with open(full, "rb") as f:
            data = f.read()
        self.send_response(200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(data)
        except Exception:
            pass

    # -------------------------------------------------------------- POST

    def do_POST(self):
        parsed = urlparse(self.path)
        path = parsed.path
        qs = parse_qs(parsed.query)

        # 先把请求体读干净，否则残留字节会被当成下一个请求行
        try:
            n = int(self.headers.get("Content-Length") or 0)
            self._raw_body = self.rfile.read(n) if n > 0 else b""
        except Exception:
            self._raw_body = b""

        if not self._authorized(qs):
            return self._fail(403, "需要在设置里打开「局域网访问」并带上访问令牌")

        try:
            if path == "/api/config":
                patch = self._body_json()
                cfg = config.save_config(patch)
                return self._send_json({"ok": True, "config": cfg})
            if path == "/api/customize":
                body = self._body_json()
                return self._send_json({"ok": True, "customize": customize.save(body)})
            if path == "/api/customize/reset":
                body = self._body_json()
                return self._send_json({
                    "ok": True, "customize": customize.reset(body.get("section"))
                })
            if path == "/api/models":
                body = self._body_json()
                cfg = dict(config.load_config())
                cfg.update({k: body.get(k) for k in ("baseUrl", "apiKey", "extraHeaders") if k in body})
                models = llm.list_models(cfg)
                return self._send_json({"ok": True, "items": models})
            if path == "/api/sessions/delete":
                sid = (self._body_json() or {}).get("id")
                items = [s for s in _session_store() if s.get("id") != sid]
                config.save_sessions(items)
                return self._send_json({"ok": True})
            if path == "/api/chat":
                return self._chat()
            if path == "/api/plugins":
                body = self._body_json()
                entry = PLUGINS.install(body.get("name"), body.get("command"),
                                        body.get("id"))
                return self._send_json({"ok": True, "plugin": entry})
            if path == "/api/plugins/toggle":
                body = self._body_json()
                PLUGINS.set_enabled(body.get("id"), bool(body.get("enabled")))
                return self._send_json({"ok": True, "items": PLUGINS.list()})
            if path == "/api/plugins/delete":
                body = self._body_json()
                PLUGINS.remove(body.get("id"))
                return self._send_json({"ok": True, "items": PLUGINS.list()})
            if path == "/api/plugins/call":
                body = self._body_json()
                out = PLUGINS.call(body.get("tool"), body.get("arguments") or {})
                return self._send_json({"ok": True, "result": out})
            if path == "/api/app/chat":
                body = self._body_json() or {}
                res = LOCAL_AI.chat(body.get("text"))
                if isinstance(res, dict) and res.get("ok"):
                    try:
                        text = str(body.get("text") or "").strip()
                        steps = res.get("steps") or []
                        meta = []
                        if steps:
                            names = []
                            for st in steps:
                                nm = str(st.get("tool") or "")
                                if nm and nm not in names:
                                    names.append(nm)
                            meta.append("已执行 %d 个动作（%s）" % (len(steps), ", ".join(names)))
                        if res.get("model"):
                            meta.append(str(res.get("model")))
                        if res.get("elapsed") is not None:
                            meta.append("%ss" % res.get("elapsed"))
                        ids = []
                        tid = CLOUD.push_thread("user", text, "")
                        if tid:
                            ids.append(str(tid))
                        tid = CLOUD.push_thread("assistant", str(res.get("reply") or ""), " · ".join(meta))
                        if tid:
                            ids.append(str(tid))
                        res["thread_ids"] = ids
                    except Exception:
                        traceback.print_exc()
                return self._send_json(res)
            if path == "/api/app/config":
                body = self._body_json() or {}
                return self._send_json({"ok": True, "config": LOCAL_AI.save(body)})
            if path == "/api/cloud/start":
                body = self._body_json() or {}
                return self._send_json(CLOUD.start(body.get("name")))
            if path == "/api/cloud/stop":
                return self._send_json(CLOUD.stop())
            if path == "/api/cloud/refresh_code":
                return self._send_json(CLOUD.refresh_code())
            return self._fail(404, "没有这个接口")
        except Exception as e:
            traceback.print_exc()
            return self._fail(500, "%s: %s" % (type(e).__name__, e))

    def _chat(self):
        body = self._body_json()
        session_id = body.get("sessionId") or ("s" + str(int(time.time() * 1000)))
        messages = body.get("messages") or []
        cfg = config.load_config()
        if not (cfg.get("baseUrl") and cfg.get("model")):
            return self._fail(400, "还没配置模型接口")

        schemas, impl = build_toolset(PLUGINS)

        def on_event(ev):
            self._sse_send(ev)

        self._sse_start()
        self._sse_send({"type": "start", "sessionId": session_id})

        system = customize.prompts().get("chat") or ""
        history = [{"role": "system", "content": system}] + messages

        try:
            text, transcript = run_agent(
                cfg, history, schemas, impl,
                model=cfg.get("model"),
                max_rounds=int(customize.chat_params().get("maxToolRounds", 8)),
                on_event=on_event,
            )
            self._sse_send({"type": "done", "content": text, "transcript": transcript})
            full = messages + [{"role": "assistant", "content": text}]
            title = None
            if len(messages) == 1:
                first = str(messages[0].get("content") or "").strip()
                title = (first[:24] + "…") if len(first) > 24 else first
            _upsert_session(session_id, full, title)
        except Exception as e:
            traceback.print_exc()
            self._sse_send({"type": "error", "message": "%s: %s" % (type(e).__name__, e)})
        finally:
            # 一次性流式响应：发完就关，前端才知道结束
            self.close_connection = True


# ---------------------------------------------------------------------- 入口

def main():
    ap = argparse.ArgumentParser(description="Ocean 电脑端")
    ap.add_argument("--port", type=int, default=None)
    ap.add_argument("--lan", action="store_true", help="直接开给局域网")
    args = ap.parse_args()

    config.ensure_dirs()
    if args.lan:
        config.save_config({"lanAccess": True})
    cfg = config.load_config()
    port = args.port or int(cfg.get("port") or 8788)

    threading.Thread(target=PLUGINS.start_enabled, daemon=True).start()
    try:
        start_if_enabled()
    except Exception as _ce:
        print("[cloud] start fail:", _ce)

    server = ThreadingHTTPServer(("0.0.0.0", port), Handler)
    server.daemon_threads = True

    lan = _lan_ip()
    print("=" * 58)
    print("  %s v%s" % (APP_NAME, VERSION))
    print("  本机：      http://127.0.0.1:%d" % port)
    print("  局域网：    http://%s:%d   %s" % (lan, port,
          "（已开启）" if cfg.get("lanAccess") else "（默认关闭，设置里可开）"))
    print("  工作区：    %s" % config.workspace_dir())
    print("  模型：      %s" % (cfg.get("model") or "（还没配置）"))
    print("=" * 58)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n再见")
    finally:
        PLUGINS.shutdown()


if __name__ == "__main__":
    main()
