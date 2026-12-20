@echo off
chcp 65001 >nul
cd /d "%~dp0"

if not exist src\com\team\studymate\Main.java (
  echo [ERROR] Cannot find src\com\team\studymate\Main.java
  exit /b 1
)

set "LIBCP=lib\sqlite-jdbc-3.45.3.0.jar;lib\slf4j-api-1.7.36.jar;lib\slf4j-nop-1.7.36.jar"
if not exist lib\sqlite-jdbc-3.45.3.0.jar (
  echo [ERROR] Missing SQLite driver in lib folder.
  exit /b 1
)

if exist out rd /s /q out
mkdir out

dir /s /b src\*.java > .sources.txt
javac -encoding UTF-8 -cp "%LIBCP%" -d out @.sources.txt
if errorlevel 1 (
  del .sources.txt
  echo [FAIL] Compilation failed. Check the error messages above.
  exit /b 1
)
del .sources.txt

echo [OK] Compiled successfully. Output folder: out
echo [OK] Next step: run.bat
