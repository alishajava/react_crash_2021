# Keycloak 담당자에게 전달할 요청서

Keycloak은 별도 시스템/팀에서 구축·운영하고, 우리 SSO 서버는 그 Keycloak에 **OIDC 클라이언트로 등록**되어 로그인을 맡깁니다.
아래 항목을 Keycloak 담당자에게 요청하고, 받은 값을 우리 `.env`에 넣습니다.

## 0. 전제 로그인 구조 (확인 필요)

```
사용자 → 우리 앱 → 우리 SSO 서버 → Keycloak ──(외부 로그인 제공자로 연결)──> NAC 인증
                                       │                                      │
                                       └ 통합 비밀번호 · OTP ← 인증 결과 ←───┘
                                       └ Keycloak 세션 발급 → 토큰 → 우리 SSO 서버 → 앱 세션
```

- NAC 인증은 **Keycloak 안에서** 처리됩니다(Identity Brokering). 우리 SSO 서버는 NAC를 직접 호출하지 않고, Keycloak이 돌려주는 토큰만 받습니다.
- 통합 비밀번호와 OTP를 **어느 순서로 어느 화면에서** 입력하는지는 Keycloak 담당자에게 확인해 주세요. (위 그림의 순서는 가정입니다.)
- 이 구조에서는 사용자 정보(사번·부서·직급·그룹)가 NAC에서 Keycloak으로 어떻게 넘어와 토큰에 담기는지(매퍼 설정)가 중요합니다. 2번 항목을 꼭 확인하세요.
- 우리 쪽에서는 로그인 시 NAC REST 조회(`NAC_API_URL`)를 **사용하지 않습니다**(`.env`에서 비워 둠).

## 1. 클라이언트 등록 요청 (우리 SSO 서버용)

| 항목 | 값 |
|---|---|
| Client protocol | OpenID Connect |
| Client ID | `sso-server` (원하는 이름으로 정해서 알려 주세요) |
| Client authentication | **ON** (confidential, Client Secret 사용) |
| Standard flow (Authorization Code) | ON |
| Direct access grants / Implicit / Service account | OFF |
| PKCE Code Challenge Method | **S256** |
| Valid redirect URIs | `https://<SSO서버주소>/oidc/callback` |
| Valid post logout redirect URIs | `https://<SSO서버주소>/oidc/logged-out` |
| Web origins | 비워 둠 (브라우저가 Keycloak을 직접 호출하지 않음) |

개발/운영 주소가 다르면 환경별로 각각 등록해 주세요. 운영은 HTTPS여야 합니다.

## 2. 토큰에 담겨야 하는 정보 (Protocol mappers)

ID 토큰에 아래 클레임이 들어오게 해 주세요(Access/Userinfo 토큰에도 같이 넣으면 편합니다). 이름이 다르면 알려 주세요(`OIDC_ATTR_MAP` 으로 맞춥니다).

| 클레임 | 내용 | 비고 |
|---|---|---|
| `email` | 이메일 | 기본 `email` 스코프 |
| `displayName` 또는 `name` | 표시 이름 | |
| `employeeNumber` | 사번 | 사용자 Attribute 매퍼 |
| `department` | 부서 | 사용자 Attribute 매퍼 |
| `title` | 직급 | 사용자 Attribute 매퍼 |
| `groups` | 권한 그룹 이름 목록 | Group Membership 매퍼, **Full group path OFF** |

- 사번·부서·직급·그룹이 Keycloak 사용자 정보에 들어 있어야 합니다(NAC 등에서 계정을 만들 때 같이 채워지는지 확인).
- 그룹 이름은 우리 쪽 권한 규칙(`ACCESS_RULES`, JSP `accessRules`)과 **대소문자까지 같아야** 합니다. 사용할 그룹 이름 목록을 서로 확정해 주세요.

## 3. MFA (Google OTP / TOTP)

0. (확인됨) 순서는 **NAC 인증(임직원 정보 기반) → OTP 2차 인증 → Keycloak 세션 생성**입니다. 따라서 Keycloak이 OTP를 다시 묻지 않는 전제입니다.
   - 확인됨: NAC·OTP를 건너뛰고 Keycloak 세션을 만드는 경로(직접 로그인 등)는 막혀 있음
   - **확인 필요: NAC·OTP 완료 후 Keycloak 세션을 어떤 방식으로 만드는지**(Keycloak이 NAC에 위임/브로커링하는지, 미리 생성하는지), **토큰에 OTP 거침 표시(`acr`/`amr`/별도 클레임)를 넣어 줄 수 있는지**

1. OTP 정책: 시간 기반(TOTP), 6자리, 30초, SHA-1 (Google Authenticator 기본값)
2. 모든 사용자에게 OTP를 강제하는지, 처음 로그인 때 등록 화면(QR)이 나오는지
3. 휴대폰 분실/교체 시 복구 절차, 틀린 코드 반복 시 계정 잠금 정책
4. **우리 서버가 OTP를 거쳤는지 확인할 수 있는 값**이 토큰에 있는지
   - 가능한 방식: `acr` 클레임 (단계 인증: 우리가 `acr_values=mfa` 를 요청하면 OTP를 요구하고 `acr` 로 결과 전달)
   - 또는 `amr` 클레임 (예: `["pwd","otp"]`)
   - 값이 정해지면 `OIDC_REQUIRE_MFA=acr:값` 또는 `amr:otp` 로 확인합니다. 없으면 "OTP는 Keycloak이 강제한다"는 전제로 갑니다.

## 4. 세션 정책 (로그인 유지)

우리 SSO 서버 세션은 `SESSION_TTL_MIN`(유휴 시간, 기본 480분)입니다. 아래를 알려 주세요.
- Keycloak SSO Session Idle / Max 값
- 두 값은 같거나 우리 쪽이 더 짧게 맞추는 것이 좋습니다(Keycloak 세션이 끝났는데 앱만 열려 있는 상황 방지).

## 5. 로그아웃 (통합 로그아웃)

- NAC 쪽 세션도 같이 끊어야 하는지(Keycloak 로그아웃이 NAC 로그아웃까지 이어지는지)를 확인해 주세요.
- 우리 → Keycloak: 앱에서 로그아웃하면 `end_session_endpoint` 로 이동해 Keycloak 세션도 종료합니다. (구현됨)
- Keycloak → 우리: Keycloak/다른 앱에서 로그아웃하면 우리 SSO 서버 세션도 끝내려면 **Back-channel logout** 이 필요합니다. 우리 쪽은 아직 이 수신 주소를 만들지 않았습니다. Keycloak 담당자에게 Back-channel logout 지원 여부만 먼저 확인해 주세요.

## 5-1. 이중화(HA) 구성 관련 (현장: Keycloak 26.8.2, HA)

앱 입장에서 필요한 것만 적었습니다. 노드 수, DB, 캐시 구성은 업체 몫입니다.
- **발급자(issuer) 주소가 하나여야 합니다.** 모든 노드가 같은 외부 주소(L4/L7 주소, `hostname` 설정)로 토큰을 발급해야 합니다.
  노드마다 `iss` 가 다르면 앱이 토큰을 거부합니다. (점검 스크립트의 "issuer value matches" 로 확인)
- **서명 키가 모든 노드에서 같아야 합니다.** (realm 키는 DB 에 있으므로 보통 같음) 키 교체(rotation) 일정이 있으면 알려 주세요. 앱은 새 키를 자동으로 다시 받습니다.
- **앱 서버 → Keycloak 직접 통신이 필요합니다.** 브라우저뿐 아니라 업무 시스템 서버도 대표 주소의 443 포트로 토큰 교환·공개키 조회를 합니다(방화벽).
  Spring 앱은 **시작할 때** `/.well-known/openid-configuration` 을 읽으므로 이때 Keycloak 에 닿지 않으면 앱이 뜨지 않습니다.
- **인증서:** 대표 주소의 인증서 체인(사설 CA 면 CA 파일)과 TLS 1.2 지원 여부. 현장 Java 8u202 는 TLS 1.3 을 못 씁니다.
- **시간 동기화(NTP):** Keycloak 노드와 업무 시스템 서버의 시간이 맞아야 합니다(토큰 유효시간 검사).
- **Back-channel logout 을 쓰게 되면:** 모든 Keycloak 노드에서 각 업무 시스템의 수신 주소로 접속할 수 있어야 합니다.
  업무 시스템도 여러 대로 운영하면 앱 세션을 공유해야(또는 수신한 서버가 전파해야) 모든 서버의 세션이 끊깁니다.
- 노드 1대가 내려간 상태에서 로그인·로그아웃이 되는지 업체 쪽 전환 시험 결과를 받아 두면 좋습니다.

## 6. 전달받을 값 → 우리 `.env`

| 받을 값 | `.env` |
|---|---|
| Issuer (`https://.../realms/<realm>`, 뒤에 `/.well-known/openid-configuration` 이 열리는 주소) | `OIDC_ISSUER` |
| Client ID | `OIDC_CLIENT_ID` |
| Client Secret | `OIDC_CLIENT_SECRET` (파일 공유 금지, 안전한 경로로 전달) |
| 클레임 이름이 다를 때 | `OIDC_ATTR_MAP` |
| MFA 확인 방식 | `OIDC_ACR_VALUES`, `OIDC_REQUIRE_MFA` |

Keycloak 서버 인증서가 사설 CA 이면 CA 파일을 받아 `NODE_EXTRA_CA_CERTS` 로 지정합니다.
우리 서버 → Keycloak 방향(포트 443)의 방화벽 허용도 필요합니다.

## 7. 연결 확인 순서

1. `<Issuer>/.well-known/openid-configuration` 이 우리 서버에서 열리는지 확인
2. `.env` 설정 후 서버 시작 → 로그 `Protocol ... OIDC`, `IdP issuer ...`
3. `<APP_URL>/saml/login` 접속 → Keycloak 로그인 → OTP → 돌아옴 → `/api/me` 확인
4. `<APP_URL>/saml/logout` → Keycloak 로그인이 같이 끝나는지 확인


## 연동 점검 스크립트 (업체 환경이 준비되면)
Keycloak 업체의 개발/검증 환경 주소(issuer)를 받으면 아래 한 줄로 기본 상태를 점검합니다. GET 요청만 보내며 아무것도 바꾸지 않습니다.

```
cd server
node oidc-check.js https://<업체 Keycloak>/realms/<realm> --claims employeeNumber,department,groups
```
- 확인 항목: HTTPS, 디스커버리 문서, issuer 일치, 인증/토큰/로그아웃 주소, PKCE(S256), `client_secret_post`, 서명키(JWKS), 시계 오차, Back-channel logout 광고 여부
- `[FAIL]` 이 있으면 먼저 업체에 알려 주세요. 사내 인증서 오류면 `NODE_EXTRA_CA_CERTS=<사내 CA 파일>` 을 설정하세요.
- 이 점검은 **실제 로그인 한 번을 대신하지 못합니다.** 사번/그룹 클레임 이름과 값은 실제 토큰으로 확인해야 합니다.
