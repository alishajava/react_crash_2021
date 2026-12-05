# Nexacro (HTML5 runtime)

Nexacro itself has no SAML support, so the login happens in the **Java web app that serves the Nexacro page**,
using the same `SsoFilter` as for JSP (see `../jsp/README.md`). Nexacro then reads the user from the HTTP session.

```
browser ─GET launcher page─▶ SsoFilter ─(no session)─▶ SSO server ─▶ IdP ─▶ back with ?ticket ─▶ session
Nexacro form ─transaction─▶ /sso/userinfo.jsp ─▶ ds_user (id, email, name, employeeId, department, title, manager, groups)
```

1. Set up `SsoFilter` as in `../jsp/` with `<url-pattern>/*</url-pattern>`, so the launcher page, the Nexacro resources and
   your service URLs all need a session. (Exclude public paths with `excludePaths` if you have any.)
2. Copy `userinfo.jsp` to e.g. `/sso/userinfo.jsp`. It returns the session user as a Nexacro XML dataset `ds_user`
   (or `ErrorCode -401` if there is no session).
3. In the Form, add a Dataset `ds_user` with the string columns
   `id, email, name, employeeId, department, title, manager, groups`, then:

```javascript
this.Form_onload = function (obj, e) {
    // URL: use the prefix of the Service you registered in the Environment if you have one (e.g. "svc::sso/userinfo.jsp")
    this.transaction("getUser", "/sso/userinfo.jsp", "", "ds_user=ds_user", "", "fnCallback");
};

this.fnCallback = function (svcID, errorCode, errorMsg) {
    if (errorCode < 0) {
        // 401 / no session: the SSO session expired. Reload the launcher page so SsoFilter sends the user to login.
        this.alert("Session expired: " + errorMsg);
        return;
    }
    if (svcID == "getUser") {
        var dept = this.ds_user.getColumn(0, "department");
        var groups = this.ds_user.getColumn(0, "groups").split(",");
    }
};
```

Notes
- Authorize on the server side (check `SSO_USER` / groups in your Nexacro services); hiding menus in the client is not security.
- The Nexacro **desktop/mobile runtime** (not a browser) can't follow the SAML redirects. Use the HTML5 runtime in a browser,
  or do the login in a system browser/WebView first; that case is not covered here.
- Not run in Nexacro: confirm the XML dataset format and `transaction()` usage in your Nexacro version.
