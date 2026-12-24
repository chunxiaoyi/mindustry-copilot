@echo off
set "MINDUSTRY_DATA_DIR=%~dp0data"
java -jar "%~dp0data\mods\claude-control.jar" %*
