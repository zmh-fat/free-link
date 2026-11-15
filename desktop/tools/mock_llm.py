# -*- coding: utf-8 -*-
"""本地假 LLM，用来在没配真模型时验证整条链路。

它按请求里的 system 提示判断角色：
  - 经理拆解  -> 返回 {"plan":[...]}
  - 员工干活  -> 返回一段 markdown
  - 经理验收  -> 返回报告
  - 普通对话  -> 流式返回一段话

用法：python mock_llm.py [端口]
"""
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8799

PLAN = {
    "plan": [
        {"assignee": "pm", "title": "梳理目标与验收标准", "detail": "把用户目标翻译成 3 条可验收的标准。"},
        {"assignee": "arc", "title": "给出技术方案", "detail": "说明怎么做、分几块、有哪些坑。"},
        {"assignee": "dev", "title": "写出核心示例", "detail": "给出可直接用的示例代码或配置。"},
        {"assignee": "copy", "title": "写使用说明", "detail": "面向普通用户，写清楚怎么用。"},
        {"assignee": "qa", "title": "列出验收清单", "detail": "给出 5 条验收检查项。"},
    ]
}


def worker_text(name, task, goal, detail):
    return (
        "## 结论\n\n针对「%s」，我的这一部分是：**%s**。\n\n"
        "## 具体内容\n\n"
        "1. 目标对齐：这一版先把最核心的路径跑通，边缘情况留到下一轮。\n"
        "2. 做法：把问题拆成输入、处理、输出三段，每段都给一个可验证的产物。\n"
        "3. 风险：数据量小的时候看不出问题，压测要单独安排。\n\n"
        "## 交付物\n\n"
        "- 一份可以直接照着做的说明\n"
        "- 三条验收标准\n\n"
        "> 以上为 %s 的产出（示例内容，由本地假模型生成）。\n"
        "原始目标：%s\n本步要求：%s\n"
    ) % (task, task, name, goal, detail)


REPORT = """## 交付结果

团队已经把目标拆成 5 步并且全部干完了，产出了一套可以直接照着做的方案。

## 各成员产出

- **产品经理**：把目标翻译成了 3 条可验收标准
- **架构师**：给出了技术方案与分块思路
- **开发**：写了可直接用的核心示例
- **文案**：写了面向普通用户的使用说明
- **测试**：列出了 5 条验收检查项

## 风险与下一步

- 现在的方案只在单机验证过，并发场景还要单独压测
- 建议下一步补一份操作手册，并把验收清单接进 CI
"""


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *a):
        pass

    def _json(self, obj, code=200):
        body = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path.startswith("/v1/models"):
            return self._json({"object": "list", "data": [
                {"id": "mock-model", "object": "model"},
                {"id": "mock-manager", "object": "model"},
            ]})
        self._json({"error": "not found"}, 404)

    def do_POST(self):
        n = int(self.headers.get("Content-Length") or 0)
        req = json.loads(self.rfile.read(n).decode("utf-8")) if n else {}
        msgs = req.get("messages") or []
        system = ""
        user = ""
        for m in msgs:
            if m.get("role") == "system":
                system = m.get("content") or ""
            elif m.get("role") == "user":
                user = m.get("content") or ""
        stream = bool(req.get("stream"))

        if "经理" in system and "只输出 JSON" in system:
            return self._reply(stream, json.dumps(PLAN, ensure_ascii=False))
        if "验收报告" in system or "请给用户一份验收报告" in system:
            return self._reply(stream, REPORT)
        if "是这家公司的" in system or "在一家小型 AI 公司里担任" in system:
            name = "同事"
            if "是这家公司的 " in system:
                name = system.split("是这家公司的 ")[1].split("。")[0].strip()
            elif "你是 " in system:
                name = system.split("你是 ")[1].split("，")[0]
            task = user.split("经理交给你的任务：")[1].split("\n")[0] if "经理交给你的任务：" in user else "这一部分"
            goal = user.split("公司目标：")[1].split("\n")[0] if "公司目标：" in user else ""
            detail = user.split("补充说明：")[1].split("\n")[0] if "补充说明：" in user else ""
            return self._reply(stream, worker_text(name, task, goal, detail))
        return self._reply(stream, "我是本地假模型。你现在测试的是 Free net 工作台的链路，"
                                   "真实模型需要在设置里填 Base URL 和 API Key。")

    def _reply(self, stream, text):
        if not stream:
            return self._json({
                "id": "mock", "object": "chat.completion", "model": "mock-model",
                "choices": [{"index": 0, "finish_reason": "stop",
                             "message": {"role": "assistant", "content": text}}],
            })
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream; charset=utf-8")
        self.send_header("Cache-Control", "no-cache")
        self.send_header("Connection", "keep-alive")
        self.end_headers()
        for i in range(0, len(text), 20):
            chunk = {
                "id": "mock", "object": "chat.completion.chunk", "model": "mock-model",
                "choices": [{"index": 0, "delta": {"content": text[i:i + 20]}, "finish_reason": None}],
            }
            self.wfile.write(("data: " + json.dumps(chunk, ensure_ascii=False) + "\n\n").encode("utf-8"))
            self.wfile.flush()
            time.sleep(0.01)
        done = {"id": "mock", "object": "chat.completion.chunk", "model": "mock-model",
                "choices": [{"index": 0, "delta": {}, "finish_reason": "stop"}]}
        self.wfile.write(("data: " + json.dumps(done, ensure_ascii=False) + "\n\n").encode("utf-8"))
        self.wfile.write(b"data: [DONE]\n\n")
        self.wfile.flush()


if __name__ == "__main__":
    print("mock LLM 监听 127.0.0.1:%d" % PORT, flush=True)
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()
