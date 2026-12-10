@echo off
setlocal enabledelayedexpansion

echo ========================================================
echo   XianStream - One-Click Automatic Setup ^& APK Builder
echo ========================================================

:: 1. Auto-detect Android SDK if ANDROID_HOME is not set
if "%ANDROID_HOME%"=="" (
    if exist "%LOCALAPPDATA%\Android\Sdk" (
        set "ANDROID_HOME=%LOCALAPPDATA%\Android\Sdk"
        echo [OK] Auto-detected Android SDK at !ANDROID_HOME!
    ) else (
        echo [!] Android SDK not found in %%LOCALAPPDATA%%\Android\Sdk.
        echo     Install Android Studio once OR push this repo to GitHub to auto-build the APK via GitHub Actions!
        pause
        exit /b 1
    )
)

:: 2. Write local.properties automatically
set "ESC_SDK=%ANDROID_HOME:\=\\%"
echo sdk.dir=%ESC_SDK%> local.properties
echo [OK] Generated local.properties

:: 3. Check Java
java -version >nul 2>&1
if errorlevel 1 (
    echo [!] Java 17+ not found on PATH. Please install JDK 17 or run from Android Studio Terminal.
    pause
    exit /b 1
)

:: 4. Build Debug APK
echo [*] Building XianStream Debug APK...
call gradlew.bat :app:assembleDebug
if errorlevel 1 (
    echo [!] Build failed. Check the Gradle output above.
    pause
    exit /b 1
)

:: 5. Copy finished APK to root folder
for %%F in (app\build\outputs\apk\debug\*.apk) do (
    copy /Y "%%F" "XianStream-debug.apk" >nul
    echo.
    echo [SUCCESS] Built XianStream-debug.apk! Transfer it to your Android phone and install.
)
pause
