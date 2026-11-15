@echo off
chcp 65001 >nul
cd /d "%~dp0"
setlocal

set PY=
where python >nul 2>nul && set PY=python
if "%PY%"=="" (where py >nul 2>nul && set PY=py)

if "%PY%"=="" (
  echo.
  echo   没找到 Python。请先安装 Python 3.9 或更高版本：
  echo   https://www.python.org/downloads/
  echo   安装时记得勾选 "Add Python to PATH"。
  echo.
  pause
  exit /b 1
)

%PY% server.py %*
pause
