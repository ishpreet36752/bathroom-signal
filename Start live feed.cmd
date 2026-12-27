@echo off
cd /d "%~dp0receiver"
node receiver.cjs
if errorlevel 1 pause
