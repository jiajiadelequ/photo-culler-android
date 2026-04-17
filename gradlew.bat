@echo off
setlocal

set GRADLE_BIN=%USERPROFILE%\.gradle\wrapper\dists\gradle-8.4-bin\1w5dpkrfk8irigvoxmyhowfim\gradle-8.4\bin\gradle.bat

if not exist "%GRADLE_BIN%" (
  echo Cached Gradle 8.4 was not found at:
  echo %GRADLE_BIN%
  exit /b 1
)

"%GRADLE_BIN%" %*
