package com.example.sso.spring;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.Base64URL;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Date;
import java.util.concurrent.atomic.AtomicReference;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;

/**
 * Existing SSO built with the old spring-security-oauth2 2.x (the co-de.tistory.com style):
 * no JWKS, key from /oauth/token_key, claims user_name / authorities, no sub / iss.
 */
class LegacyJwtDecodersTest {
    private HttpServer http;
    private String base;
    private RSAKey key;
    private final AtomicReference<String> tokenKey = new AtomicReference<>();
    private final AtomicReference<String> seenAuth = new AtomicReference<>();
    private final AtomicReference<Integer> status = new AtomicReference<>(200);

    @BeforeEach
    void up() throws Exception {
        key = new RSAKeyGenerator(2048).generate();
        tokenKey.set("{\"alg\":\"SHA256withRSA\",\"value\":\"" + pem(key).replace("\n", "\\n") + "\"}");
        http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.createContext("/oauth/token_key", ex -> {
            seenAuth.set(ex.getRequestHeaders().getFirst("Authorization"));
            byte[] b = tokenKey.get().getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(status.get(), b.length);
            ex.getResponseBody().write(b);
            ex.close();
        });
        http.start();
        base = "http://127.0.0.1:" + http.getAddress().getPort();
    }

    @AfterEach
    void down() { http.stop(0); }

    private static String pem(RSAKey k) throws Exception {
        String b64 = Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(k.toRSAPublicKey().getEncoded());
        return "-----BEGIN PUBLIC KEY-----\n" + b64 + "\n-----END PUBLIC KEY-----";
    }

    /** claims exactly like the old JwtAccessTokenConverter + a TokenEnhancer */
    private static JWTClaimsSet legacyClaims(String user, String role, String userType, long expSec) {
        return new JWTClaimsSet.Builder().claim("user_name", user).claim("authorities", Arrays.asList(role))
            .claim("client_id", "spring-app-partner").claim("scope", Arrays.asList("read")).jwtID("j1")
            .claim("user_type", userType).expirationTime(new Date(System.currentTimeMillis() + expSec * 1000)).build();
    }

    private String rs256(RSAKey signWith, JWTClaimsSet c) throws Exception {
        SignedJWT j = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), c);
        j.sign(new RSASSASigner(signWith));
        return j.serialize();
    }

    /** HS256 with a short secret like the blog's setSigningKey("key") (nimbus' MACSigner refuses < 32 bytes) */
    private static String hs256(String secret, JWTClaimsSet c) throws Exception {
        String head = new JWSHeader(JWSAlgorithm.HS256).toBase64URL().toString();
        String body = Base64URL.encode(c.toString()).toString();
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        String sig = Base64URL.encode(mac.doFinal((head + "." + body).getBytes(StandardCharsets.US_ASCII))).toString();
        return head + "." + body + "." + sig;
    }

    private PartnerProperties props(String keySource) {
        PartnerProperties p = new PartnerProperties();
        p.setLoginMode("sso");
        p.setUserSource("jwt");
        p.setJwtKeySource(keySource);
        p.setTokenKeyUri(base + "/oauth/token_key");
        p.setJwtIssuer("");                         // the old tokens have no iss
        p.setUserNameAttribute("user_name");
        p.setAllowRule("authorities:ROLE_PARTNER");
        p.validate();
        return p;
    }

    private OAuth2UserRequest request(String token) {
        ClientRegistration reg = ClientRegistration.withRegistrationId("partner-sso").clientId("spring-app-partner")
            .clientSecret("sec").authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE).redirectUri("{baseUrl}/cb")
            .scope("read").authorizationUri(base + "/oauth/authorize").tokenUri(base + "/oauth/token")
            .userNameAttributeName("user_name").build();
        return new OAuth2UserRequest(reg, new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, token,
            Instant.now(), Instant.now().plusSeconds(300)));
    }

    private static String code(Runnable r) {
        return assertThrows(OAuth2AuthenticationException.class, r::run).getError().getErrorCode();
    }

    @Test
    void tokenKeyEndpoint_partnerIn_employeeAndForgedOut() throws Exception {
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(props("token-key"));
        OAuth2User u = s.loadUser(request(rs256(key, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300))));
        assertEquals("partner1", u.getName());
        assertTrue(u.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals(SsoOidcUserService.PARTNER_SSO_LOGIN)));
        assertNotNull(seenAuth.get(), "client credentials sent in case token_key is not public");

        assertEquals("partner_not_allowed", code(() -> s.loadUser(request(sneaky(() -> rs256(key, legacyClaims("hong-old", "ROLE_EMPLOYEE", "EMP", 300)))))));
        RSAKey other = new RSAKeyGenerator(2048).generate();
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> rs256(other, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))))));
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> rs256(key, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", -120)))))));
        // HS256 with a guessable secret must not pass an RSA-configured app (alg confusion)
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> hs256("key", legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))))));
    }

    @Test
    void tokenKeyEndpointDown_refusesThenRecovers() throws Exception {
        status.set(500);
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(props("token-key"));   // startup does not need the SSO
        String t = rs256(key, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300));
        assertEquals("signing_key_unavailable", code(() -> s.loadUser(request(t))));
        status.set(200);
        assertEquals("partner1", s.loadUser(request(t)).getName());
    }

    @Test
    void tokenKeySaysHmac_clearMessage() {
        tokenKey.set("{\"alg\":\"HMACSHA256\",\"value\":\"key\"}");
        IllegalStateException e = assertThrows(IllegalStateException.class,
            () -> LegacyJwtDecoders.fromTokenKeyEndpoint(base + "/oauth/token_key", null, null, 2000));
        assertTrue(e.getMessage().contains("hmac"));
    }

    @Test
    void pemPublicKey() throws Exception {
        PartnerProperties p = props("token-key");
        p.setJwtKeySource("public-key");
        p.setPublicKey(pem(key));
        p.validate();
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(p);
        assertEquals("partner1", s.loadUser(request(rs256(key, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))).getName());
        assertThrows(IllegalStateException.class, () -> LegacyJwtDecoders.pem("not a key"));
    }

    @Test
    void hmacShortSecret() throws Exception {
        PartnerProperties p = props("token-key");
        p.setJwtKeySource("hmac");
        p.setHmacSecret("key");
        p.validate();
        PartnerOAuth2UserService s = new PartnerOAuth2UserService(p);
        assertEquals("partner1", s.loadUser(request(hs256("key", legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))).getName());
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> hs256("other", legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))))));
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> hs256("key", legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", -120)))))));
        // RS256 token must not pass an HMAC-configured app
        assertEquals("invalid_access_token", code(() -> s.loadUser(request(sneaky(() -> rs256(key, legacyClaims("partner1", "ROLE_PARTNER", "PARTNER", 300)))))));
    }

    @Test
    void keySourceSettingsAreChecked() {
        for (String ks : new String[] {"token-key", "public-key", "hmac"}) {
            PartnerProperties p = props("token-key");
            p.setJwtKeySource(ks);
            p.setTokenKeyUri("");
            assertThrows(IllegalStateException.class, p::validate, ks);
        }
        PartnerProperties p = props("token-key");
        p.setJwtKeySource("magic");
        assertThrows(IllegalStateException.class, p::validate);
    }

    interface Th { String get() throws Exception; }
    private static String sneaky(Th t) {
        try { return t.get(); } catch (Exception e) { throw new RuntimeException(e); }
    }
}
