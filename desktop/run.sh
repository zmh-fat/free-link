#!/usr/bin/env sh
# Free net 工作台启动脚本（Linux / macOS）
cd "$(dirname "$0")" || exit 1

PY=python3
command -v $PY >/dev/null 2>&1 || PY=python
command -v $PY >/dev/null 2>&1 || {
  echo "没找到 python3，请先安装 Python 3.9+"
  exit 1
}

exec $PY server.py "$@"
