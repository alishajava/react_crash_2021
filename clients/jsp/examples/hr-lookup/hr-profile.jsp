<%@ page contentType="text/html;charset=UTF-8" language="java" import="java.util.Map,com.example.sso.SsoFilter,com.example.hr.HrRepository" %>
<%!
    static String h(String s) { // HTML-escape everything that comes from SSO or the database
        if (s == null) return "";
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
%>
<%
    // Example: show who is logged in (from SSO) plus department/title (from the synced HR table).
    @SuppressWarnings("unchecked")
    Map<String, String> sso = (Map<String, String>) session.getAttribute(SsoFilter.SESSION_USER);
    Map<String, String> hr = null;
    String problem = null;
    try {
        hr = HrRepository.fromJndi("jdbc/hr").forSession(session, sso, 30); // re-read every 30 minutes
    } catch (Exception e) {
        problem = "인사 DB를 읽지 못했습니다."; // log e on the server; do not show details to the user
    }
%>
<!doctype html>
<html><head><meta charset="utf-8"><title>내 정보</title></head>
<body>
<h1><%= h(sso.get("name")) %> (<%= h(sso.get("email")) %>)</h1>
<% if (problem != null) { %>
  <p><%= problem %></p>
<% } else if (hr == null) { %>
  <p>아직 인사 정보가 동기화되지 않았습니다. (신규 입사자는 다음 동기화 이후에 표시됩니다.)</p>
<% } else if (!"true".equals(hr.get("active"))) { %>
  <p>재직 중인 직원이 아닙니다. 접근이 제한될 수 있습니다.</p>
<% } else { %>
  <p>부서: <%= h(hr.get("department")) %> / 직급: <%= h(hr.get("title")) %></p>
<% } %>
</body></html>
