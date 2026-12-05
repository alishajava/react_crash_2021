# 운영 배포 가이드 (Windows Server)

SSO 서버(Node), JSP 앱(Tomcat)을 Windows 서버에 올리는 방법입니다.
**이 가이드의 서비스 등록·HTTPS 프록시 부분은 이 저장소 개발 환경(Linux)에서 실행해 보지 못했습니다.**
처음에는 개발/스테이징 서버에서 한 번 따라해 보고 운영에 적용하세요. 서버 코드 쪽(운영 모드 검사, 파일 세션, `/healthz`, 안전 종료)은 자동 테스트로 확인되어 있습니다.

## 0. 구조와 제약

```
브라우저 ──HTTPS──> [리버스 프록시: IIS(ARR) 또는 Nginx] ──HTTP──> SSO 서버(Node, :4000) <── IdP(파로스인포)
                                                         └──> NAC(지니언스) REST
JSP/Nexacro 서버(Tomcat) ──HTTPS(서버-서버)──> SSO 서버 /api/sso/verify
```

- **SSO 서버는 1대(1 프로세스)로 운영하세요.** 일회용 티켓, 재전송 방지, 요청 ID(InResponseTo), 요청 횟수 제한이 메모리에 있어
  서버를 여러 대로 늘리면 로그인이 간헐적으로 실패합니다. 이중화가 필요하면 Redis 등 공유 저장소 작업이 추가로 필요합니다(미구현).
- 서버를 재시작하면 진행 중이던 로그인 1회가 실패할 수 있습니다(사용자가 다시 누르면 됨). 세션은 `SESSION_DIR` 덕분에 유지됩니다.

## 1. 준비물

- Node.js 20 이상(LTS), Git 또는 배포 파일 복사, 서버 도메인(예: `sso.corp.example.com`)과 HTTPS 인증서
- 파로스인포에서 받은 **IdP 메타데이터 XML** (`docs/request-pharosinfo.md`)
- 방화벽: 외부 → 프록시 443만 허용. SSO 서버 포트(4000)는 프록시 서버 내부에서만 접근되게 하세요.

## 2. SSO 서버 설치

```cmd
mkdir C:\sso
cd C:\sso
git clone <저장소 주소> app
cd app\server
npm ci --omit=dev
copy .env.production.example .env
notepad .env
```

`.env` 의 `<...>` 를 모두 실제 값으로 바꾸세요. 비밀값 생성:

```cmd
node -e "console.log(require('crypto').randomBytes(32).toString('hex'))"
```

`NODE_ENV=production` 이면 서버가 다음을 **강제**합니다 (틀리면 시작하지 않고 이유를 출력):
SESSION_SECRET 32자 이상 / SSO_CLIENT_SECRET 24자 이상 / 기본값(`dev-secret-change-me` 등) 금지 / IdP 주소가 localhost 면 거부.
`https`가 아니거나 `TRUST_PROXY`, `SESSION_DIR` 이 없으면 시작 로그에 `WARNING` 을 출력합니다.

수동 실행으로 먼저 확인:

```cmd
set NODE_ENV=production
node index.js
```
(`.env` 에 이미 `NODE_ENV=production` 이 있으면 `set` 은 필요 없습니다.) 다른 창에서 `curl.exe http://127.0.0.1:4000/healthz` → `{"status":"ok"}`.

## 3. Windows 서비스로 등록 (NSSM)

[NSSM](https://nssm.cc/) 을 `C:\tools\nssm.exe` 에 두었다고 가정합니다. **관리자 권한** 명령 프롬프트:

```cmd
C:\tools\nssm.exe install SsoServer "C:\Program Files\nodejs\node.exe" index.js
C:\tools\nssm.exe set SsoServer AppDirectory C:\sso\app\server
C:\tools\nssm.exe set SsoServer AppStdout C:\sso\logs\out.log
C:\tools\nssm.exe set SsoServer AppStderr C:\sso\logs\err.log
C:\tools\nssm.exe set SsoServer AppRotateFiles 1
C:\tools\nssm.exe set SsoServer AppRotateOnline 1
C:\tools\nssm.exe set SsoServer AppRotateBytes 10485760
C:\tools\nssm.exe set SsoServer AppExit Default Restart
C:\tools\nssm.exe start SsoServer
```

- 로그 폴더 `C:\sso\logs` 를 먼저 만드세요. 로그는 10MB 마다 회전됩니다.
- 서비스 계정을 전용 계정으로 바꾸고 `C:\sso\app\server\.env`, `C:\sso\sessions` 에 그 계정만 접근하도록 권한을 주세요(비밀값 보호).
- `.env` 를 고치면 `nssm restart SsoServer`.
- 로그의 `[audit]` 줄이 로그인 성공/실패, 티켓 검증, 요청 제한, 차단된 Origin 기록입니다. 비밀값은 기록되지 않습니다. 주기적으로 `login_failed`, `verify_denied`, `rate_limited` 를 확인하세요.

## 4. HTTPS 리버스 프록시

브라우저는 반드시 HTTPS 로 접속해야 합니다(운영 모드에서 세션 쿠키가 `Secure`).

**Nginx (예시)**
```nginx
server {
  listen 443 ssl;
  server_name sso.corp.example.com;
  ssl_certificate     C:/nginx/certs/sso.crt;
  ssl_certificate_key C:/nginx/certs/sso.key;
  location / {
    proxy_pass http://127.0.0.1:4000;
    proxy_set_header Host $host;
    proxy_set_header X-Forwarded-For $remote_addr;
    proxy_set_header X-Forwarded-Proto https;
  }
}
```

**IIS (ARR + URL Rewrite)** 를 쓴다면: ARR 프록시 활성화 → 사이트 바인딩에 HTTPS 인증서 → URL Rewrite 규칙으로 `http://127.0.0.1:4000/{R:1}` 로 전달하고,
서버 변수 `HTTP_X_FORWARDED_PROTO=https` 를 설정하세요(서버 변수 허용 목록에 추가 필요).

공통 확인: 프록시가 `X-Forwarded-Proto: https` 를 붙이고 `.env` 에 `TRUST_PROXY=1` 이어야 합니다.
`https://sso.corp.example.com/healthz` 가 열리고, 로그인 후 브라우저 쿠키 이름이 `__Host-sso.sid` 인지 확인하세요.

## 5. IdP(파로스인포)에 운영 주소 등록

파로스인포에 **운영** 값을 전달: Entity ID = `https://sso.corp.example.com/saml/metadata`, ACS = `https://sso.corp.example.com/saml/acs`.
개발용 값(localhost)과 섞이지 않게 환경별로 분리 요청하세요.

## 6. JSP(Tomcat) 서버 연결

- `web.xml` 의 `ssoBaseUrl` = 운영 SSO 주소(HTTPS), `appBaseUrl` = 그 앱의 공개 주소(HTTPS), `clientSecret` 은 파일 대신 환경변수 `SSO_CLIENT_SECRET` 권장.
- SSO 서버 `.env` 의 `ALLOWED_RETURN_ORIGINS` 에 그 앱의 공개 주소 추가 후 SSO 서버 재시작.
- Tomcat 서비스 환경변수는 `Tomcat9w.exe`(Configure Tomcat) → Java 탭 → Java Options 에 `-DSSO_CLIENT_SECRET=...` 형태로 넣거나 시스템 환경변수로 등록하세요.
- Tomcat 서버가 SSO 서버 HTTPS 인증서(사설 CA)를 신뢰해야 합니다. 사설 CA 면 JVM 신뢰 저장소(truststore)에 CA를 추가해야 합니다.
- Tomcat 10 이상은 `javax.servlet` 대신 `jakarta.servlet` 이라 `SsoFilter` 의 import 를 바꿔 다시 빌드해야 합니다(미검증).
- Tomcat 앞단에서도 HTTPS 를 종료한다면 세션 쿠키에 Secure/HttpOnly 설정을 확인하세요.

## 7. NAC(지니언스) 연동

`docs/request-genians.md` 의 항목을 받은 뒤 `.env` 의 `NAC_*` 를 채우세요. SSO 서버 IP 를 NAC 허용 목록에 등록해야 합니다.
사설 인증서면 `NODE_EXTRA_CA_CERTS=C:\sso\corp-ca.pem`. 먼저 `npm run dev-nac` 로 연결 방식을 연습할 수 있습니다.

## 8. 운영 점검표

- [ ] `NODE_ENV=production`, 시작 로그에 `WARNING` 없음
- [ ] `SESSION_SECRET`, `SSO_CLIENT_SECRET` 은 임의 문자열이며 저장소/메신저에 남기지 않음
- [ ] 브라우저는 HTTPS 로만 접속, HTTP 는 HTTPS 로 리디렉션
- [ ] IdP 메타데이터(`SAML_IDP_METADATA_FILE`)의 인증서 만료일 확인, 교체 일정 파로스인포와 합의
- [ ] `ALLOWED_RETURN_ORIGINS` 는 실제 앱 주소만(https)
- [ ] `ACCESS_RULES` / JSP `accessRules` 로 관리자 화면 보호, 테스트 계정으로 403 확인
- [ ] `C:\sso\logs` 회전 확인, `[audit]` 로그 주기 점검
- [ ] `C:\sso\sessions`, `.env` 접근 권한 제한
- [ ] 서버 재시작 후 기존 로그인 유지, 재시작 중 로그인 시도는 재시도로 해결됨을 사용자에게 안내
- [ ] 서버 시간 동기화(NTP) — IdP와 시간 차이가 크면 로그인이 거부됩니다
- [ ] `npm audit --omit=dev` 결과 정기 확인 및 의존성 업데이트
- [ ] 장애 시 연락처: 파로스인포(IdP), 지니언스(NAC)

## 9. 문제 해결

| 증상 | 확인 |
|---|---|
| 시작 시 `Unsafe production configuration` | 메시지의 항목(비밀값 길이/기본값/localhost IdP) 수정 |
| 로그인 후 바로 로그인 화면으로 돌아옴 | HTTPS 접속인지, `TRUST_PROXY=1`, 프록시의 `X-Forwarded-Proto` 확인 |
| `/saml/acs` 후 `sso=failed` | 서버 로그 `SAML response rejected` 사유: 인증서 불일치, 시간 오차, Audience(Entity ID) 불일치 등 |
| JSP 에서 로그인 반복 | `clientSecret` 일치 여부, `ALLOWED_RETURN_ORIGINS`, Tomcat 에서 SSO 서버 HTTPS 신뢰 |
| 429 Too Many Requests | 같은 IP 에서 요청 과다. 프록시 뒤에서 모든 사용자가 같은 IP 로 보이면 `TRUST_PROXY` 확인 |
