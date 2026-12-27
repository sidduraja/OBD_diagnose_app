@echo off
cd /d "%~dp0"
echo Starting OBD Telemetry Cloud ML API (Guest Mode) on http://0.0.0.0:8000 ...
".\engine\.venv\Scripts\uvicorn.exe" engine.api.server:app --host 0.0.0.0 --port 8000
pause
