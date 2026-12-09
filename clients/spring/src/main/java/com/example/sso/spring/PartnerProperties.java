package com.example.sso.spring;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How partners (not employees) log in. Employees always use the new Keycloak (NAC + OTP).
 *   login-mode: form -> each app's own id/password (default)
 *   login-mode: sso  -> the EXISTING SSO (OIDC), registered as spring.security.oauth2.client.registration.<registration-id>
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

    public boolean isSso() { return "sso".equalsIgnoreCase(loginMode == null ? "" : loginMode.trim()); }

    /** Fails startup when the existing SSO is on without any rule: an employee could log in there and skip NAC + OTP. */
    public void validate() {
        String mode = loginMode == null ? "" : loginMode.trim().toLowerCase();
        if (!mode.equals("form") && !mode.equals("sso")) {
            throw new IllegalStateException("app.partner.login-mode must be form or sso");
        }
        if (isSso() && blank(allowRule) && blank(denyRule) && denyEmailDomains.isEmpty()) {
            throw new IllegalStateException("app.partner.login-mode=sso needs app.partner.allow-rule (recommended), deny-rule"
                + " or deny-email-domains. Otherwise employees could log in through the existing SSO and skip NAC + OTP.");
        }
    }

    private static boolean blank(String s) { return s == null || s.trim().isEmpty(); }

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
