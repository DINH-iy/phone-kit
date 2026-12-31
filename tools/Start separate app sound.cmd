@echo off
rem Starts the part of Phone Kit that sends the sound of some apps to another speaker.
rem Only for when Phone Kit can't start it by itself, for example without Wi-Fi. Connect the phone with its cable first.
setlocal
set "ADB=%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe"
if not exist "%ADB%" echo The program adb is not on this PC. & goto end
set "PHONE=%~1"
if not defined PHONE for /f "skip=1 tokens=1,2" %%a in ('call "%ADB%" devices') do if "%%b"=="device" echo %%a| findstr /b "emulator-" >nul || set "PHONE=%%a"
if not defined PHONE echo No phone found. Connect it, unlock it and allow USB debugging. Then try again. & goto end
set "APK="
for /f "tokens=2 delims=:" %%a in ('call "%ADB%" -s %PHONE% shell pm path nl.phonekit') do if not defined APK set "APK=%%a"
if not defined APK echo Phone Kit is not on this phone. & goto end
"%ADB%" -s %PHONE% shell "CLASSPATH=%APK% app_process / nl.phonekit.SoundHelper start"
:end
if "%~1"=="" pause
