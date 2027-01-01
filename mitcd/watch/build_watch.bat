@echo off
chcp 936 >nul
rem build mitcd_watch.jar using JDK 21 javac/jar
cd /d "%~dp0"
if not exist build\classes mkdir build\classes
if not exist build\libs mkdir build\libs
javac -encoding UTF-8 -d build\classes src\com\mitc\debug\watch\MitcdWatch.java
if errorlevel 1 exit /b 1
jar --create --file build\libs\mitcd_watch-0.2.0.jar --main-class com.mitc.debug.watch.MitcdWatch -C build\classes .
if errorlevel 1 exit /b 1
echo built build\libs\mitcd_watch-0.2.0.jar
