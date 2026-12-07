package com.example.sso.spring;

import javax.servlet.http.HttpServletRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;

import java.util.HashMap;
import java.util.Map;

/** Adds acr_values (asks Keycloak for the OTP step-up flow). Also turns PKCE on. Spring already adds state and nonce. */
public class AcrAuthorizationRequestResolver implements OAuth2AuthorizationRequestResolver {
    private final DefaultOAuth2AuthorizationRequestResolver delegate;
    private final String acrValues;

    public AcrAuthorizationRequestResolver(ClientRegistrationRepository repo, String acrValues) {
        this.delegate = new DefaultOAuth2AuthorizationRequestResolver(repo, "/oauth2/authorization");
        // Spring adds PKCE only for public clients by default; we use PKCE (S256) for this confidential client too
        this.delegate.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        this.acrValues = acrValues == null ? "" : acrValues.trim();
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
        if (req == null || acrValues.isEmpty()) return req;
        Map<String, Object> extra = new HashMap<>(req.getAdditionalParameters());
        extra.put("acr_values", acrValues);
        return OAuth2AuthorizationRequest.from(req).additionalParameters(extra).build();
    }
}
