package com.example.sso.spring;

import static org.junit.jupiter.api.Assertions.*;

import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

/** Regression tests for the code review findings. */
class ReviewFixesTest {
    private static PartnerProperties sso(String allow, String... domains) {
        PartnerProperties p = new PartnerProperties();
        p.setLoginMode("sso");
        p.setAllowRule(allow);
        p.setDenyEmailDomains(Arrays.asList(domains));
        return p;
    }

    private static String refused(Map<String, Object> attrs, PartnerProperties p) {
        return assertThrows(OAuth2AuthenticationException.class, () -> PartnerRules.check(attrs, p)).getError().getErrorCode();
    }

    private static Map<String, Object> attrs(String... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }

    @Test void domainRuleAloneRefusesMissingEmailAndSubdomains() {
        PartnerProperties onlyDomain = sso("", "corp.example");
        assertEquals("no_email_to_check", refused(attrs("sub", "x"), onlyDomain));
        assertEquals("no_email_to_check", refused(attrs("sub", "x", "email", " "), onlyDomain));
        assertEquals("employee_must_use_new_sso", refused(attrs("email", "kim@mail.corp.example"), onlyDomain));
        PartnerRules.check(attrs("email", "a@notcorp.example"), onlyDomain);            // other company: fine
        PartnerRules.check(attrs("email", "a@partner.example"), onlyDomain);

        // with an allow-rule the allow-rule decides; a missing e-mail is not a reason to refuse
        PartnerRules.check(attrs("userType", "PARTNER"), sso("userType:PARTNER", "corp.example"));
    }

    @Test void badlyWrittenRuleStopsStartup() {
        PartnerProperties p = sso("PARTNER");          // no "claim:" part
        assertThrows(IllegalStateException.class, p::validate);
        PartnerProperties q = sso("userType:PARTNER");
        q.setDenyRule("EMP");
        assertThrows(IllegalStateException.class, q::validate);
    }

    @Test void unknownJwtAlgorithmStopsStartup() {
        PartnerProperties p = sso("userType:PARTNER");
        p.setUserSource("jwt");
        p.setJwkSetUri("http://127.0.0.1:1/jwks");
        p.setJwtAlgorithms(Arrays.asList("RS256", "ES256"));
        p.validate();
        p.setJwtAlgorithms(Collections.singletonList("XX999"));
        assertThrows(IllegalStateException.class, p::validate);
    }

    private static ClientRegistration reg(String id, String userInfo, String... scopes) {
        ClientRegistration.Builder b = ClientRegistration.withRegistrationId(id).clientId("c").clientSecret("s")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("{baseUrl}/cb").scope(scopes)
            .authorizationUri("http://x/auth").tokenUri("http://x/token").jwkSetUri("http://x/certs").userNameAttributeName("sub");
        if (userInfo != null) b.userInfoUri(userInfo);
        return b.build();
    }

    @Test void missingRegistrationsOrUserInfoStopStartup() {
        SsoProperties props = new SsoProperties();
        PartnerProperties userinfo = sso("userType:PARTNER");
        userinfo.setUserSource("userinfo");

        InMemoryClientRegistrationRepository noUserInfo = new InMemoryClientRegistrationRepository(
            reg("keycloak", null, "openid"), reg("partner-sso", null, "profile"));
        assertTrue(assertThrows(IllegalStateException.class,
            () -> SecurityConfig.checkRegistrations(noUserInfo, props, userinfo)).getMessage().contains("user-info-uri"));

        SecurityConfig.checkRegistrations(new InMemoryClientRegistrationRepository(
            reg("keycloak", null, "openid"), reg("partner-sso", "http://x/userinfo", "profile")), props, userinfo);

        InMemoryClientRegistrationRepository onlyEmployees = new InMemoryClientRegistrationRepository(reg("keycloak", null, "openid"));
        assertThrows(IllegalStateException.class, () -> SecurityConfig.checkRegistrations(onlyEmployees, props, userinfo));

        props.setRegistrationId("corp-kc");
        assertThrows(IllegalStateException.class, () -> SecurityConfig.checkRegistrations(onlyEmployees, props, new PartnerProperties()));
    }

    private static OAuth2AuthenticationToken login(String regId, String name) {
        Map<String, Object> a = new HashMap<>();
        a.put("sub", name);
        DefaultOAuth2User u = new DefaultOAuth2User(Collections.singletonList(new SimpleGrantedAuthority("X")), a, "sub");
        return new OAuth2AuthenticationToken(u, u.getAuthorities(), regId);
    }

    private static MockHttpServletResponse run(SessionLimitFilter f, MockHttpSession session) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/partner/home");
        req.setSession(session);
        MockHttpServletResponse res = new MockHttpServletResponse();
        f.doFilter(req, res, new MockFilterChain());
        return res;
    }

    @Test void absoluteTimeoutSendsPartnersBackToTheirOwnSsoAndRestartsOnANewLogin() throws Exception {
        SessionLimitFilter f = new SessionLimitFilter(60, "keycloak", "partner-sso");
        try {
            MockHttpSession s = new MockHttpSession();
            SecurityContextHolder.getContext().setAuthentication(login("partner-sso", "p1"));
            run(f, s);
            s.setAttribute(SessionLimitFilter.LOGIN_AT, System.currentTimeMillis() - 61 * 60_000L);
            assertEquals("/oauth2/authorization/partner-sso", run(f, s).getRedirectedUrl());

            MockHttpSession s2 = new MockHttpSession();
            SecurityContextHolder.getContext().setAuthentication(login("partner-sso", "p1"));
            run(f, s2);
            s2.setAttribute(SessionLimitFilter.LOGIN_AT, System.currentTimeMillis() - 55 * 60_000L);
            SecurityContextHolder.getContext().setAuthentication(login("keycloak", "hong"));   // employee logs in now
            assertNull(run(f, s2).getRedirectedUrl());                                        // new timer, not 5 minutes left
            assertTrue(System.currentTimeMillis() - (Long) s2.getAttribute(SessionLimitFilter.LOGIN_AT) < 5_000);

            s2.setAttribute(SessionLimitFilter.LOGIN_AT, System.currentTimeMillis() - 61 * 60_000L);
            assertEquals("/oauth2/authorization/keycloak", run(f, s2).getRedirectedUrl());
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
