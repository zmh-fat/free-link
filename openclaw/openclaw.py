#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
OpenClaw —— 本机常驻的自主长任务服务

它干三件事：
  1. 接一个任务，自己规划、连续调用工具，一直干到完成（不是一问一答）
  2. 每个任务的过程落盘，手机端随时能查
  3. 支持定时任务（5 段 cron），到点自动开一个长任务

只用标准库，不装任何依赖。

启动：
    python openclaw.py            # 默认 127.0.0.1:8790
    python openclaw.py --port 8790 --host 0.0.0.0

接口：
    GET  /health              服务状态
    GET  /tasks               任务列表（含定时任务生成的）
    POST /task                {"prompt": "...", "max_steps": 12}
    GET  /task/<id>           单个任务详情
    POST /schedule            {"cron": "0 8 * * *", "prompt": "..."}
    GET  /schedule            定时任务列表
    DELETE /schedule/<id>     删除定时任务

鉴权：配置里的 token 非空时，请求需带 Authorization: Bearer <token>
"""

import argparse
import json
import os
import re
import subprocess
import sys
import threading
import time
import traceback
import urllib.request
import uuid
from datetime import datetime
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
CONFIG_PATH = os.path.join(BASE_DIR, "openclaw.json")
STATE_PATH = os.path.join(BASE_DIR, "openclaw_state.json")
LOG_DIR = os.path.join(BASE_DIR, "logs")

DEFAULT_CONFIG = {
    "host": "127.0.0.1",
    "port": 8790,
    "token": "",
    "baseUrl": "https://open.bigmodel.cn/api/paas/v4",
    "apiKey": "",
    "model": "glm-4-flash",
    "workdir": "",
    "max_steps": 12,
    "step_timeout": 120,
    "shell_allow": True,
}

STATE_LOCK = threading.Lock()


# ---------------------------------------------------------------- 配置与状态
def load_config():
    cfg = dict(DEFAULT_CONFIG)
    if os.path.isfile(CONFIG_PATH):
        try:
            with open(CONFIG_PATH, encoding="utf-8") as f:
                cfg.update(json.load(f))
        except Exception as e:
            print(f"[warn] 配置读取失败，用默认值: {e}")
    cfg.setdefault("workdir", BASE_DIR)
    return cfg


def load_state():
    if os.path.isfile(STATE_PATH):
        try:
            with open(STATE_PATH, encoding="utf-8") as f:
                return json.load(f)
        except Exception:
            pass
    return {"tasks": {}, "schedules": {}}


def save_state(state):
    tmp = STATE_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(state, f, ensure_ascii=False, indent=2)
    os.replace(tmp, STATE_PATH)


# ---------------------------------------------------------------- 工具
def tool_run_command(cfg, args):
    cmd = (args.get("command") or "").strip()
    if not cmd:
        return "缺少 command"
    if not cfg.get("shell_allow", True):
        return "服务端已禁用 shell"
    timeout = int(args.get("timeout") or cfg.get("step_timeout", 120))
    try:
        p = subprocess.run(
            cmd, shell=True, cwd=cfg["workdir"], capture_output=True,
            timeout=timeout, text=True, encoding="utf-8", errors="replace",
        )
        out = (p.stdout or "") + (("\n[stderr]\n" + p.stderr) if p.stderr else "")
        out = out.strip()
        if len(out) > 8000:
            out = out[:8000] + "\n…（已截断）"
        return f"退出码 {p.returncode}\n{out}" if out else f"退出码 {p.returncode}（无输出）"
    except subprocess.TimeoutExpired:
        return f"超时 {timeout}s，已终止"
    except Exception as e:
        return f"执行失败: {e}"


def tool_read_file(cfg, args):
    path = (args.get("path") or "").strip()
    if not path:
        return "缺少 path"
    full = path if os.path.isabs(path) else os.path.join(cfg["workdir"], path)
    try:
        with open(full, encoding="utf-8", errors="replace") as f:
            data = f.read(20000)
        return data if data else "（空文件）"
    except Exception as e:
        return f"读取失败: {e}"


def tool_write_file(cfg, args):
    path = (args.get("path") or "").strip()
    content = args.get("content") or ""
    if not path:
        return "缺少 path"
    full = path if os.path.isabs(path) else os.path.join(cfg["workdir"], path)
    try:
        os.makedirs(os.path.dirname(full) or ".", exist_ok=True)
        with open(full, "w", encoding="utf-8") as f:
            f.write(content)
        return f"已写入 {full}（{len(content)} 字符）"
    except Exception as e:
        return f"写入失败: {e}"


def tool_list_dir(cfg, args):
    path = (args.get("path") or ".").strip()
    full = path if os.path.isabs(path) else os.path.join(cfg["workdir"], path)
    try:
        names = sorted(os.listdir(full))[:200]
        return "\n".join(names) if names else "（空目录）"
    except Exception as e:
        return f"列目录失败: {e}"


TOOLS = [
    {
        "type": "function",
        "function": {
            "name": "run_command",
            "description": "在本机执行一条 shell 命令，返回输出",
            "parameters": {
                "type": "object",
                "properties": {
                    "command": {"type": "string"},
                    "timeout": {"type": "integer"},
                },
                "required": ["command"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_file",
            "description": "读取一个文本文件",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
                "required": ["path"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "write_file",
            "description": "写入文件（覆盖）",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}, "content": {"type": "string"}},
                "required": ["path", "content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "list_dir",
            "description": "列出目录内容",
            "parameters": {
                "type": "object",
                "properties": {"path": {"type": "string"}},
            },
        },
    },
]

TOOL_IMPL = {
    "run_command": tool_run_command,
    "read_file": tool_read_file,
    "write_file": tool_write_file,
    "list_dir": tool_list_dir,
}

SYSTEM_PROMPT = """你是 OpenClaw，一个在本机自主执行长任务的 agent。

规则：
1. 先想清楚步骤，再动手；能用工具验证的必须验证，不要凭猜测下结论。
2. 需要跑命令、读写文件时，直接调用工具，不要问用户。
3. 每一步都简短说明你做了什么；任务完成时输出「## 完成」并给出结论。
4. 遇到无法继续的问题，输出「## 卡住」并说明缺什么。
5. 不要执行破坏性命令（格式化、删系统目录、改注册表）；不确定就跳过并说明。
"""


# ---------------------------------------------------------------- LLM 调用
def call_llm(cfg, messages, tools=True):
    url = cfg["baseUrl"].rstrip("/")
    if not url.endswith("/chat/completions"):
        if re.search(r"/v\d+$", url) or "/v1/" in url:
            url += "/chat/completions"
        else:
            url += "/v1/chat/completions"

    body = {"model": cfg["model"], "messages": messages, "temperature": 0.3}
    if tools:
        body["tools"] = TOOLS
        body["tool_choice"] = "auto"

    req = urllib.request.Request(
        url,
        data=json.dumps(body).encode("utf-8"),
        headers={
            "Content-Type": "application/json",
            "Authorization": "Bearer " + cfg["apiKey"],
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=90) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        return data["choices"][0]["message"]
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", "replace")[:500]
        raise RuntimeError(f"HTTP {e.code}: {detail}")
    except Exception as e:
        raise RuntimeError(f"请求失败: {e}")


# ---------------------------------------------------------------- 任务执行
def run_task(cfg, state, prompt, max_steps=None, source="manual"):
    task_id = uuid.uuid4().hex[:12]
    steps = int(max_steps or cfg.get("max_steps", 12))
    task = {
        "id": task_id,
        "prompt": prompt,
        "source": source,
        "created": datetime.now().isoformat(timespec="seconds"),
        "status": "running",
        "steps": [],
        "result": "",
    }
    with STATE_LOCK:
        state["tasks"][task_id] = task
        save_state(state)

    messages = [
        {"role": "system", "content": SYSTEM_PROMPT},
        {"role": "user", "content": prompt},
    ]
    os.makedirs(LOG_DIR, exist_ok=True)
    logfile = os.path.join(LOG_DIR, f"{task_id}.log")

    def log(line):
        with open(logfile, "a", encoding="utf-8") as f:
            f.write(line.rstrip() + "\n")

    log(f"# 任务 {task_id}\n{prompt}\n")

    try:
        for step in range(1, steps + 1):
            msg = call_llm(cfg, messages)
            calls = msg.get("tool_calls") or []
            content = (msg.get("content") or "").strip()

            if content:
                log(f"[{step}] {content}")
                task["steps"].append({"n": step, "say": content[:600]})
                with STATE_LOCK:
                    save_state(state)

            if not calls:
                task["result"] = content
                task["status"] = "done"
                break

            messages.append({"role": "assistant", "content": msg.get("content"),
                             "tool_calls": calls})
            for call in calls:
                fn = call["function"]["name"]
                try:
                    args = json.loads(call["function"].get("arguments") or "{}")
                except Exception:
                    args = {}
                impl = TOOL_IMPL.get(fn)
                out = impl(cfg, args) if impl else f"未知工具 {fn}"
                log(f"[{step}] {fn}({json.dumps(args, ensure_ascii=False)[:200]}) -> {out[:300]}")
                messages.append({
                    "role": "tool",
                    "tool_call_id": call.get("id"),
                    "content": out,
                })
                task["steps"].append({"n": step, "tool": fn, "out": out[:300]})
                with STATE_LOCK:
                    save_state(state)
        else:
            task["status"] = "timeout"
            task["result"] = f"达到最大步数 {steps}，未完成"

    except Exception as e:
        task["status"] = "failed"
        task["result"] = str(e)
        log("ERROR " + traceback.format_exc())

    task["finished"] = datetime.now().isoformat(timespec="seconds")
    with STATE_LOCK:
        save_state(state)
    log(f"\n# {task['status']}: {task['result'][:500]}")
    return task


# ---------------------------------------------------------------- cron
def cron_match(expr, now):
    """支持 * / 数字 / 逗号 / 步长，5 段：分 时 日 月 周"""
    parts = expr.split()
    if len(parts) != 5:
        return False
    fields = [now.minute, now.hour, now.day, now.month, now.isoweekday() % 7]
    ranges = [(0, 59), (0, 23), (1, 31), (1, 12), (0, 6)]

    def one(pat, val, lo, hi):
        for piece in pat.split(","):
            if piece == "*":
                return True
            if piece.startswith("*/"):
                try:
                    return val % int(piece[2:]) == 0
                except Exception:
                    return False
            if "-" in piece:
                a, b = piece.split("-", 1)
                try:
                    if int(a) <= val <= int(b):
                        return True
                except Exception:
                    pass
                continue
            try:
                if int(piece) == val:
                    return True
            except Exception:
                pass
        return False

    return all(one(p, v, *r) for p, v, r in zip(parts, fields, ranges))


def scheduler_loop(cfg, state):
    last_minute = None
    while True:
        now = datetime.now()
        key = now.strftime("%Y%m%d%H%M")
        if key != last_minute:
            last_minute = key
            due = []
            with STATE_LOCK:
                for sid, sch in state["schedules"].items():
                    if not sch.get("enabled", True):
                        continue
                    if cron_match(sch["cron"], now):
                        due.append(dict(sch))
            for sch in due:
                threading.Thread(
                    target=lambda s=sch: run_task(cfg, state, s["prompt"], source="cron"),
                    daemon=True,
                ).start()
                print(f"[cron] 触发 {sch['cron']} -> {sch['prompt'][:40]}")
        time.sleep(5)


# ---------------------------------------------------------------- HTTP
class Handler(BaseHTTPRequestHandler):
    cfg = None
    state = None

    def log_message(self, fmt, *args):
        pass

    def _send(self, code, payload):
        data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def _auth_ok(self):
        token = self.cfg.get("token") or ""
        if not token:
            return True
        got = self.headers.get("Authorization", "")
        return got == "Bearer " + token

    def _body(self):
        try:
            n = int(self.headers.get("Content-Length") or 0)
            return json.loads(self.rfile.read(n).decode("utf-8")) if n else {}
        except Exception:
            return {}

    def do_GET(self):
        if not self._auth_ok():
            return self._send(401, {"error": "unauthorized"})
        if self.path == "/health":
            return self._send(200, {
                "ok": True,
                "model": self.cfg["model"],
                "tasks": len(self.state["tasks"]),
                "schedules": len(self.state["schedules"]),
                "time": datetime.now().isoformat(timespec="seconds"),
            })
        if self.path == "/tasks":
            items = sorted(self.state["tasks"].values(),
                           key=lambda t: t["created"], reverse=True)[:50]
            return self._send(200, {"tasks": items})
        if self.path.startswith("/task/"):
            tid = self.path.split("/")[-1]
            t = self.state["tasks"].get(tid)
            return self._send(200, t) if t else self._send(404, {"error": "not found"})
        if self.path == "/schedule":
            return self._send(200, {"schedules": list(self.state["schedules"].values())})
        return self._send(404, {"error": "not found"})

    def do_POST(self):
        if not self._auth_ok():
            return self._send(401, {"error": "unauthorized"})
        body = self._body()
        if self.path == "/task":
            prompt = (body.get("prompt") or "").strip()
            if not prompt:
                return self._send(400, {"error": "prompt 不能为空"})
            t = run_task(self.cfg, self.state, prompt, body.get("max_steps"))
            return self._send(200, t)
        if self.path == "/schedule":
            cron = (body.get("cron") or "").strip()
            prompt = (body.get("prompt") or "").strip()
            if len(cron.split()) != 5 or not prompt:
                return self._send(400, {"error": "需要 5 段 cron 和非空 prompt"})
            sid = uuid.uuid4().hex[:8]
            self.state["schedules"][sid] = {
                "id": sid, "cron": cron, "prompt": prompt,
                "enabled": True,
                "created": datetime.now().isoformat(timespec="seconds"),
            }
            with STATE_LOCK:
                save_state(self.state)
            return self._send(200, self.state["schedules"][sid])
        return self._send(404, {"error": "not found"})

    def do_DELETE(self):
        if not self._auth_ok():
            return self._send(401, {"error": "unauthorized"})
        if self.path.startswith("/schedule/"):
            sid = self.path.split("/")[-1]
            with STATE_LOCK:
                self.state["schedules"].pop(sid, None)
                save_state(self.state)
            return self._send(200, {"ok": True})
        return self._send(404, {"error": "not found"})


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--host")
    ap.add_argument("--port", type=int)
    args = ap.parse_args()

    cfg = load_config()
    if args.host:
        cfg["host"] = args.host
    if args.port:
        cfg["port"] = args.port
    if not cfg.get("apiKey"):
        print("[warn] openclaw.json 里没有 apiKey，任务会失败")

    state = load_state()

    threading.Thread(target=scheduler_loop, args=(cfg, state), daemon=True).start()

    Handler.cfg = cfg
    Handler.state = state
    srv = ThreadingHTTPServer((cfg["host"], cfg["port"]), Handler)
    print(f"OpenClaw 已启动: http://{cfg['host']}:{cfg['port']}  model={cfg['model']}")
    print(f"工作目录: {cfg['workdir']}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止")


if __name__ == "__main__":
    main()
