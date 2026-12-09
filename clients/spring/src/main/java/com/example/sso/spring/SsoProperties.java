package com.example.sso.spring;

import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app.sso")
public class SsoProperties {
    private String acrValues = "";
    private String requireAcr = "";
    private String groupsClaim = "groups";
    private int absoluteTimeoutMinutes = 0;
    private List<String> loginAllowedGroups = new ArrayList<>();
    private String postLogoutUri = "{baseUrl}/";
    /** spring.security.oauth2.client.registration.<id> of the new Keycloak (employees) */
    private String registrationId = "keycloak";

    public String getAcrValues() { return acrValues; }
    public void setAcrValues(String v) { this.acrValues = v; }
    public String getRequireAcr() { return requireAcr; }
    public void setRequireAcr(String v) { this.requireAcr = v; }
    public String getGroupsClaim() { return groupsClaim; }
    public void setGroupsClaim(String v) { this.groupsClaim = v; }
    public int getAbsoluteTimeoutMinutes() { return absoluteTimeoutMinutes; }
    public void setAbsoluteTimeoutMinutes(int v) { this.absoluteTimeoutMinutes = v; }
    public List<String> getLoginAllowedGroups() { return loginAllowedGroups; }
    public void setLoginAllowedGroups(List<String> v) { this.loginAllowedGroups = v; }
    public String getRegistrationId() { return registrationId; }
    public void setRegistrationId(String v) { this.registrationId = v; }
    public String getPostLogoutUri() { return postLogoutUri; }
    public void setPostLogoutUri(String v) { this.postLogoutUri = v; }
}
