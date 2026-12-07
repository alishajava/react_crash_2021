import com.example.sso.SsoFilter;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import javax.servlet.FilterChain;
import javax.servlet.FilterConfig;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;

/** Drives SsoFilter with mock servlet objects against a real SSO server.
 *  java SsoFilterCheck <ssoBaseUrl> <secret> <validTicket> */
public class SsoFilterCheck {
    static class Sess { Map<String, Object> attrs = new HashMap<String, Object>(); boolean valid = true; int maxInactive = -1; }
    static class Result { String redirect; int error; boolean chained; }

    static Sess current; // the browser's session (cookie)

    @SuppressWarnings("unchecked")
    static <T> T proxy(Class<T> c, InvocationHandler h) {
        return (T) Proxy.newProxyInstance(c.getClassLoader(), new Class<?>[]{c}, h);
    }

    static HttpSession sessionProxy(final Sess s) {
        return proxy(HttpSession.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getAttribute": return s.attrs.get(a[0]);
                case "setAttribute": s.attrs.put((String) a[0], a[1]); return null;
                case "setMaxInactiveInterval": s.maxInactive = (Integer) a[0]; return null;
                case "invalidate": s.valid = false; if (current == s) current = null; return null;
                default: return null;
            }
        });
    }

    static Result run(SsoFilter f, final String method, final String uri, final String query, final Map<String, String> params) throws Exception {
        final Result r = new Result();
        HttpServletRequest req = proxy(HttpServletRequest.class, (p, m, a) -> {
            switch (m.getName()) {
                case "getMethod": return method;
                case "getRequestURI": return uri;
                case "getContextPath": return "/app";
                case "getServletPath": { String sp = uri.substring("/app".length()); int sc = sp.indexOf(';'); return sc < 0 ? sp : sp.substring(0, sc); }
                case "getPathInfo": return null;
                case "getQueryString": return query;
                case "getParameter": return params.get(a[0]);
                case "getHeader": return null;
                case "getSession":
                    boolean create = a == null || a.length == 0 || (Boolean) a[0];
                    if (current == null && create) current = new Sess();
                    return current == null ? null : sessionProxy(current);
                default: return null;
            }
        });
        HttpServletResponse res = proxy(HttpServletResponse.class, (p, m, a) -> {
            if (m.getName().equals("sendRedirect")) r.redirect = (String) a[0];
            if (m.getName().equals("sendError")) r.error = (Integer) a[0];
            return null;
        });
        FilterChain chain = (rq, rs) -> r.chained = true;
        f.doFilter(req, res, chain);
        return r;
    }

    static boolean hybrid = false;
    static boolean timed = false;

    public static void main(String[] a) throws Exception {
        final String sso = a[0], secret = a[1], ticket = a[2], ticket2 = a[3];
        FilterConfig cfg = proxy(FilterConfig.class, (p, m, args) -> {
            if (!m.getName().equals("getInitParameter")) return null;
            switch ((String) args[0]) {
                case "ssoBaseUrl": return sso;
                case "appBaseUrl": return "http://localhost:8080/";
                case "clientSecret": return secret;
                case "excludePaths": return "/static,/health";
                case "accessRules": return "/admin=admins|hr;/report=hr";
                case "idleTimeoutMinutes": return timed ? "20" : null;
                case "absoluteTimeoutMinutes": return timed ? "60" : null;
                case "appPasswordPage": return timed ? "/app-password.jsp" : null;
                case "appPasswordMaxAgeMinutes": return timed ? "10" : null;
                case "loginPage": return hybrid ? "/login.jsp" : null;
                case "localAuthAttribute": return hybrid ? "LOCAL_USER" : null;
                default: return null;
            }
        });
        SsoFilter f = new SsoFilter();
        f.init(cfg);
        Map<String, String> none = new HashMap<String, String>();
        Result r;

        r = run(f, "GET", "/app/page.jsp", "x=1", none);
        System.out.println("A.redirect=" + r.redirect + " chained=" + r.chained);

        r = run(f, "GET", "/app/p.jsp;jsessionid=ABC", null, none);
        System.out.println("G.redirect=" + r.redirect);

        r = run(f, "POST", "/app/tx.do", null, none);
        System.out.println("D.error=" + r.error + " chained=" + r.chained);

        r = run(f, "GET", "/app/static/x.js", null, none);
        System.out.println("F.chained=" + r.chained);

        Map<String, String> bad = new HashMap<String, String>();
        bad.put("ticket", "bogus");
        r = run(f, "GET", "/app/page.jsp", "x=1&ticket=bogus", bad);
        System.out.println("E.redirect=" + r.redirect + " session=" + (current != null));

        Sess before = new Sess(); current = before; // an old anonymous session must not survive login
        Map<String, String> good = new HashMap<String, String>();
        good.put("ticket", ticket);
        r = run(f, "GET", "/app/page.jsp", "x=1&ticket=" + ticket, good);
        System.out.println("B.redirect=" + r.redirect + " oldSessionInvalidated=" + !before.valid
                + " user=" + ((Map<?, ?>) current.attrs.get(SsoFilter.SESSION_USER)).get("email"));

        r = run(f, "GET", "/app/page.jsp", "x=1", none);
        System.out.println("C.chained=" + r.chained);

        Sess so = new Sess(); current = so;
        r = run(f, "GET", "/app/sso/logout", null, none);
        System.out.println("N.redirect=" + r.redirect + " invalidated=" + !so.valid);

        // Hybrid mode: own login page (employee SSO button + partner form), partners marked by session attribute LOCAL_USER
        hybrid = true;
        SsoFilter h = new SsoFilter();
        h.init(cfg);
        current = null;
        r = run(h, "GET", "/app/page.jsp", "x=1", none);
        System.out.println("P.redirect=" + r.redirect);
        r = run(h, "GET", "/app/login.jsp", null, none);
        System.out.println("Q.chained=" + r.chained);
        Map<String, String> rt = new HashMap<String, String>();
        rt.put("returnTo", "/app/page.jsp?x=1");
        r = run(h, "GET", "/app/sso/login", "returnTo=/app/page.jsp?x=1", rt);
        System.out.println("R.redirect=" + r.redirect);
        rt.put("returnTo", "//evil.com/x");
        r = run(h, "GET", "/app/sso/login", null, rt);
        System.out.println("S.redirect=" + r.redirect);
        rt.put("returnTo", "/other/page");
        r = run(h, "GET", "/app/sso/login", null, rt);
        System.out.println("T.redirect=" + r.redirect);
        Sess partner = new Sess();
        partner.attrs.put("LOCAL_USER", "partner1");
        current = partner;
        r = run(h, "GET", "/app/page.jsp", null, none);
        System.out.println("U.chained=" + r.chained);
        r = run(h, "GET", "/app/admin/x.jsp", null, none);
        System.out.println("V.chained=" + r.chained + " error=" + r.error);
        r = run(h, "POST", "/app/tx.do", null, none);
        System.out.println("W.chained=" + r.chained + " error=" + r.error);
        current = null;
        r = run(h, "POST", "/app/tx.do", null, none);
        System.out.println("X.error=" + r.error);
        hybrid = false;

        // Per-system session rules + app-specific second password
        timed = true;
        SsoFilter tf = new SsoFilter();
        tf.init(cfg);
        current = null;
        Map<String, String> gt = new HashMap<String, String>();
        gt.put("ticket", ticket2);
        r = run(tf, "GET", "/app/page.jsp", "ticket=" + ticket2, gt);
        System.out.println("Y.idle=" + current.maxInactive + " loginAt=" + (current.attrs.get(SsoFilter.SESSION_LOGIN_AT) != null));
        Sess ts = current;
        r = run(tf, "GET", "/app/page.jsp", "x=1", none);
        System.out.println("Z1.redirect=" + r.redirect + " chained=" + r.chained);
        r = run(tf, "POST", "/app/tx.do", null, none);
        System.out.println("Z2.error=" + r.error + " chained=" + r.chained);
        r = run(tf, "GET", "/app/app-password.jsp", null, none);
        System.out.println("Z3.chained=" + r.chained);
        ts.attrs.put(SsoFilter.SESSION_APP_PASSWORD_AT, Long.valueOf(System.currentTimeMillis()));
        r = run(tf, "GET", "/app/page.jsp", null, none);
        System.out.println("Z4.chained=" + r.chained);
        ts.attrs.put(SsoFilter.SESSION_APP_PASSWORD_AT, Long.valueOf(System.currentTimeMillis() - 30L * 60000L));
        r = run(tf, "GET", "/app/page.jsp", null, none);
        System.out.println("Z5.redirect=" + r.redirect);
        ts.attrs.put(SsoFilter.SESSION_APP_PASSWORD_AT, Long.valueOf(System.currentTimeMillis()));
        ts.attrs.put(SsoFilter.SESSION_LOGIN_AT, Long.valueOf(System.currentTimeMillis() - 2L * 3600000L));
        r = run(tf, "GET", "/app/page.jsp", null, none);
        System.out.println("Z6.chained=" + r.chained + " invalidated=" + !ts.valid + " redirect=" + r.redirect);
        timed = false;

        // Group rules (the logged-in user comes from current's session; groups are comma-joined)
        String[][] cases = {
            {"H", "/app/admin/x.jsp", "employees,admins"},   // in 'admins' -> allowed
            {"I", "/app/admin/x.jsp", "employees"},          // no group -> 403
            {"J", "/app/administrator.jsp", "employees"},    // prefix must end at a path boundary -> not covered
            {"K", "/app/report", "admins"},                  // admins is not enough for /report -> 403
            {"L", "/app/admin/x.jsp", ""},                   // no groups at all -> 403
        };
        for (String[] c : cases) {
            Sess s2 = new Sess();
            Map<String, String> u = new HashMap<String, String>();
            u.put("email", "x@y"); u.put("groups", c[2]);
            s2.attrs.put(SsoFilter.SESSION_USER, u);
            current = s2;
            r = run(f, "GET", c[1], null, none);
            System.out.println(c[0] + ".chained=" + r.chained + " error=" + r.error);
        }
    }
}
