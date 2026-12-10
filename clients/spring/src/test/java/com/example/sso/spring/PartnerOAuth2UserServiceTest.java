package com.example.sso.spring;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Collections;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;

/** Existing SSO = plain OAuth2 (no id_token): user from userinfo, or from a signed JWT access token. */
class PartnerOAuth2UserServiceTest {
    private HttpServer http;
    private String base;
    private RSAKey key;
    private RSAKey otherKey;
    private final AtomicReference<String> userinfo = new AtomicReference<>("{}");

    @BeforeEach
    void up() throws Exception {
        key = new RSAKeyGenerator(2048).keyID("k1").generate();
        otherKey = new RSAKeyGenerator(2048).keyID("k1").generate();
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/jwks", ex -> send(ex, new JWKSet(key.toPublicJWK()).toString()));
        http.createContext("/userinfo", ex -> send(ex, userinfo.get()));
        http.start();
        base = "http://127.0.0.1:" + http.getAddress().getPort();
    }

    private static void send(com.sun.net.httpserver.HttpExchange ex, String body) throws java.io.IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, b.length);
        ex.getResponseBody().write(b);
        ex.close();
    }

    @AfterEach
    void down() { http.stop(0); }

    private OAuth2UserRequest request(String regId, String token) {
        ClientRegistration reg = ClientRegistration.withRegistrationId(regId).clientId("c").clientSecret("s")
            .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("{baseUrl}/cb").scope("profile")
            .authorizationUri(base + "/auth").tokenUri(base + "/token").userInfoUri(base + "/userinfo")
            .userNameAttributeName("sub").build();
        return new OAuth2UserRequest(reg, new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token,
            Instant.now(), Instant.now().plusSeconds(300)));
    }

    private String jwt(RSAKey signWith, String iss, String userType, String email, long expSec) throws Exception {
        JWTClaimsSet c = new JWTClaimsSet.Builder().subject("p1").issuer(iss).claim("userType", userType).claim("email", email)
            .issueTime(new Date()).expirationTime(new Date(System.currentTimeMillis() + expSec * 1000)).build();
        SignedJWT j = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("k1").build(), c);
        j.sign(new RSASSASigner(signWith));
        return j.serialize();
    }

    private PartnerProperties props(String source) {
        PartnerProperties p = new PartnerProperties();
        p.setLoginMode("sso");
        p.setUserSource(source);
        p.setAllowRule("userType:PARTNER");
        p.setDenyEmailDomains(Collections.singletonList("corp.example"));
        p.setJwkSetUri(base + "/jwks");
        p.setJwtIssuer("https://old-sso.test");
        p.validate();
        return p;
    }

    private static String code(Runnable r) {
        return assertThrows(OAuth2AuthenticationException.class, r::run).getError().getErrorCode();
    }

    private static boolean has(OAuth2User u, String a) {
        return u.getAuthorities().stream().map(GrantedAuthority::getAuthority).anyMatch(a::equals);
    }

    @Test void jwtAccessToken() throws Exception {
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(props("jwt"));
        OAuth2User u = s.loadUser(request("partner-sso", jwt(key, "https://old-sso.test", "PARTNER", "p1@partner.example", 300)));
        assertEquals("p1", u.getName());
        assertTrue(has(u, "ROLE_PARTNER"));
        assertFalse(has(u, SsoOidcUserService.SSO_LOGIN));
        assertFalse(has(u, "ROLE_USER"));

        assertEquals("invalid_access_token", code(() -> s.loadUser(request("partner-sso", "not-a-jwt"))));
        assertEquals("invalid_access_token", code(() -> { try {
            s.loadUser(request("partner-sso", jwt(otherKey, "https://old-sso.test", "PARTNER", "p1@partner.example", 300))); // forged
        } catch (Exception e) { throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e); } }));
        assertEquals("invalid_access_token", code(() -> { try {
            s.loadUser(request("partner-sso", jwt(key, "https://evil.test", "PARTNER", "p1@partner.example", 300)));      // wrong issuer
        } catch (Exception e) { throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e); } }));
        assertEquals("invalid_access_token", code(() -> { try {
            s.loadUser(request("partner-sso", jwt(key, "https://old-sso.test", "PARTNER", "p1@partner.example", -600)));  // expired
        } catch (Exception e) { throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e); } }));
        assertEquals("partner_not_allowed", code(() -> { try {
            s.loadUser(request("partner-sso", jwt(key, "https://old-sso.test", "EMP", "hong@corp.example", 300)));      // employee
        } catch (Exception e) { throw e instanceof RuntimeException ? (RuntimeException) e : new RuntimeException(e); } }));
    }

    @Test void userInfoEndpoint() {
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(props("userinfo"));
        userinfo.set("{\"sub\":\"p2\",\"userType\":\"PARTNER\",\"email\":\"p2@partner.example\"}");
        OAuth2User u = s.loadUser(request("partner-sso", "opaque-token"));
        assertEquals("p2", u.getName());
        assertTrue(has(u, "ROLE_PARTNER"));

        userinfo.set("{\"sub\":\"x\",\"userType\":\"PARTNER\",\"email\":\"hong@corp.example\"}"); // employee mail domain
        assertEquals("employee_must_use_new_sso", code(() -> s.loadUser(request("partner-sso", "t"))));
    }

    @Test void onlyThePartnerRegistrationMayBePlainOAuth2() {
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(props("userinfo"));
        assertEquals("not_an_oidc_login", code(() -> s.loadUser(request("keycloak", "t"))));
    }

    @Test void jwtModeNeedsKeys() {
        PartnerProperties p = new PartnerProperties();
        p.setLoginMode("sso");
        p.setUserSource("jwt");
        p.setAllowRule("userType:PARTNER");
        assertTrue(assertThrows(IllegalStateException.class, p::validate).getMessage().contains("jwk-set-uri"));
    }

    @Test void otherSignatureAlgorithmsWhenConfigured() throws Exception {
        com.nimbusds.jose.jwk.ECKey ec = new com.nimbusds.jose.jwk.gen.ECKeyGenerator(com.nimbusds.jose.jwk.Curve.P_256).keyID("e1").generate();
        http.removeContext("/jwks");
        http.createContext("/jwks", ex -> send(ex, new JWKSet(ec.toPublicJWK()).toString()));
        JWTClaimsSet c = new JWTClaimsSet.Builder().subject("p3").issuer("https://old-sso.test").claim("userType", "PARTNER")
            .claim("email", "p3@partner.example").expirationTime(new Date(System.currentTimeMillis() + 300_000)).build();
        SignedJWT j = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.ES256).keyID("e1").build(), c);
        j.sign(new com.nimbusds.jose.crypto.ECDSASigner(ec));
        String token = j.serialize();

        assertEquals("invalid_access_token", code(() -> new PartnerOAuth2UserService(props("jwt")).loadUser(request("partner-sso", token))));
        PartnerProperties p = props("jwt");
        p.setJwtAlgorithms(java.util.Arrays.asList("RS256", "ES256"));
        assertEquals("p3", new PartnerOAuth2UserService(p).loadUser(request("partner-sso", token)).getName());
    }
}
