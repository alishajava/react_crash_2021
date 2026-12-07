<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%
    // Single logout: SsoFilter ends this app's session at /sso/logout, then the SSO server ends the IdP session
    // (when the IdP supports it) and sends the user back to the app's home page.
    response.sendRedirect(request.getContextPath() + "/sso/logout");
%>
