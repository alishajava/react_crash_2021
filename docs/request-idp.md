# IdP(SSO 제공 업체) 요청 체크리스트

우리 쪽(SP)이 SAML 2.0 SSO를 붙이려면 아래 항목을 IdP 업체에서 받아야 합니다.
받은 값이 `.env`의 어디로 들어가는지도 함께 적었습니다.

## 1. 우리가 먼저 전달할 것 (SP 정보)

| 항목 | 값 |
|---|---|
| SP Entity ID | `<APP_URL>/saml/metadata` (또는 `SAML_ISSUER`) |
| ACS URL (Assertion Consumer Service) | `<APP_URL>/saml/acs` (HTTP-POST) |
| SP 메타데이터 XML | 서버 실행 후 `<APP_URL>/saml/metadata` 로 내려받기 |
| 로그인 후 돌아올 앱 주소들 | `ALLOWED_RETURN_ORIGINS` 에 넣을 Vue / JSP / Nexacro 주소 |

운영/개발 주소가 다르면 각각 알려 주세요.

## 2. IdP 업체에서 받아야 할 것

1. **IdP 메타데이터 XML** (가장 중요) → 파일로 저장 후 `SAML_IDP_METADATA_FILE=C:\sso\idp-metadata.xml`
   - 이 파일 하나로 로그인 URL, 서명 인증서, IdP Entity ID가 자동으로 채워집니다.
   - 메타데이터가 없다면 개별로: 로그인(SSO) URL → `SAML_ENTRY_POINT`, 서명 인증서 → `SAML_IDP_CERT`, IdP Entity ID → `SAML_IDP_ISSUER`
2. **서명 인증서 만료일과 교체 절차** — 교체 시 새/옛 인증서를 쉼표로 같이 넣을 수 있습니다 (`SAML_IDP_CERT=옛,새`).
3. **NameID 형식과 값** — 이메일인지 사번인지. (`SAML_NAMEID_FORMAT`)
4. **전달되는 Attribute 이름 목록** — 이메일, 표시 이름 등이 어떤 이름으로 오는지
   - 기본 인식: `email`, `mail`, `emailAddress`, 클레임 URI, `displayName`, `cn`, `name`
   - 다르면 `SAML_EMAIL_ATTR`, `SAML_NAME_ATTR` 로 지정
   - 사번/부서/직급/그룹도 SAML로 주면 `SAML_ATTR_MAP` 으로 매핑 (NAC 연동 전이라도 사용 가능)
5. **요청 바인딩** — HTTP-Redirect 인지 HTTP-POST 인지 (`SAML_AUTHN_BINDING=post`)
6. **서명 정책** — Assertion 서명 필수인지(우리 쪽은 Assertion 서명 필수로 검증), Response 서명, AuthnRequest 서명 요구 여부
7. **Assertion 암호화** 사용 여부 (사용 시 우리 쪽 코드 추가 작업이 필요하므로 가능하면 TLS만 사용)
8. **시간 오차 허용** — IdP/SP 서버 시간 동기화(NTP) 확인. 오차가 크면 `SAML_CLOCK_SKEW_MS`
9. **로그아웃(SLO) 지원 여부** — 지원하지 않으면 우리 앱 세션만 종료됩니다.
10. **테스트 계정** 2~3개 (일반 사용자 / 관리자 / 부서가 다른 사용자) 와 **개발·운영 환경 구분**
11. IdP가 **IdP-initiated(포털에서 바로 진입)** 도 쓰는지 — 쓰면 `SAML_VALIDATE_IN_RESPONSE_TO=ifPresent`(기본) 유지

## 2-1. OIDC(OpenID Connect)로 받는 경우

IdP 가 OIDC 를 쓰면 위 SAML 항목 대신 아래를 받습니다. (`AUTH_PROTOCOL=oidc`)

1. **Issuer 주소** (`https://.../realms/...` 형태, 뒤에 `/.well-known/openid-configuration` 이 열리는 주소) → `OIDC_ISSUER`
2. **Client ID / Client Secret** → `OIDC_CLIENT_ID`, `OIDC_CLIENT_SECRET`
3. **Redirect URI 등록**: 우리 쪽 주소 `<APP_URL>/oidc/callback`, 로그아웃 후 돌아올 주소 `<APP_URL>/oidc/logged-out` 를 IdP 에 등록 요청
4. **PKCE(S256) 허용** 여부, Authorization Code 방식 허용 여부
5. **토큰에 들어오는 클레임 이름**: 이메일, 이름, 사번, 부서, 직급, 그룹 (다르면 `OIDC_ATTR_MAP`)
6. **MFA(OTP) 정책**
   - OTP를 IdP가 모든 로그인에 강제하는지, 특정 요청(`acr_values`)일 때만인지
   - 토큰에 OTP 사용 여부가 담기는지: `amr` 클레임(`otp` 등) 또는 `acr` 클레임(값 이름)
   - → 값이 있으면 `OIDC_REQUIRE_MFA=amr:otp` 또는 `acr:값` 으로 우리 서버가 확인 가능
7. **로그아웃**: `end_session_endpoint` 지원 여부, 백채널 로그아웃 지원 여부
8. 토큰 서명 키 교체 방식(JWKS 자동 갱신 여부), 개발/운영 환경 분리

## 3. 받은 뒤 확인 순서

1. `server/.env` 에 값을 넣고 서버 시작 → 콘솔 `Settings in use` 의 IdP SSO URL 확인
2. `<APP_URL>/saml/login` 접속 → IdP 로그인 화면 → 로그인 후 `/api/me` 로 이메일/이름 확인
3. 이름·이메일이 비어 있으면 4번 Attribute 이름부터 점검 (서버 로그에 `SAML response rejected` 사유 출력)
