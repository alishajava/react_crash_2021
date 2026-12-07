# Keycloak을 IdP로 쓰기 (로그인 화면 제공)

Keycloak은 오픈소스 로그인 서버입니다. 이 프로젝트의 SSO 서버는 SAML 2.0으로 IdP에 연결되므로,
개발용 가짜 IdP(`npm run dev-idp`) 대신 Keycloak을 붙일 수 있습니다. 코드는 바꾸지 않고 설정만 바꿉니다.

> 이 저장소의 Linux 환경에서 Keycloak 26.0.7 + 이 문서의 설정으로 로그인, 이름·사번·부서·직급·그룹 전달까지 확인했습니다.
> Windows 명령은 직접 실행해 보지 못했습니다. 막히면 화면을 알려 주세요.

## 1. 준비

- **Java 17 이상** (Keycloak용). Tomcat 9용 Java 8과 달라도 됩니다. `java -version` 으로 확인하세요.
- [Keycloak 26.0.x ZIP](https://github.com/keycloak/keycloak/releases) 을 받아 `C:\keycloak` 에 풉니다. (이하 `C:\keycloak\keycloak-26.0.7`)
- 포트: Keycloak `8180` (개발용 IdP 8080, Tomcat 8081과 겹치지 않음)

## 2. 미리 만든 설정(realm) 불러오기

> 이미 예전 설정을 불러왔다면: Keycloak 을 끄고 `C:\keycloak\keycloak-26.0.7\data\h2` 폴더를 지운 뒤 아래를 다시 하세요(로그아웃 연동 설정이 추가되었습니다). 그 뒤 3번의 메타데이터도 **다시 내려받고** SSO 서버를 재시작해야 합니다(서명 키가 새로 생성됩니다).

저장소의 `keycloak\realm-sso-demo.json` 에 다음이 들어 있습니다.
- 사용자 `hong` / `hong1234` (홍길동, 개발팀 팀장, 그룹 Employees·Admins)
- 사용자 `kim` / `kim1234` (김영희, 인사팀 대리, 그룹 Employees)
- 우리 SSO 서버용 SAML 클라이언트 (`http://localhost:3000`)

```
mkdir C:\keycloak\keycloak-26.0.7\data\import
copy keycloak\realm-sso-demo.json C:\keycloak\keycloak-26.0.7\data\import\
cd C:\keycloak\keycloak-26.0.7
set KC_BOOTSTRAP_ADMIN_USERNAME=admin
set KC_BOOTSTRAP_ADMIN_PASSWORD=admin
bin\kc.bat start-dev --http-port=8180 --import-realm
```

`Keycloak ... started` 와 `Realm 'sso-demo' imported` 가 보이면 됩니다. 창은 켜 둡니다.
관리 화면: http://localhost:8180 (admin / admin). 개발용 설정이니 운영에서는 쓰지 마세요.

## 3. SSO 서버 연결

IdP 정보 파일(메타데이터)을 내려받습니다 (새 cmd 창):

```
curl.exe -o C:\keycloak\idp-metadata.xml http://localhost:8180/realms/sso-demo/protocol/saml/descriptor
```

`server\.env` 에서 **기존 개발용 IdP 줄(`SAML_ENTRY_POINT`, `SAML_IDP_CERT`)을 지우거나 `#`로 주석 처리**하고 아래를 추가합니다.

```
SAML_IDP_METADATA_FILE=C:\keycloak\idp-metadata.xml
APP_URL=http://localhost:3000
SESSION_SECRET=dev-secret-change-me
```

SSO 서버를 다시 시작(`npm start`)하면 시작 로그의 `IdP SSO URL` 이 `http://localhost:8180/realms/sso-demo/protocol/saml` 로 나옵니다.
(`SAML_IDP_METADATA_FILE` 은 같이 적힌 `SAML_ENTRY_POINT`/`SAML_IDP_CERT` 가 있으면 그 값을 우선하므로 반드시 위 줄들을 정리하세요.)

## 4. 확인

1. 브라우저에서 `http://localhost:3000/saml/login` 을 엽니다. (React를 쓰면 `npm start` 후 `http://localhost:3000` 의 로그인 버튼)
2. Keycloak 로그인 화면에서 `hong` / `hong1234` 로 로그인합니다.
3. 돌아온 뒤 `http://localhost:3000/api/me` 에 이름 홍길동, 사번 E1001, 부서 개발팀, 직급 팀장, 그룹 `Admins`·`Employees` 가 나오면 성공입니다.

### 로그아웃 (Single Logout)

- 앱에서 **`http://localhost:3000/saml/logout`** (또는 `?returnTo=돌아올주소`) 을 열면 우리 서버 세션을 끝내고 Keycloak 로그인도 같이 끝낸 뒤 돌아옵니다. 다시 로그인하면 **비밀번호를 다시 묻습니다**.
- 반대로 Keycloak(또는 같은 Keycloak을 쓰는 다른 앱)에서 로그아웃하면 Keycloak 이 우리 서버에 로그아웃 요청을 보내 **우리 서버 세션도 끝납니다**. (같은 브라우저의 세션만 정리됩니다.)
- 메타데이터에 IdP 로그아웃 주소가 있으면 자동으로 켜집니다. 시작 로그에 `Single logout (SLO) ... ENABLED`. 끄려면 `.env` 에 `SAML_SLO=false`, 주소를 직접 주려면 `SAML_LOGOUT_URL=...`.
- 앱의 `POST /api/logout` 은 예전처럼 **우리 서버 세션만** 끝냅니다(Keycloak 로그인은 남음). 완전한 로그아웃은 `/saml/logout` 을 쓰세요.
- 로그아웃 요청/응답은 Keycloak 이 서명하고 우리 서버가 서명을 검증합니다. 서명이 없거나 틀리면 `/?sso=logout_failed` 로 돌려보냅니다.
- 주의: `/saml/logout` 은 주소만 열면 동작하므로 다른 사이트가 사용자를 로그아웃시키는 링크를 걸 수 있습니다(돌아오는 주소는 허용 목록으로 제한됨). 보안 영향은 작지만 알아 두세요.
- 개발용 가짜 IdP(`npm run dev-idp`)는 로그아웃 연동이 없어서 `/saml/logout` 이 우리 세션만 끝냅니다.

## 5. 설정이 어떻게 연결되어 있나 (직접 만들 때 참고)

Keycloak 관리 화면에서 realm 을 직접 만들 때의 핵심 설정입니다.

| 항목 | 값 |
|---|---|
| Client protocol | SAML |
| Client ID | `http://localhost:3000/saml/metadata` (= SSO 서버의 Entity ID) |
| Valid redirect URIs / ACS URL | `http://localhost:3000/saml/acs` |
| Sign assertions | ON |
| Client signature required | **OFF** (우리 서버는 요청에 서명하지 않음) |
| Name ID format | email |
| Force POST binding | ON |
| 속성 매핑(Client scopes → Mappers) | 이름 `email`, `displayName`, `employeeNumber`, `department`, `title` (User attribute) / `memberOf` (Group list, Full group path **OFF**) |

- 사번·부서·직급 같은 값은 사용자 Attributes 에 넣습니다. realm의 User profile 에서 **Unmanaged attributes 를 Enabled** 로 해야 합니다.
- 속성 이름을 다르게 만들었다면 `SAML_ATTR_MAP` (사번/부서/직급/그룹), `SAML_EMAIL_ATTR`, `SAML_NAME_ATTR` 로 맞춥니다.
- **그룹이 여러 개인 사용자**: Keycloak 은 그룹마다 같은 이름의 속성을 따로 보냅니다. 이 서버는 이를 하나의 목록으로 합쳐서 처리합니다(`server/saml-attrs.js`).

## 6. 앱 주소가 바뀔 때

Vue(5173), JSP(8081) 등 다른 앱을 쓰면 SSO 서버 주소(`localhost:3000`)는 그대로이므로 Keycloak 쪽은 바꿀 것이 없습니다.
SSO 서버의 `APP_URL` 을 바꾸면 Keycloak 클라이언트의 Client ID 와 Redirect URI 도 같이 바꿔야 합니다.

## 7. 운영에서 쓰려면 (참고)

- `start-dev` 대신 `start` 와 HTTPS, 외부 DB(PostgreSQL 등)가 필요합니다. 개발 모드의 내장 DB는 운영용이 아닙니다.
- 관리자 비밀번호, 사용자 비밀번호(`hong1234`)를 바꾸고 `sslRequired` 를 `external` 이상으로 올립니다.
- Keycloak 의 서명 키 교체 시 메타데이터를 다시 내려받아 SSO 서버를 재시작하세요.
- 사용자를 회사 계정 저장소(LDAP/AD)와 연결하는 기능이 있으나 이 저장소에서는 시험하지 않았습니다.
