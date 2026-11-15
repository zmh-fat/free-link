# -*- coding: utf-8 -*-
"""配置与路径。

所有数据都存在 desktop/data/ 下，整个目录可以随便拷走。
"""
import json
import os
import threading

BASE_DIR = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DATA_DIR = os.path.join(BASE_DIR, "data")
WORKSPACE_DIR = os.path.join(DATA_DIR, "workspace")
WEB_DIR = os.path.join(BASE_DIR, "web")

CONFIG_FILE = os.path.join(DATA_DIR, "config.json")
SESSIONS_FILE = os.path.join(DATA_DIR, "sessions.json")
PLUGINS_FILE = os.path.join(DATA_DIR, "plugins.json")
COMPANY_FILE = os.path.join(DATA_DIR, "company.json")

_lock = threading.Lock()

DEFAULT_CONFIG = {
    "baseUrl": "",
    "apiKey": "",
    "model": "",
    "managerModel": "",      # 经理用的模型，留空则同 model
    "temperature": 0.7,
    "maxTokens": 4096,
    "extraHeaders": "",
    "workspace": "",         # 留空用默认 workspace 目录
    "lanAccess": False,      # 是否监听 0.0.0.0
    "token": "",             # 局域网访问令牌，留空则不需要
    "port": 8788,
}


def ensure_dirs():
    for d in (DATA_DIR, WORKSPACE_DIR):
        os.makedirs(d, exist_ok=True)


def _read_json(path, default):
    try:
        with open(path, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def _write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def load_config():
    cfg = dict(DEFAULT_CONFIG)
    cfg.update(_read_json(CONFIG_FILE, {}))
    return cfg


def save_config(patch):
    with _lock:
        cfg = load_config()
        cfg.update(patch or {})
        _write_json(CONFIG_FILE, cfg)
        return cfg


def workspace_dir():
    cfg = load_config()
    custom = (cfg.get("workspace") or "").strip()
    if custom and os.path.isdir(custom):
        return custom
    return WORKSPACE_DIR


def load_sessions():
    return _read_json(SESSIONS_FILE, [])


def save_sessions(items):
    _write_json(SESSIONS_FILE, items)


def load_plugins():
    return _read_json(PLUGINS_FILE, [])


def save_plugins(items):
    _write_json(PLUGINS_FILE, items)


def load_company():
    return _read_json(COMPANY_FILE, None)


def save_company(state):
    _write_json(COMPANY_FILE, state)
