"""
用于端到端验证 Free net悦联 的假 OpenAI 兼容服务。

行为：
  第 1 轮 -> 按用户消息里的关键词挑一个工具去调
  第 2 轮 -> 根据刚调用的工具给一个回答（browser_open_url 只回一句"已打开 xxx"）
自带 /v1/models 与 /health，方便在应用里点「测试」和「获取模型列表」。
"""
import json
import re
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8787
LOG = open("mock_openai.log", "a", encoding="utf-8")


def log(msg):
    line = f"{time.strftime('%H:%M:%S')} {msg}"
    print(line, flush=True)
    LOG.write(line + "\n")
    LOG.flush()


def pick_tool(user_text, tools):
    """按关键词决定这一轮调用哪个工具。"""
    low = (user_text or "").lower()
    names = [t.get("function", {}).get("name") for t in tools]

    def has(n):
        return n in names

    if "screentree" in low and has("device_screen_tree"):
        return "device_screen_tree", {}
    if "presshome" in low and has("device_press_key"):
        return "device_press_key", {"key": "home"}
    if "readpage" in low and has("browser_read_page"):
        return "browser_read_page", {"max_chars": 2000}

    m = re.search(r"https?://\S+", user_text or "")
    if m and ("打开" in (user_text or "") or "open" in low) and has("browser_open_url"):
        return "browser_open_url", {"url": m.group(0)}

    if has("browser_search"):
        return "browser_search", {"query": "OpenAI 是什么"}
    return (names[0] if names else "browser_search"), {}


def last_tool_call(messages):
    for m in reversed(messages):
        if m.get("role") == "assistant" and m.get("tool_calls"):
            tc = m["tool_calls"][-1]
            fn = tc.get("function", {})
            return fn.get("name", ""), fn.get("arguments", "")
    return "", ""


def final_answer(messages):
    """根据刚刚调用的工具决定怎么回。"""
    name, args = last_tool_call(messages)
    tool_out = ""
    for m in messages:
        if m.get("role") == "tool":
            tool_out = (m.get("content") or "")

    if name == "browser_open_url":
        # 用户只是想让 AI 帮忙打开页面：只回一句短的，不总结
        try:
            url = json.loads(args).get("url", "")
        except Exception:
            url = ""
        return f"已打开 {url}".strip()

    return (
        "我已经按你的要求调用了浏览器工具。\n\n"
        "工具返回的摘要：\n" + (tool_out[:400] or "（没有拿到结果）") + "\n\n"
        "如果这是真实接口，这里会是模型基于页面内容生成的答案。"
    )


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):
        pass

    # ---------------------------------------------------------------- helpers

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _sse_start(self):
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "keep-alive")
        self.end_headers()

    def _chunk(self, delta, finish=None):
        payload = {
            "id": "chatcmpl-mock",
            "object": "chat.completion.chunk",
            "created": int(time.time()),
            "model": "mock-model",
            "choices": [{"index": 0, "delta": delta, "finish_reason": finish}],
        }
        self.wfile.write(
            ("data: " + json.dumps(payload, ensure_ascii=False) + "\n\n").encode("utf-8")
        )
        self.wfile.flush()

    # ---------------------------------------------------------------- routes

    def do_GET(self):
        if self.path.startswith("/v1/models"):
            self._json({
                "object": "list",
                "data": [
                    {"id": "mock-model", "object": "model"},
                    {"id": "mock-model-pro", "object": "model"},
                ],
            })
        elif self.path.startswith("/health"):
            self._json({"ok": True})
        else:
            self._json({"error": {"message": "not found"}}, 404)

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        raw = self.rfile.read(length).decode("utf-8") if length else "{}"
        try:
            req = json.loads(raw)
        except Exception:
            req = {}

        messages = req.get("messages", [])
        tools = req.get("tools") or []
        last_role = messages[-1].get("role") if messages else None
        has_tool_result = last_role == "tool"

        user_text = ""
        for m in messages:
            if m.get("role") == "user":
                user_text = m.get("content") or ""
        if isinstance(user_text, list):
            user_text = json.dumps(user_text, ensure_ascii=False)

        log(f"POST {self.path} msgs={len(messages)} tools={len(tools)} "
            f"has_tool_result={has_tool_result} user={user_text[:60]!r}")

        if req.get("stream") is False:
            self._json(self._non_stream(has_tool_result, tools, messages, user_text))
            return

        self._sse_start()
        self._chunk({"role": "assistant", "content": ""})

        if not has_tool_result and tools:
            name, args = pick_tool(user_text, tools)
            log(f"  -> 调用工具 {name} {args}")
            self._chunk({
                "tool_calls": [{
                    "index": 0,
                    "id": "call_mock_1",
                    "type": "function",
                    "function": {"name": name, "arguments": json.dumps(args, ensure_ascii=False)},
                }]
            })
            self._chunk({}, "tool_calls")
        else:
            answer = final_answer(messages)
            log(f"  -> 回答 {answer[:50]!r}")
            for i in range(0, len(answer), 8):
                self._chunk({"content": answer[i:i + 8]})
                time.sleep(0.02)
            self._chunk({}, "stop")

        self.wfile.write(b"data: [DONE]\n\n")
        self.wfile.flush()

    def _non_stream(self, has_tool_result, tools, messages, user_text):
        base = {
            "id": "chatcmpl-mock",
            "object": "chat.completion",
            "created": int(time.time()),
            "model": "mock-model",
            "usage": {"prompt_tokens": 120, "completion_tokens": 30, "total_tokens": 150},
        }
        if not has_tool_result and tools:
            name, args = pick_tool(user_text, tools)
            base["choices"] = [{
                "index": 0,
                "finish_reason": "tool_calls",
                "message": {
                    "role": "assistant",
                    "content": None,
                    "tool_calls": [{
                        "id": "call_mock_1",
                        "type": "function",
                        "function": {
                            "name": name,
                            "arguments": json.dumps(args, ensure_ascii=False),
                        },
                    }],
                },
            }]
        else:
            base["choices"] = [{
                "index": 0,
                "finish_reason": "stop",
                "message": {"role": "assistant", "content": final_answer(messages)},
            }]
        return base


if __name__ == "__main__":
    server = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    log(f"mock OpenAI server listening on 127.0.0.1:{PORT}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
