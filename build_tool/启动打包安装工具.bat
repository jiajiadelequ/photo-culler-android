@echo off
setlocal

cd /d "%~dp0"

where python >nul 2>nul
if not errorlevel 1 goto run_python

echo Python was not found.
pause
exit /b 1

:run_python
python android_build_tool.py
if errorlevel 1 pause
exit /b %errorlevel%
