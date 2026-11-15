# -*- coding: utf-8 -*-
"""极简 MCP 客户端 + 插件管理。

MCP（Model Context Protocol）用 JSON-RPC 2.0，stdio 传输就是一行一个 JSON。
这里实现：握手 → tools/list → tools/call。够接常见的 MCP server 了。
"""
import json
import os
import subprocess
import threading
import time
import uuid

from . import config


class McpError(Exception):
    pass


class McpClient:
    """启动一个 MCP server 子进程，通过 stdio 对话。"""

    def __init__(self, command, cwd=None):
        self.command = command
        self.cwd = cwd
        self.proc = None
        self.tools = []
        self.server_info = {}
        self._id = 0
        self._lock = threading.Lock()
        self._pending = {}
        self._alive = False

    # ---------------------------------------------------------------- 生命周期

    def start(self, timeout=90):
        kwargs = {}
        if os.name == "nt":
            kwargs["creationflags"] = getattr(subprocess, "CREATE_NO_WINDOW", 0)
        self.proc = subprocess.Popen(
            self.command,
            shell=True,
            cwd=self.cwd,
            stdin=subprocess.PIPE,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
            encoding="utf-8",
            errors="replace",
            bufsize=1,
            **kwargs
        )
        self._alive = True
        threading.Thread(target=self._reader, daemon=True).start()
        threading.Thread(target=self._drain_err, daemon=True).start()

        info = self.request("initialize", {
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": {"name": "FreeNetDesk", "version": "1.0.0"},
        }, timeout=timeout)
        self.server_info = (info or {}).get("serverInfo") or {}
        self.notify("notifications/initialized", {})
        self.tools = self.list_tools()
        return self.server_info

    def close(self):
        self._alive = False
        try:
            if self.proc and self.proc.poll() is None:
                self.proc.terminate()
                try:
                    self.proc.wait(timeout=5)
                except Exception:
                    self.proc.kill()
        except Exception:
            pass

    @property
    def running(self):
        return self._alive and self.proc is not None and self.proc.poll() is None

    # ---------------------------------------------------------------- 收消息

    def _reader(self):
        while self._alive:
            try:
                line = self.proc.stdout.readline()
            except Exception:
                break
            if not line:
                break
            line = line.strip()
            if not line:
                continue
            try:
                msg = json.loads(line)
            except Exception:
                continue
            if isinstance(msg, dict) and "id" in msg and ("result" in msg or "error" in msg):
                with self._lock:
                    slot = self._pending.pop(msg["id"], None)
                if slot:
                    slot["result"] = msg
                    slot["event"].set()
        self._alive = False

    def _drain_err(self):
        while self._alive:
            try:
                if not self.proc.stderr.readline():
                    break
            except Exception:
                break

    # ---------------------------------------------------------------- 发消息

    def _write(self, obj):
        if not self.proc or self.proc.poll() is not None:
            raise McpError("插件进程已经不在了")
        self.proc.stdin.write(json.dumps(obj, ensure_ascii=False) + "\n")
        self.proc.stdin.flush()

    def notify(self, method, params=None):
        self._write({"jsonrpc": "2.0", "method": method, "params": params or {}})

    def request(self, method, params=None, timeout=30):
        with self._lock:
            self._id += 1
            rid = self._id
        slot = {"event": threading.Event(), "result": None}
        with self._lock:
            self._pending[rid] = slot
        self._write({"jsonrpc": "2.0", "id": rid, "method": method, "params": params or {}})
        if not slot["event"].wait(timeout):
            raise McpError("插件响应超时：%s" % method)
        msg = slot["result"] or {}
        if "error" in msg:
            raise McpError(str(msg["error"].get("message") or msg["error"]))
        return msg.get("result")

    # ---------------------------------------------------------------- 能力

    def list_tools(self):
        result = self.request("tools/list", {}, timeout=20) or {}
        return result.get("tools") or []

    def call_tool(self, name, arguments, timeout=60):
        result = self.request("tools/call", {"name": name, "arguments": arguments or {}}, timeout=timeout)
        return _flatten_content(result)


def _flatten_content(result):
    if not isinstance(result, dict):
        return str(result)
    if result.get("isError"):
        parts = result.get("content") or []
        return "插件报错：" + " ".join(str(p.get("text", "")) for p in parts)
    content = result.get("content")
    if isinstance(content, list):
        out = []
        for part in content:
            if isinstance(part, dict):
                if part.get("type") == "text":
                    out.append(part.get("text", ""))
                elif part.get("type") == "resource":
                    out.append(str(part.get("resource", {}).get("text", "")))
                else:
                    out.append(json.dumps(part, ensure_ascii=False)[:800])
            else:
                out.append(str(part))
        return "\n".join(x for x in out if x)
    if "structuredContent" in result:
        return json.dumps(result["structuredContent"], ensure_ascii=False)[:4000]
    return json.dumps(result, ensure_ascii=False)[:4000]


# ---------------------------------------------------------------------- 插件管理

MARKET = [
    {
        "id": "filesystem",
        "name": "文件系统",
        "desc": "读写本机指定目录（装好后填一个目录参数）",
        "command": "npx -y @modelcontextprotocol/server-filesystem .",
        "tags": ["文件"],
    },
    {
        "id": "memory",
        "name": "长期记忆",
        "desc": "用知识图谱给 AI 记住长期信息",
        "command": "npx -y @modelcontextprotocol/server-memory",
        "tags": ["记忆"],
    },
    {
        "id": "sequential",
        "name": "结构化思考",
        "desc": "把复杂问题拆成一步步推理",
        "command": "npx -y @modelcontextprotocol/server-sequential-thinking",
        "tags": ["推理"],
    },
    {
        "id": "fetch",
        "name": "网页抓取",
        "desc": "抓取网页并转成 Markdown 给模型读",
        "command": "npx -y @modelcontextprotocol/server-fetch",
        "tags": ["联网"],
    },
    {
        "id": "git",
        "name": "Git 仓库",
        "desc": "查看提交、diff、状态（需要本机有 git）",
        "command": "npx -y @modelcontextprotocol/server-git .",
        "tags": ["开发"],
    },
]


class PluginManager:

    def __init__(self):
        self.clients = {}          # id -> McpClient
        self.errors = {}           # id -> str
        self._lock = threading.Lock()

    # ---------------------------------------------------------------- 查询

    def installed(self):
        return config.load_plugins()

    def list(self):
        items = []
        for p in self.installed():
            c = self.clients.get(p["id"])
            tools = []
            if c and c.running:
                tools = [{"name": t.get("name"), "description": t.get("description", "")}
                         for t in c.tools]
            items.append({
                "id": p["id"],
                "name": p.get("name") or p["id"],
                "command": p.get("command", ""),
                "enabled": bool(p.get("enabled")),
                "running": bool(c and c.running),
                "tools": tools,
                "error": self.errors.get(p["id"], ""),
                "serverInfo": (c.server_info if c else {}),
            })
        return items

    def schemas(self):
        """把所有插件工具包装成 OpenAI function 定义。"""
        out = []
        for p in self.installed():
            if not p.get("enabled"):
                continue
            c = self.clients.get(p["id"])
            if not c or not c.running:
                continue
            for t in c.tools:
                out.append({
                    "type": "function",
                    "function": {
                        "name": "mcp__%s__%s" % (p["id"], t.get("name")),
                        "description": (t.get("description") or "")[:200],
                        "parameters": t.get("inputSchema") or {"type": "object", "properties": {}},
                    },
                })
        return out

    # ---------------------------------------------------------------- 启停

    def start(self, plugin):
        pid = plugin["id"]
        self.stop(pid)
        cmd = plugin.get("command", "").strip()
        if not cmd:
            self.errors[pid] = "没有填写启动命令"
            return
        client = McpClient(cmd, cwd=config.workspace_dir())
        try:
            client.start()
            self.clients[pid] = client
            self.errors.pop(pid, None)
        except Exception as e:
            client.close()
            self.errors[pid] = "%s: %s" % (type(e).__name__, e)

    def stop(self, pid):
        c = self.clients.pop(pid, None)
        if c:
            c.close()

    def start_enabled(self):
        for p in self.installed():
            if p.get("enabled"):
                self.start(p)

    def shutdown(self):
        for pid in list(self.clients.keys()):
            self.stop(pid)

    # ---------------------------------------------------------------- 增删

    def install(self, name, command, plugin_id=None):
        command = (command or "").strip()
        if not command:
            raise ValueError("启动命令不能为空")
        pid = (plugin_id or name or "plugin").strip().lower()
        pid = "".join(ch if ch.isalnum() or ch in "-_" else "_" for ch in pid)[:40]
        if not pid:
            pid = "p" + uuid.uuid4().hex[:6]
        items = self.installed()
        if any(p["id"] == pid for p in items):
            pid = pid + "-" + uuid.uuid4().hex[:4]
        entry = {
            "id": pid,
            "name": (name or pid).strip(),
            "command": command,
            "enabled": True,
            "installedAt": int(time.time()),
        }
        items.append(entry)
        config.save_plugins(items)
        # 后台启动：npx 第一次要下载包，可能要几十秒，别把请求卡住
        threading.Thread(target=self.start, args=(entry,), daemon=True).start()
        return entry

    def remove(self, pid):
        self.stop(pid)
        items = [p for p in self.installed() if p["id"] != pid]
        config.save_plugins(items)
        self.errors.pop(pid, None)

    def set_enabled(self, pid, enabled):
        items = self.installed()
        for p in items:
            if p["id"] == pid:
                p["enabled"] = bool(enabled)
        config.save_plugins(items)
        if enabled:
            target = [p for p in items if p["id"] == pid]
            if target:
                threading.Thread(target=self.start, args=(target[0],), daemon=True).start()
        else:
            self.stop(pid)

    # ---------------------------------------------------------------- 调用

    def call(self, tool_name, arguments):
        """tool_name 形如 mcp__<plugin>__<tool>"""
        parts = tool_name.split("__")
        if len(parts) < 3:
            raise McpError("不是插件工具：%s" % tool_name)
        pid = parts[1]
        tool = "__".join(parts[2:])
        c = self.clients.get(pid)
        if not c or not c.running:
            raise McpError("插件 %s 没在运行" % pid)
        return c.call_tool(tool, arguments)
