@echo off
setlocal
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Measure-RaceLogger.ps1" -Mode Baseline
set "measure_exit=%ERRORLEVEL%"
echo.
pause
exit /b %measure_exit%
