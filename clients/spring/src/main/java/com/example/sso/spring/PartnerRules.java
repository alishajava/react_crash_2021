package com.example.sso.spring;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Map;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

/** Who may log in through the EXISTING partner SSO (OIDC or plain OAuth2). Employees must not: they would skip NAC + OTP. */
final class PartnerRules {
    private PartnerRules() { }

    static void check(Map<String, Object> attrs, PartnerProperties p) {
        if (!p.getAllowRule().trim().isEmpty() && !SsoOidcUserService.matches(attrs, p.getAllowRule())) {
            throw denied("partner_not_allowed");
        }
        if (!p.getDenyRule().trim().isEmpty() && SsoOidcUserService.matches(attrs, p.getDenyRule())) {
            throw denied("employee_must_use_new_sso");
        }
        Object email = attrs.get(p.getEmailAttribute());
        if (email != null) {
            String e = String.valueOf(email).toLowerCase();
            for (String d : p.getDenyEmailDomains()) {
                if (e.endsWith("@" + d.trim().toLowerCase())) throw denied("employee_must_use_new_sso");
            }
        }
    }

    /** a fresh list on purpose: no ROLE_USER / OIDC_USER / OAUTH2_USER defaults and never SSO_LOGIN */
    static Collection<GrantedAuthority> authorities() {
        Collection<GrantedAuthority> a = new ArrayList<>();
        a.add(new SimpleGrantedAuthority(SsoOidcUserService.PARTNER_SSO_LOGIN));
        a.add(new SimpleGrantedAuthority("ROLE_PARTNER"));
        return a;
    }

    static OAuth2AuthenticationException denied(String code) {
        return new OAuth2AuthenticationException(new OAuth2Error(code, "Login refused: " + code, null), "Login refused: " + code);
    }
}
