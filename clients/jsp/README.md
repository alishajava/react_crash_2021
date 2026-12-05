# JSP / 서블릿

1. `src/com/example/sso/*.java`를 컴파일해서(Java 8 이상, Servlet 3/4 API) `WEB-INF/classes`에 넣거나
   jar로 만들어 `WEB-INF/lib`에 넣습니다. Tomcat 10 이상(Jakarta)이면 `SsoFilter.java`의 `javax.servlet`을
   `jakarta.servlet`으로 바꿉니다.
2. `web.xml.snippet`의 필터를 `WEB-INF/web.xml`에 추가하고
   `ssoBaseUrl`, `appBaseUrl`, 비밀값(환경변수 `SSO_CLIENT_SECRET` 또는 init-param `clientSecret`)을 설정합니다.
3. 어떤 JSP/서블릿에서든 사용자 정보를 읽을 수 있습니다:
   `Map<String,String> user = (Map<String,String>) session.getAttribute("SSO_USER");`
   키: `id`, `email`, `name`, `employeeId`, `department`, `title`, `manager`, `groups`(쉼표로 구분).
   예제는 `webapp/me.jsp`(값을 HTML 이스케이프해서 출력)와 `webapp/logout.jsp`를 보세요.
4. SSO 서버에서: 이 앱의 origin을 `ALLOWED_RETURN_ORIGINS`에 추가하고 같은 `SSO_CLIENT_SECRET`을 설정합니다.

## 데모로 시험하기 (Tomcat 9)

Tomcat 9(`javax.servlet`)를 씁니다. Tomcat 10 이상은 `jakarta`라서 `SsoFilter.java`의 import를 바꿔야 합니다.

1. Tomcat 9 zip을 받아 압축을 풉니다(예: `C:\tomcat`). `JAVA_HOME`에 JDK가 설정되어 있어야 합니다.
2. `C:\tomcat\conf\server.xml`에서 `<Connector port="8080"`를 **`8081`**로 바꿉니다(가짜 IdP가 8080을 씁니다).
3. 이 폴더(`clients\jsp`)에서 빌드합니다(JDK의 `javac` 필요).
   ```
   build.cmd "C:\tomcat\lib\servlet-api.jar"
   ```
   리눅스/맥은 `./build.sh /경로/lib/servlet-api.jar`.
4. 결과 폴더 `build\sso-demo`를 `C:\tomcat\webapps\sso-demo`로 복사합니다.
5. 비밀값(SSO 서버 `.env`의 `SSO_CLIENT_SECRET`과 같은 값)과 `CATALINA_HOME`을 설정하고 Tomcat을 실행합니다.
   `catalina.bat`은 `CATALINA_HOME`이 없으면 스크립트 위치가 아니라 **현재 폴더**로 추측하므로, 직접 지정하거나
   `bin` 폴더에서 실행해야 합니다(그렇지 않으면 "The CATALINA_HOME environment variable is not defined correctly" 오류).
   명령 프롬프트(cmd):
   ```
   set CATALINA_HOME=C:\tomcat
   set SSO_CLIENT_SECRET=dev-secret-change-me
   C:\tomcat\bin\catalina.bat run
   ```
   PowerShell:
   ```
   $env:CATALINA_HOME="C:\tomcat"
   $env:SSO_CLIENT_SECRET="dev-secret-change-me"
   C:\tomcat\bin\catalina.bat run
   ```
6. `http://localhost:8081/sso-demo/me.jsp`에 접속하면 가짜 IdP로 이동하고, 사용자를 고르면 `me.jsp`로 돌아옵니다.
   넥사크로용 XML은 로그인한 브라우저에서 `http://localhost:8081/sso-demo/sso/userinfo.jsp`로 확인합니다.

`webapp/WEB-INF/web.xml`이 데모 설정입니다(`ssoBaseUrl`, `appBaseUrl`). 실제 앱에는 `web.xml.snippet`의 필터를 추가하세요.

`SsoFilter` 동작:
- 로그인된 상태(세션에 `SSO_USER`가 있음) → 그대로 통과합니다.
- 세션이 없는 `GET` → SSO 로그인으로 리다이렉트합니다. 돌아올 때 받은 티켓을 서버끼리 검증하고,
  기존 세션은 폐기(세션 고정 공격 방지)한 뒤 새 세션을 만들고, 티켓이 없는 깨끗한 URL로 다시 이동시킵니다.
- 세션이 없는 `POST` / Ajax → 리다이렉트하지 않고 **401**을 돌려줍니다(트랜잭션이 로그인 HTML을 받지 않도록).
- `appBaseUrl`은 설정에 고정되어 있고, 돌아올 주소를 만들 때 `Host` 헤더는 쓰지 않습니다.
- SSO 서버가 응답하지 않으면 **502**입니다. SSO 서버가 사설 인증서를 쓰면 그 CA를 JVM 트러스트스토어에 등록하세요.
- 로그아웃(`logout.jsp`)은 이 앱의 세션만 끊습니다. 통합 로그아웃(SLO)은 구현되어 있지 않습니다.

테스트: `cd server && npm test` (Java 클라이언트를 실제 서버에 대해 실행합니다. 필터 테스트는
`SERVLET_API_JAR=/경로/javax.servlet-api-4.0.1.jar`을 지정하면 실행됩니다).
