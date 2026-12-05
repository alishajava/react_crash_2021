@echo off
rem 데모 웹앱 빌드: build.cmd "C:\경로\apache-tomcat-9.x\lib\servlet-api.jar"
rem 결과: build\sso-demo  -> Tomcat의 webapps 폴더에 복사
setlocal
if "%~1"=="" (
  echo usage: build.cmd "C:\path\to\apache-tomcat-9.x\lib\servlet-api.jar"
  exit /b 1
)
cd /d "%~dp0"
if exist build rmdir /s /q build
mkdir build\sso-demo\WEB-INF\classes
mkdir build\sso-demo\sso
xcopy /e /i /y webapp build\sso-demo >nul
copy /y ..\nexacro\userinfo.jsp build\sso-demo\sso\userinfo.jsp >nul
dir /s /b src\*.java > build\sources.txt
javac -encoding UTF-8 -cp "%~1" -d build\sso-demo\WEB-INF\classes @build\sources.txt
if errorlevel 1 exit /b 1
echo built: %cd%\build\sso-demo
