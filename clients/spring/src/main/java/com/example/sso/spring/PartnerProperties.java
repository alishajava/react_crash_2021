package com.example.sso.spring;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How partners (not employees) log in. Employees always use the new Keycloak (NAC + OTP).
 *   login-mode: form -> each app's own id/password (default)
 *   login-mode: sso  -> the EXISTING SSO, registered as spring.security.oauth2.client.registration.<registration-id>
 *                       OIDC (scope has "openid") or plain OAuth2 + userinfo / JWT access token (scope without "openid")
 */
@ConfigurationProperties(prefix = "app.partner")
public class PartnerProperties {
    private String loginMode = "form";
    private String registrationId = "partner-sso";
    /** only users matching this are let in, e.g. userType:PARTNER|VENDOR (claim:value1|value2). Recommended. */
    private String allowRule = "";
    /** users matching this are refused, e.g. userType:EMP */
    private String denyRule = "";
    /** e-mail domains that are refused (employees must not use the existing SSO: it would skip NAC + OTP) */
    private List<String> denyEmailDomains = new ArrayList<>();
    /** attribute holding the e-mail (for deny-email-domains) */
    private String emailAttribute = "email";

    // ---- existing SSO that is plain OAuth2 (not OIDC): scope WITHOUT "openid" in the registration ----
    /** userinfo: read the user from the SSO's user-info-uri | jwt: read the user from the JWT access token */
    private String userSource = "userinfo";
    /**
     * jwt: where the signature key comes from
     *   jwks       - standard JWKS (jwk-set-uri)
     *   token-key  - old spring-security-oauth2 server: GET /oauth/token_key (token-key-uri)
     *   public-key - RSA public key as PEM (public-key: text, or "file:C:/sso/legacy-public.pem")
     *   hmac       - shared secret (hmac-secret), when the old server uses setSigningKey("...")
     */
    private String jwtKeySource = "jwks";
    /** jwt + jwks: the SSO's public keys (JWKS) */
    private String jwkSetUri = "";
    /** jwt + token-key: e.g. https://sso.corp.example/oauth/token_key */
    private String tokenKeyUri = "";
    /** jwt + public-key: PEM text or file:path */
    private String publicKey = "";
    /** jwt + hmac: the shared signing secret (keep it out of files: environment variable) */
    private String hmacSecret = "";
    /** jwt: expected "iss" of the access token (recommended) */
    private String jwtIssuer = "";
    /** attribute used as the user name (OAuth2 path) */
    private String userNameAttribute = "sub";
    /** plain OAuth2 has no standard logout; set the SSO's logout URL here ({baseUrl} is replaced). Empty = app logout only */
    private String logoutUrl = "";
    /** jwt: signature algorithms the SSO uses (Spring accepts only RS256 unless told otherwise) */
    private List<String> jwtAlgorithms = new ArrayList<>(java.util.Collections.singletonList("RS256"));
    /** send PKCE to the existing SSO (turn off only if it rejects unknown parameters) */
    private boolean pkce = true;

    public boolean isSso() { return "sso".equalsIgnoreCase(loginMode == null ? "" : loginMode.trim()); }

    /** Fails startup when the existing SSO is on without any rule: an employee could log in there and skip NAC + OTP. */
    public void validate() {
        String mode = loginMode == null ? "" : loginMode.trim().toLowerCase();
        if (!mode.equals("form") && !mode.equals("sso")) {
            throw new IllegalStateException("app.partner.login-mode must be form or sso");
        }
        String src = userSource == null ? "" : userSource.trim().toLowerCase();
        if (!src.equals("userinfo") && !src.equals("jwt")) {
            throw new IllegalStateException("app.partner.user-source must be userinfo or jwt");
        }
        if (isSso() && isJwtUserSource()) {
            String ks = jwtKeySource == null ? "" : jwtKeySource.trim().toLowerCase();
            if (ks.equals("jwks") && blank(jwkSetUri)) {
                throw new IllegalStateException("app.partner.user-source=jwt needs app.partner.jwk-set-uri (the SSO's public keys) to check the token signature");
            } else if (ks.equals("token-key") && blank(tokenKeyUri)) {
                throw new IllegalStateException("app.partner.jwt-key-source=token-key needs app.partner.token-key-uri (e.g. https://sso/oauth/token_key)");
            } else if (ks.equals("public-key") && blank(publicKey)) {
                throw new IllegalStateException("app.partner.jwt-key-source=public-key needs app.partner.public-key (PEM text or file:path)");
            } else if (ks.equals("hmac") && blank(hmacSecret)) {
                throw new IllegalStateException("app.partner.jwt-key-source=hmac needs app.partner.hmac-secret");
            } else if (!ks.equals("jwks") && !ks.equals("token-key") && !ks.equals("public-key") && !ks.equals("hmac")) {
                throw new IllegalStateException("app.partner.jwt-key-source must be jwks, token-key, public-key or hmac");
            }
        }
        // a typo in a rule must stop startup, not turn every partner login into an error page
        for (String rule : new String[] {allowRule, denyRule}) {
            if (!blank(rule)) SsoOidcUserService.matches(java.util.Collections.<String, Object>emptyMap(), rule);
        }
        if (isSso() && isJwtUserSource()) {
            for (String a : jwtAlgorithms) {
                if (org.springframework.security.oauth2.jose.jws.SignatureAlgorithm.from(a.trim()) == null) {
                    throw new IllegalStateException("app.partner.jwt-algorithms: unknown algorithm " + a + " (e.g. RS256, PS256, ES256)");
                }
            }
        }
        if (isSso() && blank(allowRule) && blank(denyRule) && denyEmailDomains.isEmpty()) {
            throw new IllegalStateException("app.partner.login-mode=sso needs app.partner.allow-rule (recommended), deny-rule"
                + " or deny-email-domains. Otherwise employees could log in through the existing SSO and skip NAC + OTP.");
        }
    }

    private static boolean blank(String s) { return s == null || s.trim().isEmpty(); }

    public boolean isJwtUserSource() { return "jwt".equalsIgnoreCase(userSource == null ? "" : userSource.trim()); }
    public String getEmailAttribute() { return emailAttribute; }
    public void setEmailAttribute(String v) { emailAttribute = v; }
    public String getUserSource() { return userSource; }
    public void setUserSource(String v) { userSource = v; }
    public String getJwtKeySource() { return jwtKeySource == null ? "jwks" : jwtKeySource.trim().toLowerCase(); }
    public void setJwtKeySource(String v) { jwtKeySource = v; }
    public String getTokenKeyUri() { return tokenKeyUri; }
    public void setTokenKeyUri(String v) { tokenKeyUri = v; }
    public String getPublicKey() { return publicKey; }
    public void setPublicKey(String v) { publicKey = v; }
    public String getHmacSecret() { return hmacSecret; }
    public void setHmacSecret(String v) { hmacSecret = v; }
    public String getJwkSetUri() { return jwkSetUri; }
    public void setJwkSetUri(String v) { jwkSetUri = v; }
    public String getJwtIssuer() { return jwtIssuer; }
    public void setJwtIssuer(String v) { jwtIssuer = v; }
    public String getUserNameAttribute() { return userNameAttribute; }
    public void setUserNameAttribute(String v) { userNameAttribute = v; }
    public String getLogoutUrl() { return logoutUrl; }
    public void setLogoutUrl(String v) { logoutUrl = v; }
    public List<String> getJwtAlgorithms() { return jwtAlgorithms; }
    public void setJwtAlgorithms(List<String> v) {
        List<String> clean = new ArrayList<>();
        if (v != null) for (String a : v) if (a != null && !a.trim().isEmpty()) clean.add(a.trim());
        jwtAlgorithms = clean.isEmpty() ? new ArrayList<>(java.util.Collections.singletonList("RS256")) : clean;
    }
    public boolean isPkce() { return pkce; }
    public void setPkce(boolean v) { pkce = v; }
    public String getLoginMode() { return loginMode; }
    public void setLoginMode(String v) { loginMode = v; }
    public String getRegistrationId() { return registrationId; }
    public void setRegistrationId(String v) { registrationId = v; }
    public String getAllowRule() { return allowRule; }
    public void setAllowRule(String v) { allowRule = v; }
    public String getDenyRule() { return denyRule; }
    public void setDenyRule(String v) { denyRule = v; }
    public List<String> getDenyEmailDomains() { return denyEmailDomains; }
    public void setDenyEmailDomains(List<String> v) {
        // "${PARTNER_DENY_EMAIL_DOMAINS:}" can bind as [""]: drop blanks so an empty value never counts as a rule
        List<String> clean = new ArrayList<>();
        if (v != null) for (String d : v) if (d != null && !d.trim().isEmpty()) clean.add(d.trim());
        denyEmailDomains = clean;
    }
}
