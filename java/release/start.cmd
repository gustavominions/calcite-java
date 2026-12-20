@echo off
setlocal
cd /d "%~dp0"
if not defined CALCITE_WORLD set "CALCITE_WORLD=world"
if not defined CALCITE_ASSETS set "CALCITE_ASSETS=assets"
if not defined CALCITE_HOST set "CALCITE_HOST=127.0.0.1"
if not defined CALCITE_PORT set "CALCITE_PORT=25565"
if not defined CALCITE_PLAYERS set "CALCITE_PLAYERS=20"
if defined JAVA_HOME (
  set "CALCITE_JAVA=%JAVA_HOME%\bin\java.exe"
) else (
  set "CALCITE_JAVA=java"
)
"%CALCITE_JAVA%" -jar calcite-java.jar --play --world "%CALCITE_WORLD%" --assets "%CALCITE_ASSETS%" --host "%CALCITE_HOST%" --port "%CALCITE_PORT%" --players "%CALCITE_PLAYERS%" %*
exit /b %errorlevel%
