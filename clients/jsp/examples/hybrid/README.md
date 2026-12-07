# 임직원 SSO + 협력사 개별 로그인 (JSP 예제)

임직원은 SSO로, 사업·협력사는 앱 자체 아이디/비밀번호로 로그인하는 앱을 만드는 예제입니다.

## 적용 방법
1. `login.jsp`, `partner-login.jsp` 를 웹앱 루트에 복사합니다. (`partner-login.jsp` 는 **시험용 예제 계정** `partner` / `partner1234` 를 씁니다. 실제로는 앱의 사용자 테이블을 확인하도록 바꾸세요.)
2. `web.xml` 의 SsoFilter 에 init-param 을 추가합니다.

```xml
<init-param><param-name>loginPage</param-name><param-value>/login.jsp</param-value></init-param>
<init-param><param-name>localAuthAttribute</param-name><param-value>LOCAL_USER</param-value></init-param>
<init-param><param-name>excludePaths</param-name><param-value>/partner-login.jsp,/static</param-value></init-param>
```

| 설정 | 의미 |
|---|---|
| `loginPage` | 로그인 안 한 사용자를 SSO로 바로 보내지 않고 이 페이지로 보냄. 이 페이지는 필터가 항상 통과시킴 |
| `localAuthAttribute` | 앱 자체 로그인이 성공하면 세션에 이 이름의 값을 넣음. 값이 있으면 "로그인됨"으로 취급 |
| `/sso/login` (기본) | 로그인 페이지의 "SSO로 로그인" 링크가 가는 주소. `?returnTo=/앱경로/...` 로 돌아올 곳을 지정 (앱 안의 경로만 허용) |

## 동작
- 협력사 계정은 SSO 그룹이 없으므로 `accessRules` 로 보호한 관리자 경로(`/admin` 등)는 **403** 입니다.
- 임직원이 협력사 로그인 화면으로 들어오지 못하게 하는 것은 **앱의 로그인 처리 쪽 책임**입니다(예: 협력사 사용자 테이블에 임직원 ID가 없도록 관리).
- 반대로 협력사가 SSO를 쓰지 못하게 하려면 SSO 서버 `.env` 의 `LOGIN_ALLOWED_GROUPS=Employees` 를 사용하세요(임직원 그룹이 없으면 `?sso=denied` 로 돌려보냄).
- 로그아웃: 임직원은 `/sso/logout`(통합 로그아웃). 협력사는 앱 세션만 `session.invalidate()`.
