package com.example.sso.spring;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/**
 * Runs after the ID token is validated (signature, issuer, audience, nonce are done by Spring).
 * 1) refuses the login unless the token proves OTP (acr / amr)
 * 2) refuses the login unless the user is in an allowed group
 * 3) maps the groups claim to ROLE_<group> authorities and adds SSO_LOGIN
 */
public class SsoOidcUserService extends OidcUserService {
    /**
     * Marks "logged in through SSO (OIDC)". Added by us on purpose: Spring's own default authority differs by
     * version (ROLE_USER up to 5.6, OIDC_USER from 5.7), and a ROLE_USER check would also let partners in.
     */
    public static final String SSO_LOGIN = "SSO_LOGIN";
    /** Marks "partner logged in through the existing SSO". Never gives SSO_LOGIN (employee area). */
    public static final String PARTNER_SSO_LOGIN = "PARTNER_SSO_LOGIN";
    private final SsoProperties props;
    private final PartnerProperties partner;

    public SsoOidcUserService(SsoProperties props) {
        this(props, new PartnerProperties());
    }

    public SsoOidcUserService(SsoProperties props, PartnerProperties partner) {
        this.props = props;
        this.partner = partner;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) throws OAuth2AuthenticationException {
        OidcUser user = super.loadUser(request);
        if (partner.isSso() && partner.getRegistrationId().equals(request.getClientRegistration().getRegistrationId())) {
            return partnerUser(user, request.getIdToken());
        }
        return employeeUser(user, request.getIdToken());
    }

    /** Partner through the EXISTING SSO: only ROLE_PARTNER, employees refused. */
    OidcUser partnerUser(OidcUser user, OidcIdToken token) {
        java.util.Map<String, Object> claims = new java.util.HashMap<>(user.getClaims());
        if (!partner.getAllowRule().trim().isEmpty() && !matches(claims, partner.getAllowRule())) {
            throw denied("partner_not_allowed");
        }
        if (!partner.getDenyRule().trim().isEmpty() && matches(claims, partner.getDenyRule())) {
            throw denied("employee_must_use_new_sso");
        }
        Object email = claims.get("email");
        if (email != null) {
            String e = String.valueOf(email).toLowerCase();
            for (String d : partner.getDenyEmailDomains()) {
                if (e.endsWith("@" + d.trim().toLowerCase())) throw denied("employee_must_use_new_sso");
            }
        }
        // start from an empty list on purpose: no ROLE_USER / OIDC_USER defaults, no SSO_LOGIN
        Collection<GrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority(PARTNER_SSO_LOGIN));
        authorities.add(new SimpleGrantedAuthority("ROLE_PARTNER"));
        String nameAttr = claims.containsKey("preferred_username") ? "preferred_username" : "sub";
        return new DefaultOidcUser(authorities, token, user.getUserInfo(), nameAttr);
    }

    /** Employee through the new Keycloak (NAC + OTP). */
    OidcUser employeeUser(OidcUser user, OidcIdToken token) {

        if (!mfaSatisfied(token)) {
            throw denied("mfa_required");
        }
        Set<String> groups = groups(user, token);
        List<String> allowed = props.getLoginAllowedGroups();
        if (!allowed.isEmpty()) {
            boolean ok = false;
            for (String g : allowed) {
                if (groups.contains(g)) { ok = true; break; }
            }
            if (!ok) throw denied("group_not_allowed");
        }

        Collection<GrantedAuthority> authorities = new ArrayList<>(user.getAuthorities());
        authorities.add(new SimpleGrantedAuthority(SSO_LOGIN));
        for (String g : groups) {
            authorities.add(new SimpleGrantedAuthority("ROLE_" + g));
        }
        return new DefaultOidcUser(authorities, token, user.getUserInfo(), "preferred_username");
    }

    /** rule format: claim:value1|value2  e.g. acr:mfa  or  amr:otp|mfa  (empty = no check) */
    boolean mfaSatisfied(OidcIdToken token) {
        String rule = props.getRequireAcr();
        if (rule == null || rule.trim().isEmpty()) return true;
        return matches(token.getClaims(), rule.trim().contains(":") ? rule.trim() : "acr:" + rule.trim());
    }

    /** claim:value1|value2 - true when the claim (string or list) contains one of the values */
    static boolean matches(java.util.Map<String, Object> claims, String rule) {
        String r = rule.trim();
        int i = r.indexOf(':');
        if (i <= 0) throw new IllegalStateException("rule must look like claim:value1|value2 (got: " + rule + ")");
        String claim = r.substring(0, i).trim();
        Set<String> accepted = new HashSet<>();
        for (String v : r.substring(i + 1).split("\\|")) accepted.add(v.trim());
        Object got = claims.get(claim);
        if (got instanceof Collection) {
            for (Object o : (Collection<?>) got) if (accepted.contains(String.valueOf(o))) return true;
            return false;
        }
        return got != null && accepted.contains(String.valueOf(got));
    }

    private Set<String> groups(OidcUser user, OidcIdToken token) {
        Set<String> out = new HashSet<>();
        Object raw = token.getClaims().get(props.getGroupsClaim());
        if (raw == null) raw = user.getClaims().get(props.getGroupsClaim());
        if (raw instanceof Collection) {
            for (Object o : (Collection<?>) raw) out.add(strip(String.valueOf(o)));
        } else if (raw != null) {
            out.add(strip(String.valueOf(raw)));
        }
        return out;
    }

    /** Keycloak can send "/Employees" (full path) - compare by the plain name. */
    private static String strip(String g) {
        return g.startsWith("/") ? g.substring(1) : g;
    }

    private static OAuth2AuthenticationException denied(String code) {
        // with a description: a null message breaks error pages that print it
        return new OAuth2AuthenticationException(new OAuth2Error(code, "Login refused: " + code, null), "Login refused: " + code);
    }
}
