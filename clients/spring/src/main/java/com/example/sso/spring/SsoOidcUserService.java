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
    private final SsoProperties props;

    public SsoOidcUserService(SsoProperties props) {
        this.props = props;
    }

    @Override
    public OidcUser loadUser(OidcUserRequest request) throws OAuth2AuthenticationException {
        OidcUser user = super.loadUser(request);
        OidcIdToken token = request.getIdToken();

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
        String claim = "acr";
        String values = rule.trim();
        int i = values.indexOf(':');
        if (i > 0) { claim = values.substring(0, i); values = values.substring(i + 1); }
        Set<String> accepted = new HashSet<>();
        for (String v : values.split("\\|")) accepted.add(v.trim());

        Object got = token.getClaims().get(claim);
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
        return new OAuth2AuthenticationException(new OAuth2Error(code));
    }
}
