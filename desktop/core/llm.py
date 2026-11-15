# -*- coding: utf-8 -*-
"""OpenAI 兼容接口的最小客户端：流式 / 非流式 / 工具调用。只用标准库。"""
import json
import urllib.error
import urllib.request


class LlmError(Exception):
    pass


def _endpoint(base):
    b = (base or "").strip().rstrip("/")
    if not b:
        raise LlmError("还没有配置模型接口地址")
    if b.endswith("/chat/completions"):
        return b
    if b.endswith("/v1") or "/v1/" in b:
        return b + "/chat/completions"
    return b + "/v1/chat/completions"


def _headers(cfg):
    h = {
        "Content-Type": "application/json",
        "Accept": "application/json",
    }
    key = (cfg.get("apiKey") or "").strip()
    if key:
        h["Authorization"] = "Bearer " + key
    extra = (cfg.get("extraHeaders") or "").strip()
    if extra:
        for line in extra.splitlines():
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            if ":" in line:
                k, v = line.split(":", 1)
                h[k.strip()] = v.strip()
    return h


def _payload(cfg, messages, tools, stream, model=None):
    body = {
        "model": model or cfg.get("model") or "",
        "messages": messages,
        "stream": stream,
    }
    if cfg.get("temperature") is not None:
        body["temperature"] = cfg.get("temperature")
    if cfg.get("maxTokens"):
        body["max_tokens"] = cfg.get("maxTokens")
    if tools:
        body["tools"] = tools
        body["tool_choice"] = "auto"
    return body


def _open(cfg, payload, timeout=180):
    data = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    req = urllib.request.Request(
        _endpoint(cfg.get("baseUrl")), data=data, headers=_headers(cfg), method="POST"
    )
    try:
        return urllib.request.urlopen(req, timeout=timeout)
    except urllib.error.HTTPError as e:
        raw = ""
        try:
            raw = e.read().decode("utf-8", "replace")
        except Exception:
            pass
        raise LlmError("请求失败 HTTP %s：%s" % (e.code, raw[:400]))
    except urllib.error.URLError as e:
        raise LlmError("连不上接口：%s" % e.reason)


def stream_chat(cfg, messages, tools=None, model=None, timeout=180):
    """逐段产出 {"delta": str} / {"reasoning": str} / {"tool_calls": [...]} / {"done": {...}}"""
    payload = _payload(cfg, messages, tools, True, model)
    resp = _open(cfg, payload, timeout)

    tool_calls = {}   # index -> {id, name, arguments}
    content_parts = []
    try:
        for raw in resp:
            line = raw.decode("utf-8", "replace").strip()
            if not line or not line.startswith("data:"):
                continue
            chunk = line[5:].strip()
            if chunk == "[DONE]":
                break
            try:
                obj = json.loads(chunk)
            except Exception:
                continue
            for choice in obj.get("choices") or []:
                delta = choice.get("delta") or {}
                if delta.get("content"):
                    content_parts.append(delta["content"])
                    yield {"delta": delta["content"]}
                if delta.get("reasoning_content"):
                    yield {"reasoning": delta["reasoning_content"]}
                for tc in delta.get("tool_calls") or []:
                    idx = tc.get("index", 0)
                    slot = tool_calls.setdefault(idx, {"id": "", "name": "", "arguments": ""})
                    if tc.get("id"):
                        slot["id"] = tc["id"]
                    fn = tc.get("function") or {}
                    if fn.get("name"):
                        slot["name"] += fn["name"]
                    if fn.get("arguments"):
                        slot["arguments"] += fn["arguments"]
    finally:
        try:
            resp.close()
        except Exception:
            pass

    calls = []
    for idx in sorted(tool_calls.keys()):
        slot = tool_calls[idx]
        if not slot["name"]:
            continue
        calls.append({
            "id": slot["id"] or ("call_%d" % idx),
            "type": "function",
            "function": {"name": slot["name"], "arguments": slot["arguments"] or "{}"},
        })
    yield {"done": {"content": "".join(content_parts), "tool_calls": calls}}


def chat_once(cfg, messages, tools=None, model=None, timeout=180):
    """非流式，返回 {"content": str, "tool_calls": [...]}"""
    payload = _payload(cfg, messages, tools, False, model)
    resp = _open(cfg, payload, timeout)
    try:
        raw = resp.read().decode("utf-8", "replace")
    finally:
        try:
            resp.close()
        except Exception:
            pass
    try:
        obj = json.loads(raw)
    except Exception:
        raise LlmError("返回不是合法 JSON：%s" % raw[:300])
    choices = obj.get("choices") or []
    if not choices:
        raise LlmError("接口没有返回 choices：%s" % raw[:300])
    msg = choices[0].get("message") or {}
    return {
        "content": msg.get("content") or "",
        "tool_calls": msg.get("tool_calls") or [],
    }


def list_models(cfg):
    base = (cfg.get("baseUrl") or "").strip().rstrip("/")
    if not base:
        raise LlmError("还没有配置接口地址")
    if base.endswith("/chat/completions"):
        base = base[: -len("/chat/completions")]
    url = base + "/models" if (base.endswith("/v1") or "/v1/" in base) else base + "/v1/models"
    req = urllib.request.Request(url, headers=_headers(cfg), method="GET")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            obj = json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        raise LlmError("获取模型列表失败 HTTP %s" % e.code)
    except Exception as e:
        raise LlmError("获取模型列表失败：%s" % e)
    out = []
    for m in obj.get("data") or []:
        mid = m.get("id")
        if mid:
            out.append(mid)
    return sorted(out)
