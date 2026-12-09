package com.example.sso.spring;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

class PartnerRulesTest {
    private static OidcUser user(String... kv) {
        Map<String, Object> c = new HashMap<>();
        c.put("sub", "u1");
        for (int i = 0; i < kv.length; i += 2) c.put(kv[i], kv[i + 1]);
        OidcIdToken t = new OidcIdToken("t", Instant.now(), Instant.now().plusSeconds(60), c);
        return new DefaultOidcUser(Collections.emptyList(), t);
    }

    private static PartnerProperties sso(String allow, String deny, String... domains) {
        PartnerProperties p = new PartnerProperties();
        p.setLoginMode("sso");
        p.setAllowRule(allow);
        p.setDenyRule(deny);
        p.setDenyEmailDomains(Arrays.asList(domains));
        return p;
    }

    private static String code(Runnable r) {
        return assertThrows(OAuth2AuthenticationException.class, r::run).getError().getErrorCode();
    }

    @Test void partnerGetsOnlyPartnerAuthorities() {
        SsoOidcUserService s = new SsoOidcUserService(new SsoProperties(), sso("userType:PARTNER|VENDOR", ""));
        OidcUser u = user("userType", "VENDOR", "email", "p1@partner.example");
        OidcUser out = s.partnerUser(u, u.getIdToken());
        assertTrue(out.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch("ROLE_PARTNER"::equals));
        assertTrue(out.getAuthorities().stream().map(GrantedAuthority::getAuthority).noneMatch(SsoOidcUserService.SSO_LOGIN::equals));
        assertTrue(out.getAuthorities().stream().map(GrantedAuthority::getAuthority).noneMatch(a -> a.equals("ROLE_USER") || a.equals("OIDC_USER")));
    }

    @Test void employeesInTheExistingSsoAreRefused() {
        SsoOidcUserService allow = new SsoOidcUserService(new SsoProperties(), sso("userType:PARTNER", ""));
        OidcUser emp = user("userType", "EMP", "email", "hong@corp.example");
        assertEquals("partner_not_allowed", code(() -> allow.partnerUser(emp, emp.getIdToken())));
        OidcUser none = user("email", "x@partner.example"); // claim missing -> not allowed
        assertEquals("partner_not_allowed", code(() -> allow.partnerUser(none, none.getIdToken())));

        SsoOidcUserService deny = new SsoOidcUserService(new SsoProperties(), sso("", "userType:EMP"));
        assertEquals("employee_must_use_new_sso", code(() -> deny.partnerUser(emp, emp.getIdToken())));

        SsoOidcUserService domain = new SsoOidcUserService(new SsoProperties(), sso("", "", "corp.example"));
        OidcUser mail = user("email", "Hong@CORP.example");
        assertEquals("employee_must_use_new_sso", code(() -> domain.partnerUser(mail, mail.getIdToken())));
        OidcUser sub = user("email", "a@notcorp.example"); // only the exact domain, not a suffix of another name
        domain.partnerUser(sub, sub.getIdToken());
    }

    @Test void ssoModeWithoutAnyRuleRefusesToStart() {
        PartnerProperties p = sso("", "", "", " ");
        assertTrue(assertThrows(IllegalStateException.class, p::validate).getMessage().contains("skip NAC + OTP"));
        sso("userType:PARTNER", "").validate();
        new PartnerProperties().validate(); // form mode needs no rule
        PartnerProperties bad = new PartnerProperties();
        bad.setLoginMode("saml");
        assertThrows(IllegalStateException.class, bad::validate);
    }
}
