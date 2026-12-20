@echo off
chcp 936 >nul 2>&1
cd /d "%~dp0.."

set "LIBCP=lib\sqlite-jdbc-3.45.3.0.jar;lib\slf4j-api-1.7.36.jar;lib\slf4j-nop-1.7.36.jar"
set "LOG=test-output.txt"
set "RESULT=1"

if not exist out\com\team\studymate\Main.class (
  echo [INFO] Build output not found, compiling first...
  call build.bat
  set "BUILDCODE=%ERRORLEVEL%"
  chcp 936 >nul 2>&1
  if not "%BUILDCODE%"=="0" goto :finish
)

javac -encoding UTF-8 -cp "out;%LIBCP%" -d out tests\TestRunner.java
if errorlevel 1 (
  echo [FAIL] Test runner compilation failed.
  goto :finish
)

java -Dfile.encoding=GBK -Dstdout.encoding=GBK -Dstderr.encoding=GBK -cp "out;%LIBCP%" com.team.studymate.tests.TestRunner > "%LOG%" 2>&1
set "CODE=%ERRORLEVEL%"
type "%LOG%"
if not "%CODE%"=="0" goto :finish

echo [OK] All tests passed.
echo [OK] Output saved to: %LOG%
set "RESULT=0"

:finish
echo.
if "%RESULT%"=="0" (
  echo 测试完成，窗口保持打开；按任意键关闭。
) else (
  echo 测试未通过，窗口保持打开；上方是完整输出，按任意键关闭。
)
if /i "%~1"=="--no-pause" exit /b %RESULT%
pause >nul
exit /b %RESULT%
