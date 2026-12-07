<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%
    // Example login page: employees use SSO, business partners use the app's own ID/password.
    String back = request.getParameter("returnTo");
    if (back == null || !back.startsWith("/") || back.startsWith("//") || back.indexOf('\\') >= 0) back = request.getContextPath() + "/";
    String err = request.getParameter("error");
%>
<!doctype html>
<html><head><meta charset="utf-8"><title>로그인</title></head>
<body>
<h1>로그인</h1>

<h2>임직원</h2>
<p><a href="<%= request.getContextPath() %>/sso/login?returnTo=<%= java.net.URLEncoder.encode(back, "UTF-8") %>">SSO로 로그인</a></p>

<h2>사업·협력사</h2>
<% if (err != null) { %><p style="color:#b00">아이디 또는 비밀번호가 올바르지 않습니다.</p><% } %>
<form method="post" action="<%= request.getContextPath() %>/partner-login.jsp">
  <input type="hidden" name="returnTo" value="<%= back.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;") %>">
  <p><label>아이디 <input name="id" autocomplete="username"></label></p>
  <p><label>비밀번호 <input name="pw" type="password" autocomplete="current-password"></label></p>
  <p><button>로그인</button></p>
</form>
</body></html>
