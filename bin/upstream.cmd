@echo off
setlocal
if defined JAVA_HOME (set "JAVA=%JAVA_HOME%\bin\java.exe") else (set "JAVA=java")
"%JAVA%" -cp "%~dp0..\lib\*" io.llmgw.upstream.Main %*
exit /b %errorlevel%
