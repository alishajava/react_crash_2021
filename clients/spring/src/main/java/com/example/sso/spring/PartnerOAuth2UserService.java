package com.example.sso.spring;

import java.util.HashMap;
import java.util.Map;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

/**
 * Partner login through an existing SSO that is plain OAuth2 (no OIDC / no id_token).
 * Who the user is comes from either
 *   user-source: userinfo -> the SSO's user-info endpoint (spring...provider.partner-sso.user-info-uri)
 *   user-source: jwt      -> the JWT access token, signature checked with the SSO's JWKS (app.partner.jwk-set-uri)
 * Then the same partner rules as the OIDC path. Employees are refused.
 */
public class PartnerOAuth2UserService implements OAuth2UserService<OAuth2UserRequest, OAuth2User> {
    private final PartnerProperties partner;
    private final OAuth2UserService<OAuth2UserRequest, OAuth2User> userInfo = new DefaultOAuth2UserService();
    /** volatile + lazy: token-key needs the SSO's answer, which must not be required at startup */
    private volatile JwtDecoder jwtDecoder;

    public PartnerOAuth2UserService(PartnerProperties partner) {
        this.partner = partner;
        // jwks / public-key / hmac need no network: build now. token-key is fetched on the first login.
        if (partner.isSso() && partner.isJwtUserSource() && !"token-key".equals(partner.getJwtKeySource())) {
            this.jwtDecoder = buildDecoder(partner, null, null);
        }
    }

    private static OAuth2TokenValidator<Jwt> validator(PartnerProperties p) {
        // the old spring-security-oauth2 tokens have no "iss": leave jwt-issuer empty for them
        return p.getJwtIssuer().trim().isEmpty()
            ? new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator())     // signature + expiry
            : JwtValidators.createDefaultWithIssuer(p.getJwtIssuer().trim());       // + issuer
    }

    static JwtDecoder buildDecoder(PartnerProperties p, String clientId, String clientSecret) {
        switch (p.getJwtKeySource()) {
            case "token-key":
                return LegacyJwtDecoders.rsa(LegacyJwtDecoders.fromTokenKeyEndpoint(p.getTokenKeyUri(), clientId, clientSecret, 10000), validator(p));
            case "public-key":
                return LegacyJwtDecoders.rsa(LegacyJwtDecoders.pem(readPem(p.getPublicKey())), validator(p));
            case "hmac":
                return LegacyJwtDecoders.hmac(p.getHmacSecret(), validator(p));
            default:
                NimbusJwtDecoder.JwkSetUriJwtDecoderBuilder b = NimbusJwtDecoder.withJwkSetUri(p.getJwkSetUri());
                for (String a : p.getJwtAlgorithms()) b.jwsAlgorithm(SignatureAlgorithm.from(a));
                NimbusJwtDecoder d = b.build();
                d.setJwtValidator(validator(p));
                return d;
        }
    }

    private static String readPem(String v) {
        if (!v.trim().startsWith("file:")) return v;
        try {
            return new String(java.nio.file.Files.readAllBytes(java.nio.file.Paths.get(v.trim().substring(5))), java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException e) {
            throw new IllegalStateException("cannot read app.partner.public-key " + v, e);
        }
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) throws OAuth2AuthenticationException {
        if (!partner.isSso() || !partner.getRegistrationId().equals(request.getClientRegistration().getRegistrationId())) {
            // only the partner SSO may be plain OAuth2; employees always come through OIDC (new Keycloak)
            throw PartnerRules.denied("not_an_oidc_login");
        }
        Map<String, Object> attrs;
        if (partner.isJwtUserSource()) {
            attrs = new HashMap<>(decode(request).getClaims());
        } else {
            attrs = new HashMap<>(userInfo.loadUser(request).getAttributes());
        }
        PartnerRules.check(attrs, partner);
        String nameAttr = partner.getUserNameAttribute();
        if (attrs.get(nameAttr) == null) throw PartnerRules.denied("no_" + nameAttr + "_in_user_data");
        return new DefaultOAuth2User(PartnerRules.authorities(), attrs, nameAttr);
    }

    private Jwt decode(OAuth2UserRequest request) {
        JwtDecoder d = jwtDecoder;
        if (d == null) {
            synchronized (this) {
                if (jwtDecoder == null) {
                    try {
                        jwtDecoder = buildDecoder(partner, request.getClientRegistration().getClientId(),
                            request.getClientRegistration().getClientSecret());
                    } catch (RuntimeException e) {      // SSO key endpoint down: refuse this login, retry next time
                        org.slf4j.LoggerFactory.getLogger(getClass()).warn("[partner-sso] cannot load signing key: {}", e.getMessage());
                        throw PartnerRules.denied("signing_key_unavailable");
                    }
                }
                d = jwtDecoder;
            }
        }
        try {
            return d.decode(request.getAccessToken().getTokenValue());
        } catch (JwtException e) {
            throw PartnerRules.denied("invalid_access_token");
        }
    }
}
