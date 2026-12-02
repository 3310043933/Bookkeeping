@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\push-and-release.ps1" %*
set "PUSH_EXIT_CODE=%ERRORLEVEL%"
echo.
pause
endlocal & exit /b %PUSH_EXIT_CODE%
