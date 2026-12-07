package com.example.sso.spring;

import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HomeController {

    @GetMapping("/")
    public String home(@AuthenticationPrincipal OidcUser user, CsrfToken csrf) {
        return user == null
            ? "<a href=\"/oauth2/authorization/keycloak\">Employee SSO login</a> | <a href=\"/partner/login\">Partner login</a>"
            : "Hello " + esc(user.getFullName() != null ? user.getFullName() : user.getName())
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
    public String partnerHome() { return "partner area"; }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }
}
