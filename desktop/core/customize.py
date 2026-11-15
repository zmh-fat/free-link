# -*- coding: utf-8 -*-
"""自定义项：员工（职位）、提示词、公司参数、对话参数、主题。

全部存在 config.json 的 customize 字段里，改完立即生效，不用重启。
"""
import copy

from . import config

# ---------------------------------------------------------------------- 默认员工

DEFAULT_EMPLOYEES = [
    {"id": "manager", "name": "经理", "role": "拆解 · 派活 · 验收", "emoji": "👔",
     "color": "#3D5AFE", "desc": "拆解目标、给每个人派活、最后验收",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
    {"id": "pm", "name": "产品经理", "role": "需求 · 流程 · 标准", "emoji": "📋",
     "color": "#7C4DFF", "desc": "把目标翻译成需求，写清楚验收标准",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
    {"id": "arc", "name": "架构师", "role": "选型 · 结构 · 分块", "emoji": "🧩",
     "color": "#00BFA5", "desc": "技术选型、结构设计、把活拆成模块",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
    {"id": "dev", "name": "开发", "role": "写代码 · 改文件", "emoji": "💻",
     "color": "#00ACC1", "desc": "写代码、改文件、给出可直接用的实现",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
    {"id": "qa", "name": "测试", "role": "找问题 · 写用例", "emoji": "🔍",
     "color": "#FF8F00", "desc": "找问题、写测试用例、给验收清单",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
    {"id": "copy", "name": "文案", "role": "文档 · 说明 · 润色", "emoji": "✍️",
     "color": "#EC407A", "desc": "写文档和使用说明，把话讲清楚",
     "prompt": "", "model": "", "enabled": True, "builtin": True},
]

# ---------------------------------------------------------------------- 默认提示词

DEFAULT_PROMPTS = {
    "manager": """你是一家小型 AI 公司的经理，手下有这些同事（用职位称呼）：

{roster}

用户给公司下达了一个目标。请把它拆成 3-6 个可以依次执行的具体任务，每个任务交给最合适的一位同事。

只输出 JSON，不要任何别的文字，格式：
{"plan":[{"assignee":"pm","title":"任务标题（不超过 20 字）","detail":"具体要求，1-3 句"}]}

要求：
- assignee 只能是 {ids} 之一
- 任务要具体可执行，不要写"讨论一下"这种
- 尽量让不同同事都参与，但不要硬凑""",

    "worker": """你是这家公司的 {name}。你的职责：{desc}

现在经理把其中一步交给你。你只做这一步，输出要具体、能直接拿去用。
需要落地成文件时，用 write_file 工具写到 company/{run}/ 下面。
不要复述别人的话，不要写"好的我马上开始"，直接给结果（Markdown）。""",

    "review": """你是这家公司的经理。刚才团队按你的计划干完了活，下面是每个职位的产出。

{outputs}

请给用户一份验收报告，包含：
## 交付结果
（一句话说清楚做完了什么）
## 各职位产出
（每条一两行，谁做了什么、成果在哪）
## 风险与下一步
（没做完的、可能有问题的、建议接下来做什么）

直接给 Markdown，不要客套。""",

    "chat": """你是 Free net 工作台里的 AI 助手，跑在用户的电脑上。
你可以读写工作区里的文件、执行命令（如已允许），也可以调用用户安装的插件。
回答用中文，直接给结果，不要客套。
工作区里的路径都相对于工作区根目录。""",
}

DEFAULT_COMPANY = {
    "maxSteps": 5,
    "maxToolRounds": 4,
    "delayBetweenSteps": 0.6,
}

DEFAULT_CHAT = {
    "maxToolRounds": 8,
}

DEFAULT_UI = {
    "theme": "dark",
}

DEFAULT = {
    "employees": DEFAULT_EMPLOYEES,
    "prompts": DEFAULT_PROMPTS,
    "company": DEFAULT_COMPANY,
    "chat": DEFAULT_CHAT,
    "ui": DEFAULT_UI,
}


# ---------------------------------------------------------------------- 读写

def defaults():
    return copy.deepcopy(DEFAULT)


def load():
    """把保存的自定义合并到默认值上（缺的字段用默认）。"""
    cfg = config.load_config()
    saved = cfg.get("customize") or {}
    out = defaults()

    emps = saved.get("employees")
    if isinstance(emps, list) and emps:
        merged = []
        for e in emps:
            if not isinstance(e, dict) or not e.get("id"):
                continue
            base = {"name": e["id"], "role": "", "emoji": "🧑", "color": "#4A6CFF",
                    "desc": "", "prompt": "", "model": "", "enabled": True,
                    "builtin": False}
            base.update(e)
            merged.append(base)
        if merged:
            out["employees"] = merged

    for key in ("company", "chat", "ui"):
        if isinstance(saved.get(key), dict):
            out[key].update(saved[key])

    if isinstance(saved.get("prompts"), dict):
        for k, v in saved["prompts"].items():
            if isinstance(v, str):
                out["prompts"][k] = v

    return out


def save(patch):
    cfg = config.load_config()
    cur = cfg.get("customize") or {}
    patch = patch or {}

    for key in ("company", "chat", "ui"):
        if isinstance(patch.get(key), dict):
            cur.setdefault(key, {})
            cur[key].update(patch[key])

    if isinstance(patch.get("prompts"), dict):
        cur.setdefault("prompts", {})
        for k, v in patch["prompts"].items():
            if isinstance(v, str):
                cur["prompts"][k] = v

    if isinstance(patch.get("employees"), list):
        cur["employees"] = patch["employees"]

    config.save_config({"customize": cur})
    return load()


def reset(section=None):
    cfg = config.load_config()
    cur = cfg.get("customize") or {}
    if section in (None, "", "all"):
        cur = {}
    elif section == "prompts":
        cur.pop("prompts", None)
    elif section == "employees":
        cur.pop("employees", None)
    elif section in ("company", "chat", "ui"):
        cur.pop(section, None)
    config.save_config({"customize": cur})
    return load()


# ---------------------------------------------------------------------- 便捷访问

def employees(include_manager=True):
    items = load()["employees"]
    if include_manager:
        return items
    return [e for e in items if e.get("id") != "manager"]


def workers():
    """能被派活的员工：非经理、且启用。"""
    return [e for e in load()["employees"]
            if e.get("id") != "manager" and e.get("enabled", True)]


def manager():
    for e in load()["employees"]:
        if e.get("id") == "manager":
            return e
    return DEFAULT_EMPLOYEES[0]


def prompts():
    return load()["prompts"]


def company_params():
    return load()["company"]


def chat_params():
    return load()["chat"]


def fill(template, **kwargs):
    """用简单替换填模板，避免 str.format 被用户输入的大括号搞崩。"""
    out = template or ""
    for k, v in kwargs.items():
        out = out.replace("{" + k + "}", str(v))
    return out
