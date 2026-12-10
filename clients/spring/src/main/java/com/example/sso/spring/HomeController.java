package com.example.sso.spring;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HomeController {
    private final SsoProperties props;

    public HomeController(SsoProperties props) {
        this.props = props;
    }

    @GetMapping("/")
    public String home(@AuthenticationPrincipal OAuth2User user, CsrfToken csrf,
                       @org.springframework.web.bind.annotation.RequestParam(name = "sso", required = false) String sso) {
        String notice = "denied".equals(sso) ? "<p>Login refused (not allowed for this login type).</p>" : "";
        return user == null
            ? notice + "<a href=\"/oauth2/authorization/" + esc(props.getRegistrationId()) + "\">Employee SSO login</a> | <a href=\"/partner/home\">Partner login</a>"
            : "Hello " + esc(user instanceof OidcUser && ((OidcUser) user).getFullName() != null ? ((OidcUser) user).getFullName() : user.getName())
              + " <form method=post action=/logout style=display:inline>"
              + "<input type=hidden name=" + csrf.getParameterName() + " value=" + csrf.getToken() + ">"
              + "<button>Logout (all systems)</button></form>";
    }

    @GetMapping("/me")
    public Map<String, Object> me(@AuthenticationPrincipal OidcUser user) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("employeeNumber", user.getClaims().get("employeeNumber"));   // join key to hr_employee
        m.put("name", user.getFullName());
        m.put("email", user.getEmail());
        m.put("acr", user.getClaims().get("acr"));
        m.put("groups", user.getClaims().get("groups"));
        return m;
    }

    @GetMapping("/admin/home")
    public String admin() { return "admin only"; }

    @GetMapping("/healthz")
    public String health() { return "ok"; }

    @GetMapping("/partner/login")
    public String partnerLogin(CsrfToken csrf) {
        return "<form method=post action=/partner/login>id <input name=username> pw <input name=password type=password>"
             + "<input type=hidden name=" + csrf.getParameterName() + " value=" + csrf.getToken() + ">"
             + "<button>Login</button></form>";
    }

    @GetMapping("/partner/home")
    public String partnerHome(@AuthenticationPrincipal Object who) {
        String name = who instanceof OAuth2User ? ((OAuth2User) who).getName()
            : who instanceof org.springframework.security.core.userdetails.UserDetails
                ? ((org.springframework.security.core.userdetails.UserDetails) who).getUsername() : "?";
        return "partner area: " + esc(name);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
