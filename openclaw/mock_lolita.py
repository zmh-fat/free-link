#!/usr/bin/env python
# -*- coding: utf-8 -*-
"""
Lolita-x 本地 Mock Server（零依赖，只用标准库）

跑起来：
    python mock_lolita.py            # 默认 127.0.0.1:8000
    python mock_lolita.py 9000       # 换端口

前端把 base_url 指到 http://127.0.0.1:8000/v1 即可联调，不用等真 key。

支持：
    POST /v1/chat/completions   （stream=true 走 SSE，false 走整包 JSON）
    GET  /v1/personas
    POST /v1/feedback
"""
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PERSONAS = [
    {
        "id": "haiyumeng",
        "display_name": "海屿梦",
        "intro": "说话极短、爱连发，会打错字，常只回一个问号",
        "sample_line": "我去。。。你咋现在才说",
        "version": "lolita-1",
    }
]

# 关键词 -> 连发内容（mock 只做形态演示，不做真实推理）
CANNED = [
    (("在干嘛", "干嘛", "在吗"), ["作业。。。。", "不会", "在看小说"]),
    (("是不是真人", "真人", "是人吗"), ["不是啊", "我是程序", "这都看不出来"]),
    (("你好", "hi", "hello"), ["嗯", "？"]),
    (("谢谢"), ["跟我客气啥"]),
]
FALLBACK = ["嗯", "然后呢"]


def pick_reply(text):
    for keys, msgs in CANNED:
        if any(k in text for k in keys):
            return msgs
    return FALLBACK


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        sys.stderr.write("[mock] " + (fmt % args) + "\n")

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _sse(self, event, data):
        chunk = ""
        if event:
            chunk += "event: %s\n" % event
        chunk += "data: %s\n\n" % json.dumps(data, ensure_ascii=False)
        self.wfile.write(chunk.encode("utf-8"))
        self.wfile.flush()

    def do_GET(self):
        if self.path.startswith("/v1/personas"):
            return self._json({"object": "list", "data": PERSONAS})
        self._json({"error": "not found"}, 404)

    def do_POST(self):
        length = int(self.headers.get("Content-Length") or 0)
        raw = self.rfile.read(length).decode("utf-8") if length else "{}"
        try:
            req = json.loads(raw)
        except Exception:
            req = {}

        if self.path.startswith("/v1/feedback"):
            self.log_message("feedback: %s", raw[:200])
            return self._json({"ok": True})

        if not self.path.startswith("/v1/chat/completions"):
            return self._json({"error": "not found"}, 404)

        msgs = req.get("messages") or []
        last = ""
        for m in reversed(msgs):
            if m.get("role") == "user":
                last = m.get("content", "")
                break
        parts = pick_reply(last)
        typing = [400 + 250 * i for i in range(len(parts))]
        turn_id = "t_mock_%d" % int(time.time() * 1000)

        if not req.get("stream"):
            return self._json({
                "id": turn_id,
                "object": "chat.completion",
                "model": "lolita-1",
                "trained_at": "2026-11-29T13:00:00+08:00",
                "turn_id": turn_id,
                "persona_id": req.get("persona_id", "haiyumeng"),
                "split_messages": parts,
                "typing_ms": typing,
                "choices": [{
                    "index": 0,
                    "message": {"role": "assistant", "content": "\n".join(parts)},
                    "finish_reason": "stop",
                }],
                "usage": {"completion_tokens": sum(len(p) for p in parts)},
            })

        # ---------- SSE ----------
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "close")
        self.send_header("X-Turn-Id", turn_id)
        self.send_header("X-Accel-Buffering", "no")
        self.end_headers()
        self.close_connection = True

        self._sse("meta", {
            "model": "lolita-1",
            "trained_at": "2026-11-29T13:00:00+08:00",
            "turn_id": turn_id,
            "persona_id": req.get("persona_id", "haiyumeng"),
        })

        for i, part in enumerate(parts):
            if i > 0:
                self._sse("message_break", {"index": i})
            self._sse("message_start", {"index": i, "typing_ms": typing[i]})
            time.sleep(min(typing[i], 1500) / 1000.0)   # 模拟打字延迟
            for ch in part:
                self._sse(None, {"delta": ch, "index": i})
                time.sleep(0.02)
            self._sse("message_end", {"index": i})

        self._sse("done", {
            "model": "lolita-1",
            "split_messages": parts,
            "typing_ms": typing,
            "usage": {"completion_tokens": sum(len(p) for p in parts)},
        })


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8000
    print("Lolita mock 已启动： http://127.0.0.1:%d/v1" % port, flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
