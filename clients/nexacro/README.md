# 넥사크로 (HTML5 런타임)

넥사크로 자체에는 SAML 기능이 없으므로, 로그인은 **넥사크로 화면을 서비스하는 Java 웹앱**에서 JSP와 같은
`SsoFilter`로 처리합니다(`../jsp/README.md` 참고). 넥사크로는 HTTP 세션에서 사용자 정보를 읽습니다.

```
브라우저 ─GET 런처 페이지─▶ SsoFilter ─(세션 없음)─▶ SSO 서버 ─▶ IdP ─▶ ?ticket과 함께 복귀 ─▶ 세션 생성
넥사크로 폼 ─transaction─▶ /sso/userinfo.jsp ─▶ ds_user (id, email, name, employeeId, department, title, manager, groups)
```

1. `../jsp/`처럼 `SsoFilter`를 설정하고 `<url-pattern>/*</url-pattern>`로 매핑합니다. 런처 페이지, 넥사크로 리소스,
   서비스 URL이 모두 세션을 요구하게 됩니다(공개해야 하는 경로가 있으면 `excludePaths`로 제외).
2. `userinfo.jsp`를 예를 들어 `/sso/userinfo.jsp`에 복사합니다. 세션 사용자를 넥사크로 XML 데이터셋 `ds_user`로
   돌려줍니다(세션이 없으면 `ErrorCode -401`).
   (`clients/jsp`의 데모를 빌드하면 `/sso-demo/sso/userinfo.jsp`로 배포되어 브라우저로 XML 출력을 확인할 수 있습니다.)
3. 폼에 문자열 컬럼 `id, email, name, employeeId, department, title, manager, groups`를 가진 Dataset `ds_user`를
   추가한 뒤 다음과 같이 호출합니다.

```javascript
this.Form_onload = function (obj, e) {
    // URL: Environment에 등록한 Service의 prefix가 있으면 그것을 사용하세요 (예: "svc::sso/userinfo.jsp")
    this.transaction("getUser", "/sso/userinfo.jsp", "", "ds_user=ds_user", "", "fnCallback");
};

this.fnCallback = function (svcID, errorCode, errorMsg) {
    if (errorCode < 0) {
        // 401 / 세션 없음: SSO 세션이 만료된 경우입니다. 런처 페이지를 새로고침하면 SsoFilter가 로그인으로 보냅니다.
        this.alert("세션이 만료되었습니다: " + errorMsg);
        return;
    }
    if (svcID == "getUser") {
        var dept = this.ds_user.getColumn(0, "department");
        var groups = this.ds_user.getColumn(0, "groups").split(",");
    }
};
```

참고
- 권한 검사는 서버에서 하세요(넥사크로 서비스에서 `SSO_USER`/그룹을 확인). 클라이언트에서 메뉴를 숨기는 것은 보안이 아닙니다.
- 넥사크로 **데스크톱/모바일 런타임**(브라우저가 아님)은 SAML 리다이렉트를 따라갈 수 없습니다. 브라우저의 HTML5 런타임을 쓰거나,
  시스템 브라우저/WebView에서 먼저 로그인하세요. 이 경우는 여기서 다루지 않습니다.
- 넥사크로에서 실행해 보지 못했습니다. 사용 중인 넥사크로 버전에서 XML 데이터셋 형식과 `transaction()` 사용법을 확인하세요.
