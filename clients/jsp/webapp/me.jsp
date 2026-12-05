<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%@ page import="java.util.Map" %>
<%!
    // Always escape user attributes before printing them into HTML.
    static String h(String s) {
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
%>
<%
    // SsoFilter guarantees we only get here when logged in.
    @SuppressWarnings("unchecked")
    Map<String, String> user = (Map<String, String>) session.getAttribute("SSO_USER");
%>
<!doctype html>
<html>
<head><meta charset="UTF-8"><title>SSO user</title></head>
<body>
  <h1>Signed in as <%= h(user.get("name")) %> (<%= h(user.get("email")) %>)</h1>
  <ul>
    <li>사번: <%= h(user.get("employeeId")) %></li>
    <li>부서: <%= h(user.get("department")) %></li>
    <li>직급: <%= h(user.get("title")) %></li>
    <li>관리자: <%= h(user.get("manager")) %></li>
    <li>그룹: <%= h(user.get("groups")) %></li>
  </ul>
  <a href="logout.jsp">Sign out</a>
</body>
</html>
