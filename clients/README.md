# SSO 클라이언트: Vue, JSP, 넥사크로

SSO 서버(`server/`, SAML Service Provider) 하나를 모든 앱이 함께 씁니다. IdP에는 **한 번만** 등록하면 되고
(Entity ID = `APP_URL/saml/metadata`, ACS = `APP_URL/saml/acs`), 각 앱은 SSO 서버하고만 통신합니다.

| 앱 | 로그인 방식 | 폴더 |
|---|---|---|
| **Vue 3** (브라우저 SPA) | `/saml/login?returnTo=…`로 이동했다가 돌아온 뒤, 세션 쿠키로 `/api/me` 호출 (CORS + 쿠키 전송) | `vue/` |
| **JSP / 서블릿** (서버 렌더링) | `SsoFilter`가 SSO 서버로 보내고, 돌아올 때 받은 **1회용 티켓**을 서버끼리 검증한 뒤 자체 HTTP 세션 생성 | `jsp/` |
| **넥사크로** (HTML5 런타임) | 같은 `SsoFilter`로 보호되는 Java 웹앱이 서비스하고, 넥사크로 폼이 `userinfo.jsp` 데이터셋으로 사용자 정보를 읽음 | `nexacro/` |

```
Vue (브라우저) ──returnTo──▶ SSO 서버 ──SAML──▶ IdP            세션 쿠키는 SSO 서버에 있음
JSP / 넥사크로 ──returnTo&mode=ticket──▶ SSO 서버 ──SAML──▶ IdP
   ◀── 302 returnTo?ticket=… ──   이후  JSP ──POST /api/sso/verify (Bearer 비밀값)──▶ SSO 서버 ──▶ 사용자 정보
```

## 로컬에서 전체 시험하기 (가짜 IdP 사용, 윈도우 기준)

모든 서비스의 포트: 가짜 IdP `8080`, SSO 서버 `4000`, React `3000`, Vue 데모 `5173`, Tomcat `8081`
(Tomcat 기본 포트 8080은 가짜 IdP와 겹치므로 8081로 바꿉니다).

1. **`server\.env` 수정** (가짜 IdP를 한 번 실행해서 `.env`가 만들어져 있어야 합니다). 아래 값으로 바꾸거나 추가합니다.
   ```
   APP_URL=http://localhost:4000
   ALLOWED_RETURN_ORIGINS=http://localhost:3000,http://localhost:5173,http://localhost:8081
   SSO_CLIENT_SECRET=dev-secret-change-me
   ```
   `SAML_ENTRY_POINT`, `SAML_IDP_CERT`, `SESSION_SECRET`은 그대로 둡니다.
2. **가짜 IdP와 SSO 서버를 다시 시작합니다**(`.env`는 시작할 때만 읽습니다). `server` 폴더에서 `npm run dev-idp`와 `npm start`.
   가짜 IdP는 `APP_URL`을 따라가므로 IdP 쪽에서 따로 등록할 것은 없습니다.
3. **React**(저장소 루트에서 `npm start`): 그대로 동작합니다. `http://localhost:3000`
4. **Vue 데모**: `cd clients\vue` → `npx http-server -p 5173 -c-1` → `http://localhost:5173/demo/index.html`
5. **JSP / 넥사크로용 Tomcat 9**: `clients/jsp/README.md`의 "데모로 시험하기"를 보세요.
   로그인 후 `http://localhost:8081/sso-demo/me.jsp`(JSP), `http://localhost:8081/sso-demo/sso/userinfo.jsp`(넥사크로용 XML).

## 문제 해결

SSO 서버는 시작할 때 **지금 적용 중인 설정**을 출력합니다(`.env`는 시작할 때만 읽으므로 고친 뒤에는 재시작).
```
  Allowed return origins ..... http://localhost:3000, http://localhost:8081, http://localhost:4000
  Ticket login (JSP/Nexacro) . ENABLED
```
- `Ticket login ... DISABLED`이면 `server/.env`에 `SSO_CLIENT_SECRET`이 없는 것입니다.
- 앱의 주소가 `Allowed return origins`에 없으면 `ALLOWED_RETURN_ORIGINS`에 추가해야 합니다.

설정이 잘못된 채 로그인을 시도하면 SSO 서버가 **브라우저 화면에 이유를 직접 보여 줍니다**(HTTP 400).
- `Login refused: returnTo is not allowed.` → 앱의 주소(origin)를 `ALLOWED_RETURN_ORIGINS`에 추가하고 SSO 서버를 재시작합니다.
- `Login refused: ticket login (mode=ticket) is disabled ...` → `SSO_CLIENT_SECRET`을 설정하고 재시작합니다.

그 외에: 윈도우 메모장이 `.env`에 붙이는 UTF-8 BOM은 무시하도록 처리되어 있습니다.
Tomcat 실행 시 `CATALINA_HOME`을 지정하지 않으면 "not defined correctly" 오류가 납니다(`jsp/README.md` 참고).

## SSO 서버 설정 (`server/.env`)

```
APP_URL=http://localhost:4000            # SSO 서버 자신의 공개 주소(origin)
ALLOWED_RETURN_ORIGINS=http://localhost:3000,http://localhost:5173,http://localhost:8080
                                         # 로그인 후 돌아올 수 있는(returnTo) 앱 주소 + /api 호출을 허용할 주소(CORS)
SSO_CLIENT_SECRET=<긴 임의 문자열>        # JSP/넥사크로의 티켓 검증을 켭니다. SsoFilter에도 같은 값 설정
COOKIE_SAMESITE=lax                      # 앱과 SSO 서버가 서로 다른 사이트일 때만 'none' (HTTPS 필요)
TRUST_PROXY=1                            # HTTPS 리버스 프록시 뒤에 둘 때
```

- `returnTo`는 같은 사이트의 경로이거나, **origin이 `ALLOWED_RETURN_ORIGINS`에 있는 절대 URL**이어야 합니다.
  그 외에는 `/`로 대체됩니다(오픈 리다이렉트 방지).
- "같은 사이트"는 등록 가능한 도메인이 같다는 뜻입니다(`app.corp.example`과 `sso.corp.example`은 같은 사이트, 포트는 무관).
- 티켓은 1회용이고 60초 뒤 만료되며(`TICKET_TTL_MS`) 서버 메모리에 저장됩니다. 세션도 마찬가지입니다.
  SSO 서버를 여러 대로 운영하려면 둘 다 공유 저장소(예: Redis)가 필요합니다.

## 검증 범위

- 서버(SAML 로그인 → ACS → 세션, 티켓, CORS, 리다이렉트 검사): SAML 응답에 서명하는 가짜 IdP로 자동 테스트했습니다.
- 위의 로컬 구성 전체(React, Vue 데모, **Tomcat 9의 JSP**, 넥사크로용 `userinfo.jsp`)를 실제 브라우저로 로그인/로그아웃까지 확인했습니다.
- Java `SsoClient`, `NexacroXml`, `SsoFilter`: Java 8 수준으로 Servlet 4.0.1에 맞춰 컴파일했고, 실제 서버를 상대로 실행했습니다
  (필터는 가짜 서블릿 객체로 시험했고, 실제 Tomcat 안에서 돌려 보지는 않았습니다).
- Vue 도우미: Vue 3 반응성과 가짜 라우터로 단위 테스트했습니다. 실제 Vue 앱 안에서 돌려 보지는 않았습니다.
- **미검증**: 실제 IdP, 넥사크로 스튜디오/런타임, 윈도우의 `build.cmd`(리눅스에서는 `build.sh`로 확인). 넥사크로 부분은 문서화된
  `transaction()`과 XML 데이터셋 규칙을 따라 작성했으니, 사용 중인 넥사크로 버전에서 확인해 주세요.

## 로그아웃 (Single Logout)

IdP가 로그아웃 연동을 지원하면(메타데이터에 로그아웃 주소가 있으면 자동), 아래 방법으로 **앱 세션과 IdP 세션을 함께** 끝냅니다. 지원하지 않으면 앱 세션만 끝납니다.

| 앱 | 방법 |
|---|---|
| React | 로그아웃 버튼이 `/saml/logout?returnTo=현재주소` 로 이동 (예제 반영됨) |
| Vue | `sso.logoutEverywhere()` (전체 페이지 이동). `sso.logout()` 은 SSO 서버 세션만 끝냄 |
| JSP / Nexacro 서버 | 로그아웃 링크를 `/sso/logout` 으로 연결 (`logout.jsp` 가 이미 그렇게 동작). 필터가 앱 세션을 끊고 SSO 서버 `/saml/logout` 으로 보냄. 경로는 필터 `logoutPath` 로 변경 |

반대 방향(다른 앱·IdP에서 로그아웃)은 IdP가 SSO 서버로 로그아웃 요청을 보내면 SSO 서버 세션이 끝납니다. **JSP 앱 자신의 세션은 SSO 서버가 직접 끊을 수 없어서**, JSP 앱은 다음 로그인 확인 시점까지 로그인 상태로 남을 수 있습니다. 민감한 앱은 JSP 세션 만료 시간을 짧게 두세요.

## 그룹별 접근 제어 (권한)

사용자의 그룹(`groups`)은 SAML 속성(`memberOf`) 또는 NAC에서 옵니다. 그룹 이름은 `/api/me` 의 `user.groups` 로 확인하세요.

| 위치 | 설정 방법 | 동작 |
|---|---|---|
| SSO 서버 (Node) | `.env` 에 `ACCESS_RULES={"/api/admin":["admins"],"/api/report":["hr","admins"]}` | 로그인 안 함 401, 그룹 없음 403. 경로 단위(`/api/admin`은 `/api/administrator`에 적용 안 됨) |
| SSO 서버에 직접 만든 API | `app.get('/api/x', requireGroup('admins'), handler)` (`require('./app').requireGroup`) | 같음 |
| JSP | `web.xml` 필터의 `accessRules` = `/admin=admins;/report=hr\|admins` | 그룹 없음 403 (여러 그룹은 하나만 맞으면 통과) |
| Vue | 라우트 `meta: { requiresAuth: true, group: 'admins' }` | 화면 이동만 막음. **화면 숨김은 보안이 아닙니다** — 데이터는 서버가 막아야 합니다 |
| Nexacro | 화면에서 `ds_user.getColumn(0,"groups")` 로 메뉴를 숨기고, 거래(서버 JSP)는 위 JSP `accessRules` 로 보호 | 서버가 최종 판단 |

규칙: 그룹 이름은 대소문자까지 정확히 일치해야 하며(NAC 그룹이 GUID이면 `NAC_GROUP_MAP` 으로 이름 변환), 여러 규칙이 겹치면 모두 통과해야 합니다.

## 임직원은 SSO, 사업·협력사는 개별 로그인

- **SSO 서버**: `.env` 에 `LOGIN_ALLOWED_GROUPS=Employees` (쉼표로 여러 그룹). 이 그룹이 없는 사용자는 SSO 로그인이 거부되고 앱으로 `?sso=denied` 와 함께 돌려보내집니다(세션 생성 없음, 감사 로그 `login_denied`).
  Keycloak 에서 임직원만 `Employees` 그룹(토큰의 `groups`)에 들어 있어야 합니다. 협력사는 Keycloak 계정이 없거나 이 그룹이 없어야 합니다.
- **Spring Security 앱**: `app.sso.login-allowed-groups`(기본 `Employees`)로 같은 제한을 하며, 협력사가 개별 비밀번호로 로그인한 세션은 임직원 영역(`/me`, `/admin/**` 등)에서 403으로 막힙니다(`SSO_LOGIN` 권한 필요: SSO 로그인 때만 붙음). 반대로 SSO 임직원은 협력사 로그인 영역(`/partner/**`)에 들어가지 못합니다. 협력사가 **기존 SSO** 를 계속 쓰는 경우는 프로필 `partner-oauth2`(OAuth2 + JWT) 또는 `partner-sso`(OIDC) 로 전환합니다([clients/spring/README.md](spring/README.md#협력사-로그인-방식)).
- **JSP**: 로그인 페이지에 "임직원 SSO"와 "협력사 아이디/비밀번호"를 같이 보여 주는 예제가 `clients/jsp/examples/hybrid/` 에 있습니다 (필터 `loginPage`, `localAuthAttribute`).
- **Vue / React**: 로그인 화면에 SSO 버튼과 앱 자체 로그인 폼을 같이 두고, 앱 자체 로그인 사용자는 앱이 따로 관리합니다. SSO 결과 `?sso=denied` 를 받으면 "임직원 전용" 안내를 보여 주세요(React 예제에 반영).
- **Nexacro**: 로그인 화면에서 임직원/협력사를 선택하게 하고, 협력사 거래는 서버(JSP)의 앱 자체 로그인 세션으로 보호합니다.
- 협력사 계정의 비밀번호 정책(해시 저장, 실패 횟수 제한, 변경 주기)은 각 앱의 책임입니다.

## 업무 시스템별 세션과 만료 시간

- **시스템마다 세션이 따로입니다.** JSP/Nexacro 서버는 SSO 티켓을 확인한 뒤 **자기 서버의 세션**을 만들므로, 한 시스템의 세션 만료가 다른 시스템에 영향을 주지 않습니다.
- 시스템마다 자기 `web.xml` 의 SsoFilter 에서 정합니다.

| init-param | 의미 |
|---|---|
| `idleTimeoutMinutes` | 이 시스템의 무활동 만료(분). 생략하면 컨테이너의 `session-timeout` |
| `absoluteTimeoutMinutes` | SSO 로그인 후 최대 유지 시간(분). 넘으면 세션을 끊고 다시 SSO를 거침 |
| `appPasswordPage`, `appPasswordMaxAgeMinutes` | 이 시스템 전용 비밀번호를 SSO 뒤에 한 번 더 요구 (`clients/jsp/examples/app-password/`) |

- 시스템 세션이 만료돼도 SSO(Keycloak) 세션이 살아 있으면 **비밀번호 입력 없이 조용히 다시 로그인**됩니다. 이 시스템에서도 강제로 재인증하려면 `absoluteTimeoutMinutes` 와 Keycloak 세션 시간을 함께 짧게 잡거나, 시스템 전용 비밀번호(`appPasswordMaxAgeMinutes`)를 쓰세요.
- **SSO 서버 세션**(`SESSION_TTL_MIN`)은 SSO 서버를 직접 쓰는 앱(React/Vue 의 `/api/me`)이 공유합니다. 앱별로 세션·만료를 따로 두어야 하면 그 앱도 백엔드(JSP/Node)를 두고 티켓 방식(`mode=ticket`)으로 연결하세요.
- 권장: Keycloak SSO 세션 시간 ≥ SSO 서버 `SESSION_TTL_MIN` ≥ 각 시스템 세션 시간 순으로 맞추면 가장 이해하기 쉽습니다. 민감한 시스템만 짧게 둡니다.
- 시스템 로그아웃(`/sso/logout`)은 그 시스템의 세션을 끊고 통합 로그아웃을 요청합니다. 다른 시스템의 세션은 각자의 만료 시간까지 남을 수 있습니다(`#통합-로그아웃 한계` 참조).
