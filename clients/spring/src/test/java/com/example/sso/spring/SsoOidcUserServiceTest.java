package com.example.sso.spring;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

class SsoOidcUserServiceTest {
    private static OidcIdToken token(String k, Object v) {
        Map<String, Object> c = new HashMap<>();
        c.put("sub", "u1");
        if (k != null) c.put(k, v);
        return new OidcIdToken("t", Instant.now(), Instant.now().plusSeconds(60), c);
    }

    private static SsoOidcUserService svc(String rule) {
        SsoProperties p = new SsoProperties();
        p.setRequireAcr(rule);
        return new SsoOidcUserService(p);
    }

    @Test void acrMustMatch() {
        assertTrue(svc("acr:mfa").mfaSatisfied(token("acr", "mfa")));
        assertFalse(svc("acr:mfa").mfaSatisfied(token("acr", "1")));
        assertFalse(svc("acr:mfa").mfaSatisfied(token(null, null)));
    }

    @Test void amrListAndAlternatives() {
        assertTrue(svc("amr:otp|mfa").mfaSatisfied(token("amr", Arrays.asList("pwd", "otp"))));
        assertFalse(svc("amr:otp|mfa").mfaSatisfied(token("amr", Arrays.asList("pwd"))));
    }

    @Test void emptyRuleMeansNoCheck() {
        assertTrue(svc("").mfaSatisfied(token(null, null)));
    }
}
