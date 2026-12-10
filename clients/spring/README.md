# Spring Security 업무 시스템 예제 (Keycloak OIDC 직접 연동)

Spring Security 기반 업무 시스템이 **SSO 서버를 거치지 않고 Keycloak에 직접** 붙는 예제입니다.
(Node SSO 서버 + `SsoFilter` 방식과는 별개의 선택지입니다.)

- **Spring Boot 2.5.3 = Spring Security 5.5.1, Java 8 (8u202)**, javax.servlet — 현장 버전에 맞춤
- 로그인: `oauth2Login()` (Authorization Code + PKCE S256 + state + nonce)
- OTP(MFA): 운영 흐름은 NAC 인증·OTP가 Keycloak 세션 생성 **앞**에서 끝나므로 기본값은 비어 있음(Keycloak 세션을 신뢰). 값을 주면 요청에 `acr_values`를 붙이고 ID 토큰의 `acr`/`amr`을 검사해 거부(데모 realm용)
- 그룹: `groups` 클레임 → `ROLE_<그룹>` (`/admin/**` 는 `Admins`만)
- 로그인 허용 그룹: `app.sso.login-allowed-groups` (기본 `Employees`)
- 시스템별 세션: 유휴 `server.servlet.session.timeout`, 절대 `app.sso.absolute-timeout-minutes`
- 통합 로그아웃: `POST /logout` → 이 앱 세션 + Keycloak 세션 종료 (RP-initiated logout)
- 협력사: `/partner/**` — 두 가지 중 선택 (아래 "협력사 로그인 방식")
- 사번(`employeeNumber`)은 `/me` 에서 확인 → 인사 DB(`hr_employee`) 조회 키로 사용 ([인사 동기화](../../docs/hr-sync.md))

## 실행해 보기

```bash
# 1) Keycloak (realm-sso-demo.json 에 spring-app 클라이언트 포함, docs/keycloak.md 참고)
# 2) 이 앱
cd clients/spring
SSO_ACR_VALUES=mfa SSO_REQUIRE_ACR=mfa mvn spring-boot:run   # http://localhost:8090 (데모 realm은 Keycloak이 OTP를 직접 요구)
```
hong / hong1234 (OTP 필요, `docs/keycloak.md`의 데모 시크릿) 로 로그인 → `/me`, `/admin/home` 확인.
kim 은 Admins가 아니라 `/admin/home` 이 403, OTP가 미등록이면 Keycloak이 등록 화면을 먼저 보여 줍니다.

테스트: `mvn test` 26개 (OTP 판정, 보안 설정 기동·리다이렉트, 협력사 폼 로그인, 기존 SSO 모드의 분기·차단 규칙, OAuth2 + JWT/사용자 정보 주소 검증)

## 협력사 로그인 방식

임직원은 항상 **새 Keycloak**(NAC → OTP)입니다. 협력사(사업자)는 Keycloak 을 쓰지 않고 아래 중 하나입니다.

| | `form` (기본) | 기존 SSO가 **OAuth2 + JWT** (OIDC 아님) | 기존 SSO가 **OIDC** |
|---|---|---|---|
| 협력사 로그인 | 이 앱의 아이디/비밀번호 (`/partner/login`) | 기존 SSO | 기존 SSO |
| 프로필 | 없음 (`application.yml`) | `partner-oauth2` (`application-partner-oauth2.yml`) | `partner-sso` (`application-partner-sso.yml`) |
| 사용자 판단 | 앱의 계정 DB | JWT 액세스 토큰(서명 검증) 또는 사용자 정보 주소 | ID 토큰 |
| 예제 계정 | `partner` / `partner1234` (메모리 — 운영은 협력사 계정 DB로) | 기존 SSO 계정 | 기존 SSO 계정 |

**OIDC 인지 아닌지 구분:** 기존 SSO 주소 + `/.well-known/openid-configuration` 이 열리고 토큰 응답에 `id_token` 이 오면 OIDC, 아니면 OAuth2 입니다.

### 기존 SSO 가 OAuth2 + JWT 인 경우 (`partner-oauth2`)
기존 SSO 담당에게 받을 것:
| 항목 | 설정 |
|---|---|
| 로그인(인가) 주소, 토큰 주소 | `PARTNER_SSO_AUTHORIZE_URL`, `PARTNER_SSO_TOKEN_URL` |
| client-id / secret, 시크릿 전달 방식(basic/post) | `PARTNER_SSO_CLIENT_ID`, `PARTNER_SSO_CLIENT_SECRET`, `PARTNER_SSO_CLIENT_AUTH` |
| scope | `PARTNER_SSO_SCOPE` (`openid` 를 넣지 마세요) |
| 사용자 판단 방법: **JWT 서명 키(JWKS 주소)** 와 발급자(iss), 또는 **사용자 정보 주소** | `PARTNER_USER_SOURCE=jwt` + `PARTNER_JWK_SET_URI`, `PARTNER_JWT_ISSUER` / `PARTNER_USER_SOURCE=userinfo` + `PARTNER_SSO_USERINFO_URL` |
| JWT 서명 알고리즘 (RS256 외: ES256, PS256 등) | `PARTNER_JWT_ALGORITHMS` (기본 `RS256`, 여러 개는 쉼표) |
| 사용자 ID 로 쓸 값 | `PARTNER_SSO_USER_NAME_ATTR` (기본 `sub`) |
| **임직원/협력사 구분 값** (필수) | `PARTNER_ALLOW_RULE` 등 (아래) |
| 로그아웃 주소 (OAuth2 는 표준 로그아웃이 없음) | `PARTNER_LOGOUT_URL` (`{baseUrl}` 은 이 앱 주소로 바뀜). 비우면 앱 세션만 종료 |
| PKCE 지원 여부 | 지원하지 않아 오류가 나면 `PARTNER_PKCE=false` |

- JWT 는 **서명·만료·발급자를 검증**한 뒤에만 믿습니다(위조, 다른 발급자, 만료 토큰 거부 — 테스트로 확인).
- 서명 키(JWKS 주소)를 줄 수 없고 공개키 파일만 있거나, JWT 를 쿠키/헤더로 직접 넘기는 자체 방식이면 이 설정으로는 안 되니 연동 가이드를 받아 알려 주세요.
- 협력사로 OAuth2 로그인한 세션은 협력사 영역 외에는 403 입니다. 임직원 영역은 OIDC(새 Keycloak) 로그인만 받습니다.

공통 규칙 (실제 Keycloak 으로 확인):
- 협력사 세션은 임직원 영역(`/me`, `/admin/**`)에서 **403**, 임직원 세션은 협력사 영역(`/partner/**`)에서 **403**
- 로그인 전 접근: `/partner/**` → 협력사 로그인(기존 SSO 또는 폼), 나머지 → 새 Keycloak
- 로그아웃은 로그인한 쪽(새 Keycloak 또는 기존 SSO)으로 갑니다
- 새 Keycloak 에만 `acr_values` 를 보내고, 기존 SSO 에는 보내지 않습니다

**기존 SSO 연동(`partner-sso`, `partner-oauth2`)의 필수 규칙 — 임직원 우회 차단**
기존 SSO 에 임직원 계정이 남아 있으면, 임직원이 그쪽으로 로그인해 **NAC·OTP 를 건너뛸 수 있습니다.** 그래서 `sso` 모드는 아래 중 하나 이상이 없으면 **앱이 시작되지 않습니다.**
- `app.partner.allow-rule` (권장): 협력사만 통과, 예 `userType:PARTNER|VENDOR`
- `app.partner.deny-rule`: 임직원 거부, 예 `userType:EMP`
- `app.partner.deny-email-domains`: 임직원 메일 도메인 거부, 예 `corp.example` (하위 도메인 `mail.corp.example` 도 거부. 이 규칙만 쓰는 경우 메일 값이 없는 로그인도 거부)
- 규칙을 잘못 쓰면(예 `claim:` 없이 `PARTNER`) 앱이 시작되지 않습니다. 필요한 등록(registration)이나 사용자 정보 주소가 빠져도 시작 단계에서 알려 줍니다.

어떤 클레임으로 임직원/협력사를 구분할 수 있는지는 **기존 SSO 담당에게 확인**해야 합니다. 거부되면 `/?sso=denied` 로 돌아옵니다.

로컬 시연: `keycloak/realm-legacy-sso-demo.json` (기존 SSO 흉내, realm `legacy-sso`) 을 같이 import 하고
`SPRING_PROFILES_ACTIVE=partner-oauth2 SSO_ACR_VALUES=mfa SSO_REQUIRE_ACR=mfa mvn spring-boot:run` (OAuth2 + JWT 로 시연)
또는 `SPRING_PROFILES_ACTIVE=partner-sso ...` (OIDC 로 시연)
- `partner1` / `partner1234` → 협력사 영역 OK, 임직원 영역 403
- `hong-old` / `hong1234` (기존 SSO 에 남은 임직원 계정) → 거부
- 임직원 `hong` 은 `/me` 로 새 Keycloak 에서 로그인

## 운영 적용 시 바꿀 것 (application.yml)
| 항목 | 설명 |
|---|---|
| `client-id` / `client-secret` | **업무 시스템마다 Keycloak에 클라이언트를 따로 등록** (secret은 환경변수로) |
| `issuer-uri` | Keycloak realm 주소 (https) |
| `redirect-uri` / Keycloak의 `post.logout.redirect.uris` | 앱의 실제 주소로 등록 |
| `acr-values` / `require-acr` | 운영은 비움. Keycloak이 토큰에 OTP 표시를 넣어 주기로 하면 그 값으로 (`acr:값` 또는 `amr:otp\|mfa`) |
| `groups-claim` | 클레임 이름 (Keycloak은 `/Employees` 처럼 경로로 줄 수 있어 `/`는 제거해 비교) |
| `session.timeout`, `absolute-timeout-minutes` | 시스템별 만료시간 |
| `cookie.secure: true` | https 뒤에서 켜기 |

## 확인된 것 / 아직 아닌 것
- 확인: Keycloak 26 실제 기동 + 브라우저로 로그인, OTP 요구(틀린 코드 거부), `acr=mfa` 통과, 그룹 권한, 로그아웃 후 재로그인 시 비밀번호 재요구
- 미확인: 실제 운영 Keycloak, 협력사 계정 DB 연동, **Back-channel logout**(다른 앱 세션 동시 종료)

## 버전별 참고
- **Spring Security 5.2 이상 / Boot 2.2 이상**: 그대로 사용 (현장: Boot 2.5.3 / Security 5.5.1 로 실제 Keycloak 로그인까지 확인)
  - PKCE: 5.7 의 `withPkce()` 가 없으므로 `AcrAuthorizationRequestResolver` 가 직접 붙입니다(5.7 이상에서도 동작).
  - SSO 로그인 표시: 5.5 는 OIDC 사용자에게 `ROLE_USER`, 5.7 부터 `OIDC_USER` 를 주므로 버전에 의존하지 않도록 우리 코드가 `SSO_LOGIN` 권한을 직접 붙이고 임직원 영역은 이것으로 검사합니다(`ROLE_USER` 로 검사하면 협력사도 통과하므로 쓰지 마세요).
- **Spring Security 6 / Boot 3** (Java 17, jakarta): `javax.servlet` → `jakarta.servlet`, `antMatcher`/`authorizeRequests` → `securityMatcher`/`authorizeHttpRequests`. Back-channel logout은 6.2+ 의 `oidcLogout()` 으로 가능
- **Spring Security 3.x/4.x (XML 설정)**: `oauth2Login` 이 없으므로 이 방식은 불가 — `clients/jsp`의 `SsoFilter` 방식을 사용

## Java 8u202 참고
- 8u202 는 TLS 1.2 까지 지원합니다(TLS 1.3 은 8u261 부터). 업체 Keycloak 이 TLS 1.3 전용이면 접속이 안 되니 TLS 1.2 허용 여부를 확인하세요.
- 사내 CA 로 발급된 Keycloak 인증서는 JDK 의 `cacerts` 에 등록해야 합니다:
  `keytool -importcert -alias corp-ca -file corp-ca.crt -keystore "%JAVA_HOME%\jre\lib\security\cacerts" -storepass changeit`
- Spring Boot 2.5.x 는 지원이 끝난 버전이라 보안 패치가 더 나오지 않습니다. 당장 바꿀 필요는 없지만, 올릴 수 있으면 2.7.x(Java 8 유지 가능)를 권합니다. 이 예제는 2.7 에서도 그대로 동작합니다.
