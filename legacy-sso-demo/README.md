# legacy-sso-demo — 기존 협력사 SSO 흉내 (데모 전용)

기존 SSO 와 같은 라이브러리로 만든 작은 인증 서버입니다. `clients/spring` 의 `partner-legacy` 프로필을 실제로 붙여 보기 위한 것이며 운영에 쓰지 마세요.

- Spring Boot 2.5.3, **spring-security-oauth2 2.3.8.RELEASE**, **spring-security-jwt 1.1.1.RELEASE** (현장과 같은 버전)
- `@EnableAuthorizationServer` + 폼 로그인, JWT 액세스 토큰, TokenEnhancer 로 `user_type`, `email` 추가 (co-de.tistory.com/29 형식)
- 주소: `/oauth/authorize`, `/oauth/token`, `/oauth/token_key`, `/oauth/check_token`, `/login`, `/logout`
- OIDC·userinfo·JWKS 없음. 토큰에 `sub`, `iss` 없음 (`user_name`, `authorities`, `client_id`, `scope`, `exp`, `jti`)

| 계정 | 비밀번호 | 권한 | 앱에서 |
|---|---|---|---|
| `partner1` | `partner1234` | `ROLE_PARTNER` | 협력사 영역 OK |
| `hong-old` | `hong1234` | `ROLE_EMPLOYEE` (기존 SSO 에 남은 임직원) | 거부되어야 함 |

클라이언트: `spring-app-partner` / `dev-partner-secret-change-me-1234`, redirect `http://localhost:8090/login/oauth2/code/partner-sso`

## 실행
```bash
mvn -DskipTests package
java -jar target/legacy-sso-demo-1.0.0.jar                         # RSA (기본, 시작할 때마다 새 키)
java -jar target/legacy-sso-demo-1.0.0.jar --legacy.signing=hmac    # HMAC, setSigningKey("key")
```
포트 8181. 그다음 `clients/spring` 에서 `SPRING_PROFILES_ACTIVE=partner-legacy mvn spring-boot:run`
(HMAC 이면 `PARTNER_JWT_KEY_SOURCE=hmac PARTNER_HMAC_SECRET=key` 추가) 후 http://localhost:8090/partner/home

Java 11 이상에서 돌리려고 JAXB(`jaxb-api`, `jaxb-runtime` 2.3.1)를 넣었습니다. Java 8 에서는 필요 없습니다.
