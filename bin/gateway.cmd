@echo off
setlocal
for %%i in ("%~dp0..") do set "APP_HOME=%%~fi"
java -Dfile.encoding=UTF-8 "-Dapp.home=%APP_HOME%" -jar "%APP_HOME%\lib\gateway-cli-0.1.0-all.jar" %*
exit /b %ERRORLEVEL%
