# SSO clients: Vue, JSP, Nexacro

One SSO server (`server/`, a SAML Service Provider) serves every app. The IdP is registered **once**
(Entity ID = `APP_URL/saml/metadata`, ACS = `APP_URL/saml/acs`); each app only talks to the SSO server.

| App | How it logs in | Folder |
|---|---|---|
| **Vue 3** (browser SPA) | Redirect to `/saml/login?returnTo=…`, then call `/api/me` with the session cookie (CORS + credentials) | `vue/` |
| **JSP / Servlet** (server-side) | `SsoFilter` redirects to the SSO server, gets a **one-time ticket** on return, verifies it server-to-server, creates its own HTTP session | `jsp/` |
| **Nexacro** (HTML5 runtime) | Served by a Java web app protected by the same `SsoFilter`; the Nexacro form reads the user from a `userinfo.jsp` dataset | `nexacro/` |

```
Vue (browser) ──returnTo──▶ SSO server ──SAML──▶ IdP            cookie session on the SSO server
JSP / Nexacro ──returnTo&mode=ticket──▶ SSO server ──SAML──▶ IdP
   ◀── 302 returnTo?ticket=… ──   then  JSP ──POST /api/sso/verify (Bearer secret)──▶ SSO server ──▶ user
```

## SSO server settings (`server/.env`)

```
APP_URL=http://localhost:4000            # the SSO server's own public origin
ALLOWED_RETURN_ORIGINS=http://localhost:3000,http://localhost:5173,http://localhost:8080
                                         # origins that may receive users back (returnTo) and call /api (CORS)
SSO_CLIENT_SECRET=<long random string>   # enables ticket verification for JSP/Nexacro; same value in SsoFilter
COOKIE_SAMESITE=lax                      # 'none' (needs HTTPS) only if apps and SSO server are on different sites
TRUST_PROXY=1                            # when behind an HTTPS reverse proxy
```

- `returnTo` must be a same-site path or an absolute URL whose **origin is in `ALLOWED_RETURN_ORIGINS`**; anything
  else falls back to `/` (prevents open redirects).
- "Same site" means the same registrable domain (`app.corp.example` + `sso.corp.example` are same-site; ports don't matter).
- Tickets are single-use, expire after 60 s (`TICKET_TTL_MS`) and live in server memory, like the sessions.
  Running several SSO server instances needs a shared store (e.g. Redis) for both.

## What was verified

- Server (SAML login → ACS → session, tickets, CORS, redirect checks): automated tests with a fake IdP that signs SAML responses.
- Java `SsoClient`, `NexacroXml`, `SsoFilter`: compiled for Java 8 against Servlet 4.0.1 and run against the real server
  (the filter with mock servlet objects, not inside a real Tomcat).
- Vue helpers: unit-tested with Vue 3's reactivity and a fake router. Not run inside a real Vue app.
- **Not verified**: real IdP, real Tomcat/JSP rendering, Nexacro Studio/runtime. The Nexacro part follows Nexacro's
  documented `transaction()` and XML dataset conventions; check it in your Nexacro version.
