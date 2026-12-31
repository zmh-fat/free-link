@echo off
chcp 65001 >nul
cd /d "%~dp0"
curl -s -m 2 -o nul http://127.0.0.1:8788/api/status
if errorlevel 1 (
  start "Free net 电脑端" /min cmd /c "python server.py"
  timeout /t 3 /nobreak >nul
)
start "" "http://127.0.0.1:8788"