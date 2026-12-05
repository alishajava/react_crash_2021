<%@ page contentType="text/html;charset=UTF-8" language="java" %>
<%
    // Ends THIS app's session only. The IdP session (and other apps) stay signed in -- SLO is not implemented.
    session.invalidate();
    response.sendRedirect(request.getContextPath() + "/");
%>
