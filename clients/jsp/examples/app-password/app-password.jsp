<%@ page contentType="text/html;charset=UTF-8" language="java" import="java.security.MessageDigest,java.security.spec.KeySpec,javax.crypto.SecretKeyFactory,javax.crypto.spec.PBEKeySpec,java.util.Map,com.example.sso.SsoFilter" %>
<%!
    // EXAMPLE ONLY. In a real system the app password hash lives in the app's own DB (per user), is set/changed
    // through the app's own screens, and failed attempts are counted per user in the DB. The demo password below is
    // "app-pass-1234" for every SSO user, hashed with PBKDF2 so the example does not teach plain-text comparison.
    static final byte[] SALT = "demo-salt-change".getBytes();
    static byte[] hash(String pw) throws Exception {
        KeySpec spec = new PBEKeySpec(pw.toCharArray(), SALT, 100000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
    }
%>
<%
    request.setCharacterEncoding("UTF-8");
    @SuppressWarnings("unchecked")
    Map<String, String> user = (Map<String, String>) session.getAttribute(SsoFilter.SESSION_USER); // set by SsoFilter
    String back = request.getParameter("returnTo");
    if (back == null || !back.startsWith("/") || back.startsWith("//") || back.indexOf('\\') >= 0) back = request.getContextPath() + "/";
    String error = null;
    if ("POST".equals(request.getMethod())) {
        Integer fails = (Integer) session.getAttribute("APP_PW_FAILS");
        if (fails != null && fails.intValue() >= 5) {
            error = "시도 횟수를 초과했습니다. 다시 로그인한 뒤 시도하세요.";
        } else {
            boolean ok = MessageDigest.isEqual(hash("app-pass-1234"), hash(String.valueOf(request.getParameter("pw"))));
            if (ok) {
                session.removeAttribute("APP_PW_FAILS");
                session.setAttribute(SsoFilter.SESSION_APP_PASSWORD_AT, Long.valueOf(System.currentTimeMillis()));
                response.sendRedirect(back);
                return;
            }
            session.setAttribute("APP_PW_FAILS", Integer.valueOf(fails == null ? 1 : fails.intValue() + 1));
            error = "비밀번호가 올바르지 않습니다.";
        }
    }
%>
<!doctype html>
<html><head><meta charset="utf-8"><title>업무 시스템 비밀번호</title></head>
<body>
<h1>업무 시스템 비밀번호</h1>
<p><%= user == null ? "" : user.get("name") %> 님, 이 시스템은 통합 비밀번호와 별도로 <b>시스템 전용 비밀번호</b>가 필요합니다.</p>
<% if (error != null) { %><p style="color:#b00"><%= error %></p><% } %>
<form method="post" action="<%= request.getContextPath() %>/app-password.jsp">
  <input type="hidden" name="returnTo" value="<%= back.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;") %>">
  <p><label>시스템 비밀번호 <input name="pw" type="password" autocomplete="current-password"></label></p>
  <p><button>확인</button></p>
</form>
</body></html>
