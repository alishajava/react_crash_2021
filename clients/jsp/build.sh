#!/bin/sh
# 데모 웹앱 빌드: ./build.sh <servlet-api.jar 경로>   (Tomcat 9: <CATALINA_HOME>/lib/servlet-api.jar)
# 결과: build/sso-demo  -> Tomcat의 webapps 폴더에 복사
set -e
SERVLET_API="${1:?usage: build.sh <servlet-api.jar>}"
cd "$(dirname "$0")"
rm -rf build
mkdir -p build/sso-demo/WEB-INF/classes build/sso-demo/sso
cp -R webapp/. build/sso-demo/
cp ../nexacro/userinfo.jsp build/sso-demo/sso/userinfo.jsp
find src -name '*.java' > build/sources.txt
javac -encoding UTF-8 -cp "$SERVLET_API" -d build/sso-demo/WEB-INF/classes @build/sources.txt
echo "built: $(pwd)/build/sso-demo"
