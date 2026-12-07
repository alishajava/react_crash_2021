package com.example.sso.spring;

import java.io.IOException;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Absolute session lifetime of THIS system (idle time is server.servlet.session.timeout). */
public class SessionLimitFilter extends OncePerRequestFilter {
    static final String LOGIN_AT = "SSO_LOGIN_AT";
    private final long maxMillis;

    public SessionLimitFilter(int minutes) {
        this.maxMillis = minutes * 60_000L;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = req.getSession(false);
        if (maxMillis > 0 && session != null && auth != null && auth.isAuthenticated()
                && !"anonymousUser".equals(auth.getPrincipal())) {
            Object at = session.getAttribute(LOGIN_AT);
            if (at == null) {
                session.setAttribute(LOGIN_AT, System.currentTimeMillis());
            } else if (System.currentTimeMillis() - (Long) at > maxMillis) {
                session.invalidate();
                SecurityContextHolder.clearContext();
                res.sendRedirect(req.getContextPath() + "/oauth2/authorization/keycloak");
                return;
            }
        }
        chain.doFilter(req, res);
    }
}
