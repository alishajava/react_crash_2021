# NAC 인사정보 연동 요청 체크리스트

NAC에서 사번·부서·직급·그룹을 가져오려면 아래를 받아야 합니다. (우리 서버가 NAC REST API를 서버-서버로 호출)

## 받아야 할 것

1. **OpenAPI(REST) 문서** — 사용자 조회 API의 URL, 메서드, 응답 JSON 예시
2. **인증 방식** — API 키/토큰(Bearer) 또는 ID/비밀번호(Basic), 토큰 유효기간
   → `NAC_API_TOKEN` 또는 `NAC_API_USER` / `NAC_API_PASSWORD`
3. **조회 키** — 사용자를 무엇으로 찾는지 (이메일 / 사번 / 계정 ID)
   → `NAC_LOOKUP_KEY=email|nameID|auto`, 도메인 제거 필요 시 `NAC_STRIP_DOMAIN=true`
4. **응답 JSON 샘플 1건** — 필드 이름을 맞추기 위해 필요
   → `NAC_API_URL=https://nac.corp/api/users/{id}`, `NAC_RESPONSE_ROOT`, `NAC_FIELD_MAP`
5. **그룹 값의 의미** — 그룹이 이름인지 ID(GUID)인지 → `NAC_GROUP_MAP` 으로 이름 변환
6. **읽기 전용 계정** (조회 권한만) 과 **접근 허용 IP** — 우리 SSO 서버 IP를 NAC 방화벽/허용목록에 등록
7. **TLS 인증서** — 사설 인증서면 CA 파일 (`NODE_EXTRA_CA_CERTS`)
8. 호출 **속도 제한**과 장애 시 정책 — 우리는 로그인마다 1회 호출합니다.
   NAC 장애 시 로그인을 막지 않고 SAML 속성만 사용합니다 (`NAC_REQUIRED=true` 로 바꾸면 NAC 장애 시 로그인 차단).

## 받기 전에 미리 해볼 수 있는 것

```
cd server
npm run dev-nac        # 가짜 NAC (127.0.0.1:9060, Bearer dev-token / Basic dev:dev)
```

`.env`:
```
NAC_API_URL=http://127.0.0.1:9060/api/users/{id}
NAC_API_TOKEN=dev-token
NAC_LOOKUP_KEY=email
```
개발용 IdP(`npm run dev-idp`)의 사용자 이메일과 가짜 NAC의 사용자(`hong@corp.example`, `kim@corp.example`)가 같으면 로그인 후 `/api/me` 에 부서·직급·그룹이 채워집니다.
(ERS 형태 프리셋은 `NAC_PRESET=cisco-ise`, `NAC_BASE_URL=http://127.0.0.1:9060`, `NAC_API_USER=dev`, `NAC_API_PASSWORD=dev`.)
(`/mc2/rest` 형태 프리셋은 `NAC_PRESET=nac-mc2`, `NAC_BASE_URL=http://127.0.0.1:9060`, `NAC_API_KEY=dev-api-key`.)
