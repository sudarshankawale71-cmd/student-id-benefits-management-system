@echo off
cd /d "%~dp0"

echo ==================================================
echo   Student ID Benefits Management System (Java)
echo ==================================================

where javac >nul 2>nul
if errorlevel 1 (
  echo [WARNING] 'javac' not found in PATH.
  echo Checking for pre-compiled classes in 'out'...
  if exist "out\sibms\Main.class" (
    echo Pre-compiled classes found! Launching server directly...
    goto run_app
  )
  echo Java JDK not found. Please install JDK 11 or newer from https://adoptium.net and try again.
  pause
  exit /b 1
)

if not exist out mkdir out
echo [1/2] Compiling Java classes in dependency order...
javac -encoding UTF-8 -d out -cp "lib\*" src\sibms\Config.java src\sibms\Auth.java src\sibms\Json.java src\sibms\StaticFiles.java src\sibms\Db.java src\sibms\Api.java src\sibms\Main.java
if errorlevel 1 (
  echo.
  echo [ERROR] Compilation failed.
  pause
  exit /b 1
)
echo [Compilation successful!]

:run_app
echo [2/2] Starting server...
java -cp "out;lib\*" sibms.Main
pause
