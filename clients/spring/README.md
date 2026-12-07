# Spring Security 업무 시스템 예제 (Keycloak OIDC 직접 연동)

Spring Security 기반 업무 시스템이 **SSO 서버를 거치지 않고 Keycloak에 직접** 붙는 예제입니다.
(Node SSO 서버 + `SsoFilter` 방식과는 별개의 선택지입니다.)

- Spring Boot 2.7.18 = Spring Security 5.8, **Java 8**, javax.servlet
- 로그인: `oauth2Login()` (Authorization Code + PKCE S256 + state + nonce)
- OTP(MFA): 운영 흐름은 NAC 인증·OTP가 Keycloak 세션 생성 **앞**에서 끝나므로 기본값은 비어 있음(Keycloak 세션을 신뢰). 값을 주면 요청에 `acr_values`를 붙이고 ID 토큰의 `acr`/`amr`을 검사해 거부(데모 realm용)
- 그룹: `groups` 클레임 → `ROLE_<그룹>` (`/admin/**` 는 `Admins`만)
- 로그인 허용 그룹: `app.sso.login-allowed-groups` (기본 `Employees`)
- 시스템별 세션: 유휴 `server.servlet.session.timeout`, 절대 `app.sso.absolute-timeout-minutes`
- 통합 로그아웃: `POST /logout` → 이 앱 세션 + Keycloak 세션 종료 (RP-initiated logout)
- 협력사: `/partner/**` 는 별도 필터 체인의 개별 아이디/비번 (예제는 메모리 계정 `partner` / `partner1234` — 운영에서는 협력사 계정 DB로 교체)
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

테스트: `mvn test` (OTP 판정 로직, 보안 설정 전체 기동·리다이렉트·협력사 로그인)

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
- **Spring Security 5.x / Boot 2.x**: 그대로 사용
- **Spring Security 6 / Boot 3** (Java 17, jakarta): `javax.servlet` → `jakarta.servlet`, `antMatcher`/`authorizeRequests` → `securityMatcher`/`authorizeHttpRequests`. Back-channel logout은 6.2+ 의 `oidcLogout()` 으로 가능
- **Spring Security 3.x/4.x (XML 설정)**: `oauth2Login` 이 없으므로 이 방식은 불가 — `clients/jsp`의 `SsoFilter` 방식을 사용
