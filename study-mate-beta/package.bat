@echo off
chcp 65001 >nul
cd /d "%~dp0"

if not exist out\com\team\studymate\Main.class (
  echo [INFO] Build output not found, compiling first...
  call build.bat
  if errorlevel 1 exit /b 1
)

> manifest.mf echo Manifest-Version: 1.0
>>manifest.mf echo Main-Class: com.team.studymate.Main
>>manifest.mf echo Class-Path: lib/sqlite-jdbc-3.45.3.0.jar lib/slf4j-api-1.7.36.jar lib/slf4j-nop-1.7.36.jar
>>manifest.mf echo.

if exist study-mate.jar del study-mate.jar
jar --create --file study-mate.jar --manifest manifest.mf -C out .
if errorlevel 1 (
  del manifest.mf
  echo [FAIL] Failed to create jar.
  exit /b 1
)
del manifest.mf

echo [OK] Created study-mate.jar
echo [OK] Keep the lib folder next to the jar, then run: java -jar study-mate.jar
