# Getting Started with Create React App

This project was bootstrapped with [Create React App](https://github.com/facebook/create-react-app).

## Available Scripts

In the project directory, you can run:

### `npm start`

Runs the app in the development mode.\
Open [http://localhost:3000](http://localhost:3000) to view it in your browser.

The page will reload when you make changes.\
You may also see any lint errors in the console.

### `npm test`

Launches the test runner in the interactive watch mode.\
See the section about [running tests](https://facebook.github.io/create-react-app/docs/running-tests) for more information.

### `npm run build`

Builds the app for production to the `build` folder.\
It correctly bundles React in production mode and optimizes the build for the best performance.

The build is minified and the filenames include the hashes.\
Your app is ready to be deployed!

See the section about [deployment](https://facebook.github.io/create-react-app/docs/deployment) for more information.

### `npm run eject`

**Note: this is a one-way operation. Once you `eject`, you can't go back!**

If you aren't satisfied with the build tool and configuration choices, you can `eject` at any time. This command will remove the single build dependency from your project.

Instead, it will copy all the configuration files and the transitive dependencies (webpack, Babel, ESLint, etc) right into your project so you have full control over them. All of the commands except `eject` will still work, but they will point to the copied scripts so you can tweak them. At this point you're on your own.

You don't have to ever use `eject`. The curated feature set is suitable for small and middle deployments, and you shouldn't feel obligated to use this feature. However we understand that this tool wouldn't be useful if you couldn't customize it when you are ready for it.

## Learn More

You can learn more in the [Create React App documentation](https://facebook.github.io/create-react-app/docs/getting-started).

To learn React, check out the [React documentation](https://reactjs.org/).

### Code Splitting

This section has moved here: [https://facebook.github.io/create-react-app/docs/code-splitting](https://facebook.github.io/create-react-app/docs/code-splitting)

### Analyzing the Bundle Size

This section has moved here: [https://facebook.github.io/create-react-app/docs/analyzing-the-bundle-size](https://facebook.github.io/create-react-app/docs/analyzing-the-bundle-size)

### Making a Progressive Web App

This section has moved here: [https://facebook.github.io/create-react-app/docs/making-a-progressive-web-app](https://facebook.github.io/create-react-app/docs/making-a-progressive-web-app)

### Advanced Configuration

This section has moved here: [https://facebook.github.io/create-react-app/docs/advanced-configuration](https://facebook.github.io/create-react-app/docs/advanced-configuration)

### Deployment

This section has moved here: [https://facebook.github.io/create-react-app/docs/deployment](https://facebook.github.io/create-react-app/docs/deployment)

### `npm run build` fails to minify

This section has moved here: [https://facebook.github.io/create-react-app/docs/troubleshooting#npm-run-build-fails-to-minify](https://facebook.github.io/create-react-app/docs/troubleshooting#npm-run-build-fails-to-minify)

## SAML SSO

SAML은 서버 쪽 Service Provider가 필요해서 `server/`에 작은 Express 앱(`@node-saml/passport-saml`)을 두었습니다.
CRA 개발 서버는 `src/setupProxy.js`로 `/api`, `/saml` 요청을 이 서버에 전달합니다(대상은 `SSO_SERVER_URL`로 바꿀 수 있음).

**IdP 없이 바로 시험하기 (Docker 불필요)**: 개발용 가짜 IdP가 들어 있습니다.

```bash
npm install && cd server && npm install   # 의존성 설치
npm run dev-idp                            # 터미널 1: 가짜 IdP (8080). 처음 실행하면 server/.env를 만들어 줍니다
npm start                                  # 터미널 2 (server/): SSO 서버 (4000)
# 터미널 3, 저장소 루트에서:
npm start                                  # React (3000)
```
`http://localhost:3000`에서 "Sign in with SSO"를 누르면 가짜 IdP 화면이 뜨고, 사용자를 고르면 로그인됩니다.
사용자와 인사 정보는 `server/dev-idp/users.json`에서 바꿀 수 있습니다.
가짜 IdP는 **비밀번호를 확인하지 않는 개발 전용**입니다. 운영 환경에서는 절대 사용하지 마세요(`NODE_ENV=production`이면 실행을 거부합니다).

**실제 IdP 사용하기**
1. `cd server && cp .env.example .env` 후 `SAML_ENTRY_POINT`, `SAML_IDP_CERT`, `SESSION_SECRET`을 채웁니다.
   서버가 `server/.env`를 자동으로 읽습니다(이미 설정된 환경변수가 우선). JSON 값은 작은따옴표로 감싸세요.
2. `npm start`(server/, 포트 4000), 그다음 저장소 루트에서 `npm start`(포트 3000).
3. IdP에 `http://localhost:3000/saml/metadata`로 SP를 등록합니다
   (ACS URL: `http://localhost:3000/saml/acs`, Entity ID = `SAML_ISSUER`).

엔드포인트: `GET /saml/login`, `POST /saml/acs`, `GET /saml/metadata`, `GET /api/me`, `POST /api/logout`.
운영에서는 둘을 같은 도메인 아래 HTTPS로 서비스하세요(`NODE_ENV=production`이면 쿠키에 `secure`가 붙습니다).

### 인사 정보 (NAC)

SAML 로그인 후 서버가 `employeeId`, `department`, `title`, `manager`, `groups`(`/api/me`로 반환)를
SAML 속성(`SAML_ATTR_MAP`)에서 만들고, `NAC_API_URL`이 설정되어 있으면 NAC REST API로도 조회합니다(NAC 값이 우선).
NAC JSON 응답의 매핑은 `NAC_FIELD_MAP` / `NAC_RESPONSE_ROOT`로 지정합니다. NAC 호출이 실패해도 로그인은
SAML 속성만으로 성공합니다(경고 로그를 남김). 자세한 설정은 `server/.env.example`을 보세요.

#### Cisco ISE

`NAC_PRESET=cisco-ise`를 설정합니다(`server/.env.example` 참고).
`GET {NAC_BASE_URL}/ers/config/internaluser/name/{user}`를 호출하고 `InternalUser`를 읽습니다.

ISE에서: Administration → System → Settings → API Settings에서 **ERS (Read)**를 켭니다. `NAC_API_USER`용으로
*ERS Operator* 그룹의 관리자를 만들고, 인사 값을 사용자 커스텀 속성으로 추가합니다
(Administration → Identity Management → Settings → User Custom Attributes: `employeeId`,
`department`, `title`, `manager`). ERS는 Identity Group을 GUID로 돌려주므로 `NAC_GROUP_MAP`으로 이름에 매핑하세요.

#### `/mc2/rest` 형식 NAC

REST API가 `https://NAC:8443/mc2/rest/...` 에 있고 API Key를 `?apiKey=` 로 받는 NAC는 `NAC_PRESET=nac-mc2`,
`NAC_BASE_URL`, `NAC_API_KEY`를 설정합니다. `GET /mc2/rest/users/{사번}`을 호출해 `user_dept`, `user_position` 등을 읽습니다.
API Key는 조회 전용 관리자 계정으로 발급받고, 로그에는 남지 않습니다. 인사 정보 일괄 동기화는 `hr-sync-spring`의 `nac-mc2` 프로필을 보세요.
제한: ERS는 ISE *내부* 사용자만 조회하며 AD/LDAP 사용자는 조회하지 못합니다. 사용자가 AD에 있다면
인사 정보를 SAML 응답에 담아 받으세요(`SAML_ATTR_MAP`).

### Vue, JSP, 넥사크로에서 SSO 사용하기

[`clients/README.md`](clients/README.md)를 보세요. Vue 3 도우미(`clients/vue`), JSP/서블릿용 Java `SsoFilter`
(`clients/jsp`), 넥사크로 연동(`clients/nexacro`), Spring Security 직접 연동 예제([`clients/spring`](clients/spring/README.md))가 있습니다. 서버에는 `ALLOWED_RETURN_ORIGINS`
(JSP/넥사크로는 `SSO_CLIENT_SECRET`도)가 필요합니다. `server/.env.example`을 참고하세요.

## 추가 문서

- 인사정보 동기화(REST 또는 DB View → DB)와 SSO 의 역할: [docs/hr-sync.md](docs/hr-sync.md) · Java/Spring 배치: [hr-sync-spring](hr-sync-spring/README.md)
- Keycloak 담당자 요청서: [docs/request-keycloak-admin.md](docs/request-keycloak-admin.md)
- OIDC + OTP(MFA)는 [docs/keycloak.md](docs/keycloak.md) 의 "4-1" 항목
- Keycloak을 IdP로 쓰기: [docs/keycloak.md](docs/keycloak.md) (설정 파일 `keycloak/realm-sso-demo.json`)
- 운영 배포 (Windows): [docs/deployment-windows.md](docs/deployment-windows.md), 설정 예시 `server/.env.production.example`
- IdP 업체 요청 체크리스트: [docs/request-idp.md](docs/request-idp.md)
- NAC 요청 체크리스트: [docs/request-nac.md](docs/request-nac.md)
- 그룹별 접근 제어: [clients/README.md](clients/README.md#그룹별-접근-제어-권한)
