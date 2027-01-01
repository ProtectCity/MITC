@echo off
chcp 936 >nul
rem stop mitcd-watch daemon using PID recorded in mitcd\launch\watch.lock
setlocal
set "LOCK=%~dp0..\..\mitcd\launch\watch.lock"
if not exist "%LOCK%" goto nolock
set /p LINE=<"%LOCK%"
for /f "tokens=1" %%a in ("%LINE%") do taskkill /PID %%a /F >nul 2>nul
echo mitcd-watch stopped
goto end
:nolock
echo no watch.lock - mitcd-watch is not running
:end
endlocal
