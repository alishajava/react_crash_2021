# JSP / Servlet

1. Compile `src/com/example/sso/*.java` (Java 8+, Servlet 3/4 API) into `WEB-INF/classes` or a jar in `WEB-INF/lib`.
   Tomcat 10+/Jakarta: change `javax.servlet` to `jakarta.servlet` in `SsoFilter.java`.
2. Add the filter from `webapp/web.xml.snippet` to `WEB-INF/web.xml` and set
   `ssoBaseUrl`, `appBaseUrl`, and the secret (env `SSO_CLIENT_SECRET` or init-param `clientSecret`).
3. Read the user in any JSP/servlet: `Map<String,String> user = (Map<String,String>) session.getAttribute("SSO_USER");`
   Keys: `id`, `email`, `name`, `employeeId`, `department`, `title`, `manager`, `groups` (comma-separated).
   See `webapp/me.jsp` (escapes values) and `webapp/logout.jsp`.
4. On the SSO server: add this app's origin to `ALLOWED_RETURN_ORIGINS` and set the same `SSO_CLIENT_SECRET`.

Behavior of `SsoFilter`:
- Logged in (session has `SSO_USER`) → passes through.
- `GET` without session → redirect to the SSO login; the ticket that comes back is verified server-to-server,
  the old session is discarded (no session fixation) and a new one is created, then the browser is redirected to the clean URL.
- `POST` / Ajax without session → **401** (no redirect), so transactions don't receive login HTML.
- `appBaseUrl` is fixed in config; the `Host` header is never used to build the return URL.
- If the SSO server is down → **502**. If the SSO server's certificate is private, import its CA into the JVM truststore.
- Logout (`logout.jsp`) ends this app's session only; single logout is not implemented.

Tests: `cd server && npm test` (Java client against the real server; the filter test runs when
`SERVLET_API_JAR=/path/to/javax.servlet-api-4.0.1.jar` is set).
