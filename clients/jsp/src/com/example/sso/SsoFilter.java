package com.example.sso;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import javax.servlet.Filter;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.ServletException;
import javax.servlet.ServletRequest;
import javax.servlet.ServletResponse;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

/**
 * Protects JSP/servlet URLs with SSO. Logged-in user is stored in the HTTP session as a
 * Map&lt;String,String&gt; under {@link #SESSION_USER}.
 *
 * Flow: no session -> redirect to SSO login (mode=ticket) -> SSO redirects back with ?ticket=...
 *       -> this filter verifies the ticket server-to-server -> creates a fresh session -> redirects to the clean URL.
 *
 * For Tomcat 10+ / Jakarta EE, change the javax.servlet imports to jakarta.servlet.
 */
public class SsoFilter implements Filter {
    public static final String SESSION_USER = "SSO_USER";
    /** Set by this filter (Long, epoch millis) when the SSO login created this app session. */
    public static final String SESSION_LOGIN_AT = "SSO_LOGIN_AT";
    /** Set by YOUR app-password page (Long, epoch millis) after it verified the app's own password. */
    public static final String SESSION_APP_PASSWORD_AT = "APP_PASSWORD_AT";

    private SsoClient client;
    private String appBaseUrl;
    private String logoutPath = "/sso/logout";
    /** Where the "employee SSO login" button points to (the filter redirects it to the SSO server). */
    private String ssoLoginPath = "/sso/login";
    /** Optional own login page (employee SSO button + partner ID/password form). Unset: go straight to SSO. */
    private String loginPage;
    /** Optional session attribute set by the app's own (partner) login. Its presence counts as logged in. */
    private String localAuthAttribute;
    /** This system's own session rules (every business system sets its own values in its own web.xml). */
    private long idleSeconds;      // 0 = container default (session-timeout in web.xml)
    private long absoluteMillis;   // 0 = no absolute limit: re-login after this long since the SSO login
    /** Optional second, app-specific password page. SSO says who you are; this page asks for the app's own password. */
    private String appPasswordPage;
    private long appPasswordMaxAgeMillis; // 0 = asked once per session
    private final List<String> excludes = new ArrayList<String>();
    /** path prefix -> groups (any one is enough). From init-param accessRules: "/admin=admins|hr;/report=hr". */
    private final Map<String, List<String>> rules = new java.util.LinkedHashMap<String, List<String>>();

    @Override
    public void init(FilterConfig cfg) throws ServletException {
        String ssoBaseUrl = required(cfg.getInitParameter("ssoBaseUrl"), "ssoBaseUrl");
        // Public URL of THIS app (scheme://host[:port], no context path). Fixed in config so that a forged
        // Host header can never decide where the user is sent back to.
        appBaseUrl = required(cfg.getInitParameter("appBaseUrl"), "appBaseUrl").replaceAll("/+$", "");
        String secret = cfg.getInitParameter("clientSecret");
        if (secret == null || secret.trim().isEmpty()) secret = System.getenv("SSO_CLIENT_SECRET");
        secret = required(secret, "clientSecret (init-param or SSO_CLIENT_SECRET env)");
        String ex = cfg.getInitParameter("excludePaths");
        if (ex != null) {
            for (String p : ex.split(",")) if (!p.trim().isEmpty()) excludes.add(p.trim());
        }
        String lp = cfg.getInitParameter("logoutPath");
        if (lp != null && !lp.trim().isEmpty()) logoutPath = lp.trim();
        String sl = cfg.getInitParameter("ssoLoginPath");
        if (sl != null && !sl.trim().isEmpty()) ssoLoginPath = sl.trim();
        String lg = cfg.getInitParameter("loginPage");
        if (lg != null && !lg.trim().isEmpty()) loginPage = lg.trim();
        String la = cfg.getInitParameter("localAuthAttribute");
        if (la != null && !la.trim().isEmpty()) localAuthAttribute = la.trim();
        idleSeconds = minutes(cfg.getInitParameter("idleTimeoutMinutes"), "idleTimeoutMinutes") * 60L;
        absoluteMillis = minutes(cfg.getInitParameter("absoluteTimeoutMinutes"), "absoluteTimeoutMinutes") * 60000L;
        String ap = cfg.getInitParameter("appPasswordPage");
        if (ap != null && !ap.trim().isEmpty()) appPasswordPage = ap.trim();
        appPasswordMaxAgeMillis = minutes(cfg.getInitParameter("appPasswordMaxAgeMinutes"), "appPasswordMaxAgeMinutes") * 60000L;
        String ar = cfg.getInitParameter("accessRules");
        if (ar != null) {
            for (String rule : ar.split(";")) {
                if (rule.trim().isEmpty()) continue;
                int eq = rule.indexOf('=');
                if (eq < 1) throw new ServletException("accessRules entry must look like /path=group1|group2 : " + rule);
                List<String> groups = new ArrayList<String>();
                for (String g : rule.substring(eq + 1).split("\\|")) if (!g.trim().isEmpty()) groups.add(g.trim());
                if (groups.isEmpty()) throw new ServletException("accessRules entry has no group: " + rule);
                rules.put(rule.substring(0, eq).trim(), groups);
            }
        }
        client = new SsoClient(ssoBaseUrl, secret, 5000);
    }

    @Override
    public void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) rq;
        HttpServletResponse res = (HttpServletResponse) rs;

        // The container's normalized path (decoded, no ;jsessionid, no "/../"): getRequestURI() is raw and
        // could make "/static/../admin" look like an excluded path.
        String path = (req.getServletPath() == null ? "" : req.getServletPath()) + (req.getPathInfo() == null ? "" : req.getPathInfo());
        // Single logout: end this app's session, then the SSO server ends the IdP session and sends the user back.
        if (path.equals(logoutPath)) {
            HttpSession old = req.getSession(false);
            if (old != null) old.invalidate();
            res.sendRedirect(client.logoutUrl(appBaseUrl + req.getContextPath() + "/"));
            return;
        }
        // The "employee SSO login" button: go to the SSO server and come back to returnTo (a path inside this app).
        if (path.equals(ssoLoginPath)) {
            res.sendRedirect(client.loginUrl(appBaseUrl + safeLocalPath(req.getParameter("returnTo"), req.getContextPath())));
            return;
        }
        if (loginPage != null && path.equals(loginPage)) { // the login page itself is always reachable
            chain.doFilter(rq, rs);
            return;
        }
        for (String p : excludes) {
            if (path.startsWith(p)) {
                chain.doFilter(rq, rs);
                return;
            }
        }

        HttpSession session = req.getSession(false);
        // Absolute lifetime of THIS system's session, counted from the SSO login (independent of other systems).
        if (session != null && absoluteMillis > 0 && session.getAttribute(SESSION_USER) != null) {
            Object at = session.getAttribute(SESSION_LOGIN_AT);
            if (!(at instanceof Long) || System.currentTimeMillis() - ((Long) at).longValue() > absoluteMillis) {
                session.invalidate();
                session = null; // continue as "not logged in": the user is sent through SSO again
            }
        }
        if (session != null && session.getAttribute(SESSION_USER) != null) {
            @SuppressWarnings("unchecked")
            Map<String, String> u = (Map<String, String>) session.getAttribute(SESSION_USER);
            if (!allowed(path, u)) {
                res.sendError(HttpServletResponse.SC_FORBIDDEN, "Not in a required group");
                return;
            }
            // Second, app-specific password (the SSO password is not enough for this system)
            if (appPasswordPage != null && !path.equals(appPasswordPage) && !appPasswordFresh(session)) {
                if ("GET".equals(req.getMethod()) && !"XMLHttpRequest".equals(req.getHeader("X-Requested-With"))) {
                    res.sendRedirect(req.getContextPath() + appPasswordPage + "?returnTo=" + enc(selfPath(req)));
                } else {
                    res.sendError(HttpServletResponse.SC_FORBIDDEN, "App password required");
                }
                return;
            }
            chain.doFilter(rq, rs);
            return;
        }

        // Partner who logged in with the app's own ID/password: has no groups, so group rules keep them out.
        if (session != null && localAuthAttribute != null && session.getAttribute(localAuthAttribute) != null) {
            if (!allowed(path, new java.util.HashMap<String, String>())) {
                res.sendError(HttpServletResponse.SC_FORBIDDEN, "Not in a required group");
                return;
            }
            chain.doFilter(rq, rs);
            return;
        }

        boolean isGet = "GET".equals(req.getMethod());
        String ticket = req.getParameter("ticket");
        if (isGet && ticket != null) {
            Map<String, String> user;
            try {
                user = client.verify(ticket);
            } catch (IOException e) {
                res.sendError(HttpServletResponse.SC_BAD_GATEWAY, "SSO server unavailable");
                return;
            }
            if (user != null) {
                if (session != null) session.invalidate(); // prevent session fixation
                HttpSession fresh = req.getSession(true);
                fresh.setAttribute(SESSION_USER, user);
                fresh.setAttribute(SESSION_LOGIN_AT, Long.valueOf(System.currentTimeMillis()));
                if (idleSeconds > 0) fresh.setMaxInactiveInterval((int) idleSeconds); // this system's own idle timeout
                res.sendRedirect(selfPath(req)); // same URL without the ticket
                return;
            }
        }

        // Not logged in. Ajax / POST (e.g. Nexacro transactions) get 401 instead of a redirect.
        if (!isGet || "XMLHttpRequest".equals(req.getHeader("X-Requested-With"))) {
            res.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        if (loginPage != null) {
            res.sendRedirect(req.getContextPath() + loginPage + "?returnTo=" + enc(selfPath(req)));
            return;
        }
        res.sendRedirect(client.loginUrl(appBaseUrl + selfPath(req)));
    }

    private boolean appPasswordFresh(HttpSession session) {
        Object at = session.getAttribute(SESSION_APP_PASSWORD_AT);
        if (!(at instanceof Long)) return false;
        return appPasswordMaxAgeMillis <= 0 || System.currentTimeMillis() - ((Long) at).longValue() <= appPasswordMaxAgeMillis;
    }

    private static long minutes(String v, String name) throws ServletException {
        if (v == null || v.trim().isEmpty()) return 0;
        try {
            long n = Long.parseLong(v.trim());
            if (n < 0) throw new NumberFormatException();
            return n;
        } catch (NumberFormatException e) {
            throw new ServletException(name + " must be a whole number of minutes (0 = off): " + v);
        }
    }

    /** A path inside this app (starts with the context path, no scheme/host); anything else becomes the app home. */
    static String safeLocalPath(String v, String contextPath) {
        String home = contextPath + "/";
        if (v == null || v.isEmpty() || !v.startsWith("/") || v.startsWith("//") || v.indexOf('\\') >= 0) return home;
        for (int i = 0; i < v.length(); i++) if (v.charAt(i) < 0x20) return home;
        if (contextPath.length() > 0 && !(v.equals(contextPath) || v.startsWith(contextPath + "/") || v.startsWith(contextPath + "?"))) return home;
        return v;
    }

    private static String enc(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    /** True when no rule matches the path, or the user is in at least one group of every matching rule. */
    boolean allowed(String path, Map<String, String> user) {
        for (Map.Entry<String, List<String>> r : rules.entrySet()) {
            String prefix = r.getKey();
            if (!(path.equals(prefix) || path.startsWith(prefix.endsWith("/") ? prefix : prefix + "/"))) continue;
            String g = user.get("groups");
            boolean ok = false;
            if (g != null) {
                for (String have : g.split(",")) if (r.getValue().contains(have.trim())) ok = true;
            }
            if (!ok) return false;
        }
        return true;
    }

    @Override
    public void destroy() {}

    /** Request path + query, without ;jsessionid and without the ticket parameter. */
    private static String selfPath(HttpServletRequest req) {
        String uri = req.getRequestURI();
        int semi = uri.indexOf(';');
        if (semi >= 0) uri = uri.substring(0, semi);
        String q = req.getQueryString();
        StringBuilder kept = new StringBuilder();
        if (q != null) {
            for (String part : q.split("&")) {
                if (part.isEmpty() || part.equals("ticket") || part.startsWith("ticket=")) continue;
                if (kept.length() > 0) kept.append('&');
                kept.append(part);
            }
        }
        return kept.length() == 0 ? uri : uri + "?" + kept;
    }

    private static String required(String v, String name) throws ServletException {
        if (v == null || v.trim().isEmpty()) throw new ServletException("SsoFilter: missing " + name);
        return v.trim();
    }
}
