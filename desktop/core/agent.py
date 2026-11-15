# -*- coding: utf-8 -*-
"""智能体循环：给模型一组工具，让它自己决定调用，直到给出最终回答。"""
import json

from . import llm, tools


def build_toolset(plugin_manager):
    """本地工作区工具 + 已启用的 MCP 插件工具。"""
    schemas = list(tools.SCHEMAS) + plugin_manager.schemas()

    def impl(name, args):
        if name.startswith("mcp__"):
            return plugin_manager.call(name, args)
        fn = tools.IMPL.get(name)
        if not fn:
            raise ValueError("没有这个工具：%s" % name)
        return fn(args or {})

    return schemas, impl


def run_agent(cfg, messages, schemas, impl, model=None, max_rounds=6, on_event=None):
    """返回 (最终文本, 工具调用记录)。"""
    msgs = list(messages)
    transcript = []

    for _round in range(max_rounds):
        content = ""
        calls = []
        for ev in llm.stream_chat(cfg, msgs, schemas, model):
            if "delta" in ev:
                content += ev["delta"]
                if on_event:
                    on_event({"type": "delta", "text": ev["delta"]})
            elif "reasoning" in ev:
                if on_event:
                    on_event({"type": "reasoning", "text": ev["reasoning"]})
            elif "done" in ev:
                content = ev["done"]["content"] or content
                calls = ev["done"]["tool_calls"]

        if not calls:
            return content, transcript

        msgs.append({"role": "assistant", "content": content or None, "tool_calls": calls})
        for c in calls:
            fn = c.get("function") or {}
            name = fn.get("name") or ""
            raw = fn.get("arguments") or "{}"
            try:
                args = json.loads(raw)
            except Exception:
                args = {}
            if on_event:
                on_event({"type": "tool", "phase": "start", "name": name, "args": args})
            try:
                result = impl(name, args)
                ok = True
            except Exception as e:
                result = "错误：%s" % e
                ok = False
            text = str(result)
            if on_event:
                on_event({"type": "tool", "phase": "end", "name": name,
                          "args": args, "result": text[:1500], "ok": ok})
            transcript.append({"name": name, "args": args, "result": text[:1500], "ok": ok})
            msgs.append({"role": "tool", "tool_call_id": c.get("id"), "content": text[:8000]})

    return "（工具调用轮数用完了，先停在这里）", transcript
