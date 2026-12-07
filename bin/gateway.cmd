@echo off
setlocal
set "APP_HOME=%~dp0.."
if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
"%JAVA%" -Dfile.encoding=UTF-8 "-Dapp.home=%APP_HOME%" -cp "%APP_HOME%\lib\*" io.llmgw.cli.Main %*
exit /b %errorlevel%
