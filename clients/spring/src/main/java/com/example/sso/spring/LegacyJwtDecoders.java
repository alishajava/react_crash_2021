package com.example.sso.spring;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.client.RestTemplate;

/**
 * Keys of an existing SSO built with the old spring-security-oauth2 (2.x) library, which has no JWKS:
 *  - token-key : GET /oauth/token_key -> {"alg":"SHA256withRSA","value":"-----BEGIN PUBLIC KEY-----..."} (RSA)
 *  - public-key: the same public key given as PEM text / file
 *  - hmac      : shared secret (JwtAccessTokenConverter.setSigningKey("...")) - HS256 with the raw secret bytes.
 *                Spring's standard decoder refuses secrets shorter than 32 bytes, so HS256 is checked here directly.
 */
final class LegacyJwtDecoders {
    private LegacyJwtDecoders() { }

    static RSAPublicKey pem(String pem) {
        try {
            String b64 = pem.replaceAll("-----(BEGIN|END) [A-Z ]+-----", "").replaceAll("\\s", "");
            return (RSAPublicKey) KeyFactory.getInstance("RSA").generatePublic(new X509EncodedKeySpec(Base64.getDecoder().decode(b64)));
        } catch (Exception e) {
            throw new IllegalStateException("not an RSA public key in PEM format (-----BEGIN PUBLIC KEY-----)", e);
        }
    }

    /** reads /oauth/token_key; basic auth with the client when it is not public (tokenKeyAccess "isAuthenticated()") */
    static RSAPublicKey fromTokenKeyEndpoint(String uri, String clientId, String clientSecret, int timeoutMs) {
        SimpleClientHttpRequestFactory f = new SimpleClientHttpRequestFactory();
        f.setConnectTimeout(timeoutMs);
        f.setReadTimeout(timeoutMs);
        HttpHeaders h = new HttpHeaders();
        h.setAccept(Collections.singletonList(MediaType.APPLICATION_JSON));
        if (clientId != null && !clientId.isEmpty()) h.setBasicAuth(clientId, clientSecret == null ? "" : clientSecret, StandardCharsets.UTF_8);
        String body = new RestTemplate(f).exchange(uri, HttpMethod.GET, new HttpEntity<Void>(h), String.class).getBody();
        try {
            JsonNode n = new ObjectMapper().readTree(body == null ? "" : body);
            String alg = n.path("alg").asText("");
            if (!alg.toUpperCase().contains("RSA")) {
                throw new IllegalStateException("token_key alg is \"" + alg + "\": the SSO signs with a shared secret (HMAC), use jwt-key-source: hmac");
            }
            return pem(n.path("value").asText(""));
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("unexpected /oauth/token_key answer", e);
        }
    }

    static JwtDecoder rsa(RSAPublicKey key, OAuth2TokenValidator<Jwt> validator) {
        NimbusJwtDecoder d = NimbusJwtDecoder.withPublicKey(key).build();   // RS256
        d.setJwtValidator(validator);
        return d;
    }

    /** HS256 with any secret length (the old library allows e.g. "key"); timing-safe compare; then the normal validators */
    static JwtDecoder hmac(String secret, OAuth2TokenValidator<Jwt> validator) {
        byte[] keyBytes = secret.getBytes(StandardCharsets.UTF_8);
        return token -> {
            SignedJWT jwt;
            try {
                jwt = SignedJWT.parse(token);
            } catch (Exception e) {
                throw new BadJwtException("not a JWT", e);
            }
            if (!JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())) throw new BadJwtException("expected HS256");
            try {
                Mac mac = Mac.getInstance("HmacSHA256");
                mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
                byte[] expected = mac.doFinal(jwt.getSigningInput());
                if (!MessageDigest.isEqual(expected, jwt.getSignature().decode())) throw new BadJwtException("bad signature");
                JWTClaimsSet c = jwt.getJWTClaimsSet();
                Map<String, Object> claims = new LinkedHashMap<>(c.getClaims());
                // Spring's Jwt expects Instants for the time claims
                if (c.getExpirationTime() != null) claims.put("exp", c.getExpirationTime().toInstant());
                if (c.getIssueTime() != null) claims.put("iat", c.getIssueTime().toInstant());
                if (c.getNotBeforeTime() != null) claims.put("nbf", c.getNotBeforeTime().toInstant());
                Map<String, Object> headers = new LinkedHashMap<>(jwt.getHeader().toJSONObject());
                Instant iat = c.getIssueTime() == null ? null : c.getIssueTime().toInstant();
                Instant exp = c.getExpirationTime() == null ? null : c.getExpirationTime().toInstant();
                Jwt out = new Jwt(token, iat, exp, headers, claims);
                org.springframework.security.oauth2.core.OAuth2TokenValidatorResult r = validator.validate(out);
                if (r.hasErrors()) throw new JwtValidationException("invalid token", r.getErrors());
                return out;
            } catch (JwtException e) {
                throw e;
            } catch (Exception e) {
                throw new BadJwtException("cannot verify token", e);
            }
        };
    }
}
