<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%
    // EXAMPLE ONLY. Real apps check the ID/password against their own user table (hashed with bcrypt/argon2,
    // never plain text) and add lockout after repeated failures. The demo account below exists to try the flow.
    request.setCharacterEncoding("UTF-8");
    String id = request.getParameter("id");
    String pw = request.getParameter("pw");
    String back = request.getParameter("returnTo");
    if (back == null || !back.startsWith("/") || back.startsWith("//") || back.indexOf('\\') >= 0) back = request.getContextPath() + "/";
    if ("partner".equals(id) && "partner1234".equals(pw)) {
        HttpSession old = request.getSession(false);
        if (old != null) old.invalidate();                          // prevent session fixation
        request.getSession(true).setAttribute("LOCAL_USER", id);    // = localAuthAttribute in web.xml
        response.sendRedirect(back);
    } else {
        response.sendRedirect(request.getContextPath() + "/login.jsp?error=1&returnTo=" + java.net.URLEncoder.encode(back, "UTF-8"));
    }
%>
