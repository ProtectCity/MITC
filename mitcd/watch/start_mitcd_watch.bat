@echo off
chcp 936 >nul
rem mitcd-watch: independent java monitor for Minecraft loading (like Crash Assistant)
rem writes <gameDir>\mitcd\launch\status.json / events.jsonl / final-<session>.json
setlocal
set "HERE=%~dp0"
set "JAR=%HERE%mitcd_watch-0.2.0.jar"
for %%I in ("%HERE%..\..") do set "GAMEDIR=%%~fI"
if not exist "%JAR%" (
  echo missing jar: %JAR%
  exit /b 1
)
if defined JAVA_HOME (
  if exist "%JAVA_HOME%\bin\javaw.exe" (
    start "" "%JAVA_HOME%\bin\javaw.exe" -jar "%JAR%" --gameDir "%GAMEDIR%"
    goto started
  )
)
start "" javaw -jar "%JAR%" --gameDir "%GAMEDIR%"
:started
echo mitcd-watch started in background
echo status: %GAMEDIR%\mitcd\launch\status.json
endlocal
