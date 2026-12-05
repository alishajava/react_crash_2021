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

    private SsoClient client;
    private String appBaseUrl;
    private final List<String> excludes = new ArrayList<String>();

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
        client = new SsoClient(ssoBaseUrl, secret, 5000);
    }

    @Override
    public void doFilter(ServletRequest rq, ServletResponse rs, FilterChain chain) throws IOException, ServletException {
        HttpServletRequest req = (HttpServletRequest) rq;
        HttpServletResponse res = (HttpServletResponse) rs;

        String path = req.getRequestURI().substring(req.getContextPath().length());
        for (String p : excludes) {
            if (path.startsWith(p)) {
                chain.doFilter(rq, rs);
                return;
            }
        }

        HttpSession session = req.getSession(false);
        if (session != null && session.getAttribute(SESSION_USER) != null) {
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
                req.getSession(true).setAttribute(SESSION_USER, user);
                res.sendRedirect(selfPath(req)); // same URL without the ticket
                return;
            }
        }

        // Not logged in. Ajax / POST (e.g. Nexacro transactions) get 401 instead of a redirect.
        if (!isGet || "XMLHttpRequest".equals(req.getHeader("X-Requested-With"))) {
            res.sendError(HttpServletResponse.SC_UNAUTHORIZED);
            return;
        }
        res.sendRedirect(client.loginUrl(appBaseUrl + selfPath(req)));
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
