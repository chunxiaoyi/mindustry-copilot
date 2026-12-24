@echo off
cd /d "%~dp0"
where java >nul 2>nul
if errorlevel 1 (
  echo Java was not found. Please install 64-bit Java 17 or newer, then start this again.
  pause
  exit /b 1
)
if not exist Mindustry.jar (
  echo Mindustry.jar is missing. Put the 160.9 Mindustry.jar into this folder.
  pause
  exit /b 1
)
set "MINDUSTRY_DATA_DIR=%~dp0data"
java -jar Mindustry.jar
