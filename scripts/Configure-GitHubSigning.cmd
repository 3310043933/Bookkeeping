@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Setup-GitHubSigning.ps1"
if errorlevel 1 pause
