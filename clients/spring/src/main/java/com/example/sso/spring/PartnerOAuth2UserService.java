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
    private final JwtDecoder jwtDecoder;

    public PartnerOAuth2UserService(PartnerProperties partner) {
        this.partner = partner;
        // built once up front (no network here: keys are fetched on first use and cached), so logins never queue on a lock
        this.jwtDecoder = partner.isSso() && partner.isJwtUserSource() ? buildDecoder(partner) : null;
    }

    private static JwtDecoder buildDecoder(PartnerProperties p) {
        NimbusJwtDecoder.JwkSetUriJwtDecoderBuilder b = NimbusJwtDecoder.withJwkSetUri(p.getJwkSetUri());
        for (String a : p.getJwtAlgorithms()) b.jwsAlgorithm(SignatureAlgorithm.from(a));
        NimbusJwtDecoder d = b.build();
        OAuth2TokenValidator<Jwt> v = p.getJwtIssuer().trim().isEmpty()
            ? new DelegatingOAuth2TokenValidator<>(new JwtTimestampValidator())     // signature + expiry
            : JwtValidators.createDefaultWithIssuer(p.getJwtIssuer().trim()); // + issuer
        d.setJwtValidator(v);
        return d;
    }

    @Override
    public OAuth2User loadUser(OAuth2UserRequest request) throws OAuth2AuthenticationException {
        if (!partner.isSso() || !partner.getRegistrationId().equals(request.getClientRegistration().getRegistrationId())) {
            // only the partner SSO may be plain OAuth2; employees always come through OIDC (new Keycloak)
            throw PartnerRules.denied("not_an_oidc_login");
        }
        Map<String, Object> attrs;
        if (partner.isJwtUserSource()) {
            attrs = new HashMap<>(decode(request.getAccessToken().getTokenValue()).getClaims());
        } else {
            attrs = new HashMap<>(userInfo.loadUser(request).getAttributes());
        }
        PartnerRules.check(attrs, partner);
        String nameAttr = partner.getUserNameAttribute();
        if (attrs.get(nameAttr) == null) throw PartnerRules.denied("no_" + nameAttr + "_in_user_data");
        return new DefaultOAuth2User(PartnerRules.authorities(), attrs, nameAttr);
    }

    private Jwt decode(String token) {
        try {
            return jwtDecoder.decode(token);
        } catch (JwtException e) {
            throw PartnerRules.denied("invalid_access_token");
        }
    }
}
