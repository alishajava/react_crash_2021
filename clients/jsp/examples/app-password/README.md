# 시스템 전용 비밀번호 (SSO 뒤에 한 번 더) — JSP 예제

통합 비밀번호(Keycloak)로 SSO 로그인은 되지만, 이 시스템만은 **자체 비밀번호를 한 번 더** 받는 구성입니다.

## 동작
1. 사용자가 SSO로 로그인 (누구인지 확인됨, 세션에 `SSO_USER`)
2. 필터가 시스템 비밀번호 확인 여부를 검사. 아직 안 했으면 GET 은 `app-password.jsp?returnTo=...` 로 보내고, POST/Ajax(Nexacro 거래 포함)는 **403 "App password required"** 로 거부
3. `app-password.jsp` 가 비밀번호를 확인하고 성공하면 세션에 `SsoFilter.SESSION_APP_PASSWORD_AT`(현재 시각)을 기록한 뒤 원래 주소로 돌려보냄
4. `appPasswordMaxAgeMinutes` 가 지나면 다시 요구 (0 이면 세션 동안 한 번만)

## 적용
`app-password.jsp` 를 웹앱 루트에 복사하고 `web.xml` 의 SsoFilter 에 추가:

```xml
<init-param><param-name>appPasswordPage</param-name><param-value>/app-password.jsp</param-value></init-param>
<init-param><param-name>appPasswordMaxAgeMinutes</param-name><param-value>30</param-value></init-param>
```

예제의 시험용 비밀번호는 모든 사용자에게 `app-pass-1234` 입니다. **실제 시스템에서는** 사용자별 비밀번호 해시를 DB에 저장하고(bcrypt/argon2 등), 비밀번호 설정·변경 화면과 사용자별 실패 횟수 잠금을 앱에서 구현해야 합니다. 비밀번호는 SSO 서버나 Keycloak 에 저장되지 않습니다(이 시스템만의 비밀번호).
