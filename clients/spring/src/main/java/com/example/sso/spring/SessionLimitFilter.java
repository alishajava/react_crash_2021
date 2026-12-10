package com.example.sso.spring;

import java.io.IOException;
import javax.servlet.FilterChain;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Absolute session lifetime of THIS system (idle time is server.servlet.session.timeout).
 * The timer belongs to the current login: a different login in the same browser (partner then employee, or the
 * reverse) starts a new timer. When it runs out the user is sent back to the login they came from.
 */
public class SessionLimitFilter extends OncePerRequestFilter {
    static final String LOGIN_AT = "SSO_LOGIN_AT";
    static final String LOGIN_ID = "SSO_LOGIN_ID";
    private final long maxMillis;
    private final String employeeRegistrationId;
    private final String partnerRegistrationId;

    public SessionLimitFilter(int minutes) {
        this(minutes, "keycloak", "partner-sso");
    }

    public SessionLimitFilter(int minutes, String employeeRegistrationId, String partnerRegistrationId) {
        this.maxMillis = minutes * 60_000L;
        this.employeeRegistrationId = employeeRegistrationId;
        this.partnerRegistrationId = partnerRegistrationId;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        HttpSession session = req.getSession(false);
        if (maxMillis > 0 && session != null && auth != null && auth.isAuthenticated()
                && !"anonymousUser".equals(auth.getPrincipal())) {
            String reg = auth instanceof OAuth2AuthenticationToken
                ? ((OAuth2AuthenticationToken) auth).getAuthorizedClientRegistrationId() : "form";
            String id = reg + "|" + auth.getName();
            Object at = session.getAttribute(LOGIN_AT);
            if (at == null || !id.equals(session.getAttribute(LOGIN_ID))) {
                session.setAttribute(LOGIN_AT, System.currentTimeMillis());   // new login -> new timer
                session.setAttribute(LOGIN_ID, id);
            } else if (System.currentTimeMillis() - (Long) at > maxMillis) {
                session.invalidate();
                SecurityContextHolder.clearContext();
                String target = partnerRegistrationId.equals(reg) ? "/oauth2/authorization/" + partnerRegistrationId
                    : "form".equals(reg) ? "/partner/login"
                    : "/oauth2/authorization/" + employeeRegistrationId;
                res.sendRedirect(req.getContextPath() + target);
                return;
            }
        }
        chain.doFilter(req, res);
    }
}
