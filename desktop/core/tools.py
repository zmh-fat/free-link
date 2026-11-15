# -*- coding: utf-8 -*-
"""工作区文件工具。所有路径都限制在工作区目录内。"""
import os
import subprocess
import sys

from . import config

MAX_READ = 20000


def _root():
    r = os.path.realpath(config.workspace_dir())
    os.makedirs(r, exist_ok=True)
    return r


def _safe(rel):
    root = _root()
    rel = (rel or ".").replace("\\", "/").lstrip("/")
    target = os.path.realpath(os.path.join(root, rel))
    if target != root and not target.startswith(root + os.sep):
        raise PermissionError("路径越界：%s" % rel)
    return target, root


def _rel(path, root):
    if os.path.realpath(path) == root:
        return "."
    return os.path.relpath(path, root).replace(os.sep, "/")


# ---------------------------------------------------------------------- 工具实现

def list_files(path=".", depth=2):
    target, root = _safe(path)
    if not os.path.isdir(target):
        raise FileNotFoundError("目录不存在：%s" % path)
    lines = []
    base_depth = target.rstrip(os.sep).count(os.sep)

    def walk(d, level):
        if level > depth:
            return
        try:
            entries = sorted(os.listdir(d), key=lambda s: (not os.path.isdir(os.path.join(d, s)), s.lower()))
        except OSError:
            return
        for name in entries:
            if name.startswith(".") or name == "__pycache__":
                continue
            full = os.path.join(d, name)
            rel = _rel(full, root)
            if os.path.isdir(full):
                lines.append("%s/  [目录]" % rel)
                walk(full, level + 1)
            else:
                try:
                    size = os.path.getsize(full)
                except OSError:
                    size = 0
                lines.append("%s  %s" % (rel, _human(size)))
    walk(target, 1)
    if not lines:
        return "（空目录）"
    return "\n".join(lines[:400])


def read_file(path, max_chars=MAX_READ):
    target, root = _safe(path)
    if not os.path.isfile(target):
        raise FileNotFoundError("文件不存在：%s" % path)
    with open(target, "r", encoding="utf-8", errors="replace") as f:
        text = f.read(max_chars + 1)
    if len(text) > max_chars:
        text = text[:max_chars] + "\n\n…（已截断）"
    return text


def write_file(path, content):
    target, root = _safe(path)
    os.makedirs(os.path.dirname(target) or root, exist_ok=True)
    with open(target, "w", encoding="utf-8") as f:
        f.write(content or "")
    return "已写入 %s（%d 字）" % (_rel(target, root), len(content or ""))


def delete_file(path):
    target, root = _safe(path)
    if os.path.realpath(target) == root:
        raise PermissionError("不能删除工作区根目录")
    if os.path.isdir(target):
        os.rmdir(target)
    elif os.path.isfile(target):
        os.remove(target)
    else:
        raise FileNotFoundError("不存在：%s" % path)
    return "已删除 %s" % path


def make_dir(path):
    target, root = _safe(path)
    os.makedirs(target, exist_ok=True)
    return "已创建目录 %s" % _rel(target, root)


def run_command(command, timeout=60):
    cfg = config.load_config()
    if not cfg.get("allowShell"):
        raise PermissionError("还开着「允许执行命令」开关才能用它（设置里可以打开）")
    root = _root()
    try:
        proc = subprocess.run(
            command, shell=True, cwd=root, capture_output=True,
            timeout=timeout, text=True, encoding="utf-8", errors="replace",
        )
    except subprocess.TimeoutExpired:
        raise RuntimeError("命令超时（%ds）" % timeout)
    out = (proc.stdout or "")[:6000]
    err = (proc.stderr or "")[:2000]
    return "退出码 %s\n%s%s" % (proc.returncode, out, ("\n[stderr]\n" + err) if err else "")


def _human(n):
    for unit in ("B", "KB", "MB", "GB"):
        if n < 1024 or unit == "GB":
            return "%d %s" % (n, unit) if unit == "B" else "%.1f %s" % (n, unit)
        n /= 1024.0


# ---------------------------------------------------------------------- 给模型看的定义

SCHEMAS = [
    {
        "type": "function",
        "function": {
            "name": "list_files",
            "description": "列出工作区里的文件和目录",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string", "description": "相对路径，默认 ."},
                    "depth": {"type": "integer", "description": "递归层数，默认 2"},
                },
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "read_file",
            "description": "读取工作区里的一个文本文件",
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
            "description": "把内容写入工作区里的文件（覆盖）",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": {"type": "string"},
                    "content": {"type": "string"},
                },
                "required": ["path", "content"],
            },
        },
    },
    {
        "type": "function",
        "function": {
            "name": "make_dir",
            "description": "在工作区里创建目录",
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
            "name": "delete_file",
            "description": "删除工作区里的文件或空目录",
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
            "name": "run_command",
            "description": "在工作区目录里执行一条 shell 命令（需先在设置里打开开关）",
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
]

IMPL = {
    "list_files": lambda a: list_files(a.get("path", "."), int(a.get("depth", 2))),
    "read_file": lambda a: read_file(a.get("path", ""), int(a.get("max_chars", MAX_READ))),
    "write_file": lambda a: write_file(a.get("path", ""), a.get("content", "")),
    "make_dir": lambda a: make_dir(a.get("path", "")),
    "delete_file": lambda a: delete_file(a.get("path", "")),
    "run_command": lambda a: run_command(a.get("command", ""), int(a.get("timeout", 60))),
}
