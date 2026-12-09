package com.example.sso.spring;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.endpoint.PkceParameterNames;

/**
 * Adds to every login request:
 *  - PKCE (S256). Spring only does this for public clients by default, and the helper for confidential
 *    clients (withPkce) appears only in Spring Security 5.7. This manual version works on 5.2+ (Boot 2.2+),
 *    the Boot 2.5.x used here included: the code_verifier is kept in the request attributes and Spring sends
 *    it with the token request.
 *  - acr_values (asks Keycloak for the OTP step-up flow), only when configured and only for the new Keycloak
 *    (never for the existing partner SSO).
 * Spring itself adds state and nonce.
 */
public class AcrAuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final DefaultOAuth2AuthorizationRequestResolver delegate;
    private final String acrValues;
    private final String acrRegistrationId;
    private final java.util.Set<String> noPkceRegistrationIds;

    public AcrAuthorizationRequestResolver(ClientRegistrationRepository repo, String acrValues) {
        this(repo, acrValues, "keycloak", java.util.Collections.<String>emptySet());
    }

    public AcrAuthorizationRequestResolver(ClientRegistrationRepository repo, String acrValues, String acrRegistrationId,
                                           java.util.Set<String> noPkceRegistrationIds) {
        this.delegate = new DefaultOAuth2AuthorizationRequestResolver(repo, "/oauth2/authorization");
        this.acrValues = acrValues == null ? "" : acrValues.trim();
        this.acrRegistrationId = acrRegistrationId;
        this.noPkceRegistrationIds = noPkceRegistrationIds;
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
        return customize(delegate.resolve(request));
    }

    @Override
    public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registrationId) {
        return customize(delegate.resolve(request, registrationId));
    }

    private OAuth2AuthorizationRequest customize(OAuth2AuthorizationRequest req) {
        if (req == null) return null;
        Map<String, Object> attrs = new HashMap<>(req.getAttributes());
        Map<String, Object> params = new HashMap<>(req.getAdditionalParameters());
        Object reg = req.getAttributes().get(org.springframework.security.oauth2.core.endpoint.OAuth2ParameterNames.REGISTRATION_ID);
        if (!attrs.containsKey(PkceParameterNames.CODE_VERIFIER) && !noPkceRegistrationIds.contains(reg)) {
            byte[] bytes = new byte[64];
            RANDOM.nextBytes(bytes);
            String verifier = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
            attrs.put(PkceParameterNames.CODE_VERIFIER, verifier);
            params.put(PkceParameterNames.CODE_CHALLENGE, s256(verifier));
            params.put(PkceParameterNames.CODE_CHALLENGE_METHOD, "S256");
        }
        if (!acrValues.isEmpty() && acrRegistrationId.equals(reg)) params.put("acr_values", acrValues);
        return OAuth2AuthorizationRequest.from(req).attributes(attrs).additionalParameters(params).build();
    }

    private static String s256(String verifier) {
        try {
            byte[] d = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(d);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
