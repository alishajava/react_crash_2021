const crypto = require('crypto');
const express = require('express');
const session = require('express-session');
const passport = require('passport');
const { Strategy: SamlStrategy } = require('@node-saml/passport-saml');
const { createHrResolver } = require('./hr');
const { loadIdpMetadata } = require('./idp-metadata');
const { mergeRepeatedAttributes } = require('./saml-attrs');
const { createOidc } = require('./oidc');
const { FileSessionStore } = require('./file-session-store');

const USER_FIELDS = ['id', 'email', 'name', 'employeeId', 'department', 'title', 'manager', 'hrSource'];

// What apps may see: never the SAML session data used for logout.
function publicUser(user) {
  const { saml, oidc, ...rest } = user; // eslint-disable-line no-unused-vars
  return rest;
}

function toForm(user) {
  const p = new URLSearchParams();
  for (const k of USER_FIELDS) if (user[k] !== undefined) p.set(k, String(user[k]));
  p.set('groups', (user.groups || []).join(','));
  return p.toString();
}

function addParam(url, key, value) {
  const u = new URL(url, 'http://placeholder');
  u.searchParams.set(key, value);
  return url.startsWith('/') ? u.pathname + u.search + u.hash : u.toString();
}

// Log values may come from the IdP or the network: strip anything that could forge extra log lines.
const clean = (v) => String(v === undefined || v === null ? '' : v).replace(/[\x00-\x20\x7f]+/g, '_').slice(0, 120);

// Tiny in-memory limiter: returns 0 when allowed, otherwise the seconds until a new attempt is allowed.
function createLimiter(max, windowMs) {
  const hits = new Map();
  return (key) => {
    const now = Date.now();
    const recent = (hits.get(key) || []).filter((t) => now - t < windowMs);
    recent.push(now);
    hits.set(key, recent);
    if (hits.size > 10000) {
      for (const [k, v] of hits) if (now - v[v.length - 1] >= windowMs) hits.delete(k);
    }
    return recent.length > max ? Math.max(1, Math.ceil((windowMs - (now - recent[0])) / 1000)) : 0;
  };
}

// Attribute names IdPs commonly use (first non-empty wins; override with SAML_EMAIL_ATTR / SAML_NAME_ATTR).
const EMAIL_ATTRS = ['email', 'mail', 'emailAddress', 'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress', 'urn:oid:0.9.2342.19200300.100.1.3'];
const NAME_ATTRS = ['displayName', 'cn', 'name', 'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/name', 'urn:oid:2.16.840.1.113730.3.1.241', 'urn:oid:2.5.4.3'];

// Express middleware: 401 when not logged in, 403 unless the user is in at least one of the groups.
function requireGroup(...groups) {
  return (req, res, next) => {
    if (!req.isAuthenticated || !req.isAuthenticated()) return res.status(401).json({ error: 'unauthenticated' });
    const have = (req.user && req.user.groups) || [];
    if (!groups.some((g) => have.includes(g))) return res.status(403).json({ error: 'forbidden', required: groups });
    next();
  };
}

// ACCESS_RULES='{"/api/admin":["admins"],"/api/report":["hr","admins"]}' -> [{prefix, groups}]
function parseAccessRules(text) {
  if (!text) return [];
  let obj;
  try { obj = JSON.parse(text); } catch { throw new Error('ACCESS_RULES must be valid JSON'); }
  return Object.entries(obj).map(([prefix, groups]) => {
    if (!prefix.startsWith('/') || !Array.isArray(groups) || !groups.length || !groups.every((g) => typeof g === 'string')) {
      throw new Error(`ACCESS_RULES entry ${prefix}: expected {"/path": ["group", ...]}`);
    }
    return { prefix: prefix.replace(/\/+$/, ''), groups };
  });
}

const PLACEHOLDER_SECRETS = new Set(['dev-secret-change-me', 'change-me', 'changeme', 'secret']);
const isLocalHost = (h) => h === 'localhost' || h === '127.0.0.1' || h === '::1' || h === '[::1]';

// Production refuses obviously unsafe settings and warns about risky ones.
function checkProduction(env, allowedOrigins, baseUrl) {
  const errors = [];
  const warnings = [];
  if (env.NODE_ENV !== 'production') return { errors, warnings };
  if (env.SESSION_SECRET.length < 32 || PLACEHOLDER_SECRETS.has(env.SESSION_SECRET)) {
    errors.push('SESSION_SECRET must be a random string of at least 32 characters in production.');
  }
  if (env.SSO_CLIENT_SECRET && (env.SSO_CLIENT_SECRET.length < 24 || PLACEHOLDER_SECRETS.has(env.SSO_CLIENT_SECRET))) {
    errors.push('SSO_CLIENT_SECRET must be a random string of at least 24 characters in production.');
  }
  let idpHost = '';
  const idpUrl = env.AUTH_PROTOCOL === 'oidc' ? env.OIDC_ISSUER : env.SAML_ENTRY_POINT;
  try { idpHost = new URL(idpUrl).hostname; } catch { /* reported when the IdP is first used */ }
  if (isLocalHost(idpHost)) errors.push('The IdP URL (SAML_ENTRY_POINT / OIDC_ISSUER) points to localhost (a dev IdP?). Use the real IdP URL in production.');
  if (env.AUTH_PROTOCOL === 'oidc' && env.OIDC_CLIENT_SECRET && env.OIDC_CLIENT_SECRET.length < 16) errors.push('OIDC_CLIENT_SECRET looks too short for production.');
  if (!baseUrl.startsWith('https://')) warnings.push('APP_URL is not https. Session cookies are Secure in production, so login only works over HTTPS.');
  if (!idpUrl.startsWith('https://')) errors.push('The IdP URL must be https in production.');
  const plain = [...allowedOrigins].filter((o) => o.startsWith('http://') && !isLocalHost(new URL(o).hostname));
  if (plain.length) warnings.push(`ALLOWED_RETURN_ORIGINS has non-https origins: ${plain.join(', ')}`);
  if (!(env.LOGIN_ALLOWED_GROUPS || '').trim()) warnings.push('LOGIN_ALLOWED_GROUPS is not set: any account the IdP authenticates can use SSO. To keep partners out, set it to the employee group (e.g. Employees).');
  if (!env.SESSION_DIR) warnings.push('SESSION_DIR is not set: sessions live in memory and are lost on restart.');
  if (!env.TRUST_PROXY) warnings.push('TRUST_PROXY is not set. Behind an HTTPS reverse proxy set TRUST_PROXY=1 (otherwise Secure cookies and client IPs are wrong).');
  return { errors, warnings };
}

function createApp(envIn = process.env, { log = console.log } = {}) {
  let env = envIn;
  // IdP metadata XML fills in what is not set explicitly (explicit env vars win).
  const md = env.SAML_IDP_METADATA_FILE ? loadIdpMetadata(env.SAML_IDP_METADATA_FILE) : null;
  if (md) {
    env = { ...env };
    env.SAML_ENTRY_POINT = env.SAML_ENTRY_POINT || md.entryPoint;
    env.SAML_IDP_CERT = env.SAML_IDP_CERT || md.certs.join(',');
    env.SAML_IDP_ISSUER = env.SAML_IDP_ISSUER || md.entityId;
    env.SAML_AUTHN_BINDING = env.SAML_AUTHN_BINDING || md.binding;
    env.SAML_LOGOUT_URL = env.SAML_LOGOUT_URL || md.logoutUrl;
  }
  const protocol = (env.AUTH_PROTOCOL || 'saml').toLowerCase();
  if (!['saml', 'oidc'].includes(protocol)) throw new Error(`AUTH_PROTOCOL must be saml or oidc (got ${env.AUTH_PROTOCOL})`);
  if (protocol === 'oidc' && env.AUTH_PROTOCOL !== 'oidc') env = { ...env, AUTH_PROTOCOL: 'oidc' };
  const required = protocol === 'oidc' ? ['OIDC_ISSUER', 'OIDC_CLIENT_ID', 'SESSION_SECRET'] : ['SAML_ENTRY_POINT', 'SAML_IDP_CERT', 'SESSION_SECRET'];
  const missing = required.filter((k) => !env[k]);
  if (missing.length) throw new Error(`Missing env: ${missing.join(', ')}`);

  const baseUrl = env.APP_URL || 'http://localhost:3000'; // browser-facing origin (CRA proxies /api, /saml)
  const oidc = protocol === 'oidc' ? createOidc(env, baseUrl) : null;
  // OIDC claim names for HR fields (default: employeeNumber, department, title, manager, groups).
  const resolveHr = createHrResolver(oidc ? { ...env, SAML_ATTR_MAP: JSON.stringify(oidc.claimMap) } : env);
  const issuer = env.SAML_ISSUER || `${baseUrl}/saml/metadata`;
  const audit = (event, fields = {}) =>
    log(`[audit] ${new Date().toISOString()} event=${event} ` + Object.entries(fields).map(([k, v]) => `${k}=${clean(v)}`).join(' '));

  // Other apps (Vue, JSP, Nexacro, ...) allowed to receive users back / call /api from the browser.
  const allowedOrigins = new Set(
    (env.ALLOWED_RETURN_ORIGINS || '').split(',').map((s) => s.trim()).filter(Boolean).map((o) => new URL(o).origin)
  );
  allowedOrigins.add(new URL(baseUrl).origin); // the SP's own origin is always allowed
  const clientSecret = env.SSO_CLIENT_SECRET || ''; // enables server-to-server ticket verification
  const ticketTtl = Number(env.TICKET_TTL_MS || 60000);
  const tickets = new Map(); // one-time login tickets: ticket -> { user, exp }

  const sameSite = (env.COOKIE_SAMESITE || 'lax').toLowerCase();
  const secureCookie = env.NODE_ENV === 'production' || sameSite === 'none';
  const sessionTtlMs = Number(env.SESSION_TTL_MIN || 480) * 60000; // idle timeout (renewed on each request)

  // SESSION_DIR: keep sessions on disk so a restart does not log everyone out (default: in memory).
  const sessionStore = env.SESSION_DIR ? new FileSessionStore({ dir: env.SESSION_DIR, ttlMs: sessionTtlMs }) : null;

  // Single logout (SLO) needs the IdP's logout URL (from the metadata, or SAML_LOGOUT_URL). Off with SAML_SLO=false.
  const sloEnabled = protocol === 'oidc' ? env.SAML_SLO !== 'false' : Boolean(env.SAML_LOGOUT_URL) && env.SAML_SLO !== 'false';
  const logoutStates = new Map(); // RelayState -> where to send the user once the IdP confirmed the logout

  const prod = checkProduction(env, allowedOrigins, baseUrl);
  if (prod.errors.length) throw new Error('Unsafe production configuration:\n- ' + prod.errors.join('\n- '));

  const limitLogin = createLimiter(Number(env.RATE_LIMIT_LOGIN || 60), 60000);
  const limitVerify = createLimiter(Number(env.RATE_LIMIT_VERIFY || 30), 60000);
  const limited = (limiter, what) => (req, res, next) => {
    const wait = limiter(req.ip);
    if (!wait) return next();
    audit('rate_limited', { what, ip: req.ip });
    res.set('Retry-After', String(wait));
    res.status(429).json({ error: 'too_many_requests', retryAfterSeconds: wait });
  };

  // An assertion may be used once: remember its ID until it would have expired anyway.
  const seenAssertions = new Map();
  const assertionSeenBefore = (id) => {
    if (!id) return false;
    const now = Date.now();
    for (const [k, exp] of seenAssertions) if (exp < now) seenAssertions.delete(k);
    if (seenAssertions.has(id)) return true;
    seenAssertions.set(id, now + 15 * 60000);
    return false;
  };

  if (!oidc) passport.use(
    new SamlStrategy(
      {
        callbackUrl: `${baseUrl}/saml/acs`,
        passReqToCallback: true,
        logoutCallbackUrl: `${baseUrl}/saml/slo`,
        ...(sloEnabled ? { logoutUrl: env.SAML_LOGOUT_URL } : {}),
        entryPoint: env.SAML_ENTRY_POINT,
        issuer,
        // Several certificates (comma separated) are accepted: lets you roll over the IdP signing key.
        idpCert: env.SAML_IDP_CERT.includes(',') ? env.SAML_IDP_CERT.split(',').map((c) => c.trim()).filter(Boolean) : env.SAML_IDP_CERT,
        ...(env.SAML_IDP_ISSUER ? { idpIssuer: env.SAML_IDP_ISSUER } : {}), // also checks <Issuer> of the response
        ...(env.SAML_NAMEID_FORMAT ? { identifierFormat: env.SAML_NAMEID_FORMAT } : {}),
        acceptedClockSkewMs: Number(env.SAML_CLOCK_SKEW_MS || 5000),
        ...(env.SAML_AUTHN_BINDING === 'post' ? { authnRequestBinding: 'HTTP-POST' } : {}),
        wantAssertionsSigned: true,
        wantAuthnResponseSigned: false,
        identifierFormat: null, // overridden by SAML_NAMEID_FORMAT below
        // 'ifPresent': a response that names the request it answers must match one we sent (blocks replay and
        // login CSRF). 'always' also rejects IdP-initiated responses. In-memory: single SSO server instance.
        validateInResponseTo: env.SAML_VALIDATE_IN_RESPONSE_TO || 'ifPresent',
      },
      (req, profile, done) => {
        const assertionXml = typeof profile.getAssertionXml === 'function' ? profile.getAssertionXml() : '';
        const assertionId = (/<(?:\w+:)?Assertion\b[^>]*\sID="([^"]+)"/.exec(assertionXml) || [])[1];
        mergeRepeatedAttributes(profile, assertionXml);
        if (assertionSeenBefore(assertionId)) return done(new Error('SAML assertion was already used (replay)'));
        const attr = (names, defaults) => {
          for (const n of (names ? names.split(',').map((x) => x.trim()) : defaults)) {
            const v = profile[n];
            if (v !== undefined && v !== null && v !== '') return String(Array.isArray(v) ? v[0] : v);
          }
          return undefined;
        };
        const email = attr(env.SAML_EMAIL_ATTR, EMAIL_ATTRS) || profile.nameID;
        const displayName = attr(env.SAML_NAME_ATTR, NAME_ATTRS);
        resolveHr(profile)
          .then((hr) =>
            done(null, {
              id: profile.nameID,
              // kept only inside the session, to build a logout request later; never sent to apps
              saml: { nameID: profile.nameID, nameIDFormat: profile.nameIDFormat, sessionIndex: profile.sessionIndex },
              email,
              name: displayName || email,
              ...hr,
            })
          )
          .catch(done);
      },
      // The IdP asked us to log a user out: the same user as the one in this browser session?
      (req, profile, done) => done(null, req.user && req.user.saml && req.user.saml.nameID === profile.nameID ? req.user : profile)
    )
  );
  passport.serializeUser((u, done) => done(null, u));
  passport.deserializeUser((u, done) => done(null, u));

  const app = express();
  app.get('/healthz', (req, res) => res.set('Cache-Control', 'no-store').json({ status: 'ok' })); // for load balancers / monitors
  if (env.TRUST_PROXY) app.set('trust proxy', Number(env.TRUST_PROXY) || env.TRUST_PROXY);

  app.use((req, res, next) => {
    res.set({ 'X-Content-Type-Options': 'nosniff', 'X-Frame-Options': 'DENY', 'Referrer-Policy': 'no-referrer' });
    if (secureCookie) res.set('Strict-Transport-Security', 'max-age=15552000');
    next();
  });
  app.use(['/api', '/saml/login', '/saml/acs'], (req, res, next) => {
    res.set('Cache-Control', 'no-store');
    next();
  });

  // CORS for /api: only origins listed in ALLOWED_RETURN_ORIGINS, with cookies.
  app.use('/api', (req, res, next) => {
    const origin = req.headers.origin;
    if (origin && allowedOrigins.has(origin)) {
      res.set('Access-Control-Allow-Origin', origin);
      res.set('Access-Control-Allow-Credentials', 'true');
      res.append('Vary', 'Origin');
      if (req.method === 'OPTIONS') {
        res.set('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
        res.set('Access-Control-Allow-Headers', req.headers['access-control-request-headers'] || 'Content-Type');
        return res.sendStatus(204);
      }
    }
    next();
  });

  // State-changing /api calls from a browser must come from an allowed origin (CSRF defense).
  // Server-to-server calls (e.g. ticket verify) send no Origin header and are authenticated by their secret.
  app.use('/api', (req, res, next) => {
    const origin = req.headers.origin;
    if (!['GET', 'HEAD', 'OPTIONS'].includes(req.method) && origin && !allowedOrigins.has(origin)) {
      audit('origin_denied', { ip: req.ip, origin, path: req.path });
      return res.status(403).json({ error: 'origin_not_allowed' });
    }
    next();
  });

  app.use(
    session({
      ...(sessionStore ? { store: sessionStore } : {}),
      name: secureCookie ? '__Host-sso.sid' : 'sso.sid',
      secret: env.SESSION_SECRET,
      resave: false,
      saveUninitialized: false,
      rolling: true,
      cookie: { httpOnly: true, sameSite, secure: secureCookie, maxAge: sessionTtlMs },
    })
  );
  app.use(express.urlencoded({ extended: false }));
  app.use(express.json());
  app.use(passport.initialize());
  app.use(passport.session());

  // Group-based access control for any path: every matching rule must pass. Matches whole path segments.
  const accessRules = parseAccessRules(env.ACCESS_RULES);
  if (accessRules.length) {
    app.use((req, res, next) => {
      const hit = accessRules.filter((r) => req.path === r.prefix || req.path.startsWith(r.prefix + '/'));
      let i = 0;
      const step = (err) => (err || i >= hit.length ? next(err) : (() => { const r = hit[i++]; requireGroup(...r.groups)(req, res, (e) => { if (!e && !res.headersSent) step(); }); })());
      step();
    });
  }

  // Where to send the user after login: a same-site path, or an absolute URL on an allowed origin.
  function parseReturnTo(v) {
    if (typeof v !== 'string' || !v) return null;
    if (/^\/(?![/\\])[^\\\x00-\x1f]*$/.test(v)) return { url: v, origin: null };
    try {
      const u = new URL(v);
      if ((u.protocol === 'http:' || u.protocol === 'https:') && allowedOrigins.has(u.origin)) {
        return { url: u.toString(), origin: u.origin };
      }
    } catch {
      /* not a URL */
    }
    return null;
  }

  function issueTicket(user) {
    const now = Date.now();
    for (const [k, v] of tickets) if (v.exp < now) tickets.delete(k);
    const ticket = crypto.randomBytes(24).toString('base64url');
    tickets.set(ticket, { user: publicUser(user), exp: now + ticketTtl });
    return ticket;
  }

  const refuse = (res, lines) => res.status(400).type('text/plain').send(lines.join('\n') + '\n');

  app.get('/saml/login', limited(limitLogin, 'login'), (req, res, next) => {
    const wanted = req.query.returnTo; // strict: a bad returnTo is refused with an explanation
    const rt = parseReturnTo(wanted || req.query.next); // legacy "next": bad values quietly become "/"
    if (wanted && !rt) {
      return refuse(res, [
        'Login refused: returnTo is not allowed.',
        'Use a path on this server (e.g. /) or a full URL whose origin is listed in ALLOWED_RETURN_ORIGINS in server/.env,',
        'then restart the SSO server.',
        `Allowed origins right now: ${[...allowedOrigins].join(', ') || '(none)'}`,
      ]);
    }
    const wantsTicket = req.query.mode === 'ticket';
    if (wantsTicket && !clientSecret) {
      return refuse(res, [
        'Login refused: ticket login (mode=ticket) is disabled on this SSO server.',
        'Set SSO_CLIENT_SECRET in server/.env (same value as the JSP/Nexacro app) and restart the SSO server.',
      ]);
    }
    if (wantsTicket && !(rt && rt.origin)) {
      return refuse(res, ['Login refused: mode=ticket needs returnTo to be a full URL on an allowed origin.']);
    }
    req.session.returnTo = rt ? rt.url : '/';
    // mode=ticket: for server-side apps (JSP, Nexacro server). They get ?ticket=... and verify it server-to-server.
    req.session.ticketMode = wantsTicket;
    if (oidc) {
      return oidc.authUrl(req).then(
        (url) => res.redirect(url),
        (err) => {
          log(`[sso] cannot start OIDC login: ${err.message}`);
          audit('login_failed', { ip: req.ip, reason: `start: ${err.message}` });
          res.redirect(addParam(req.session.returnTo, 'sso', 'failed'));
        }
      );
    }
    passport.authenticate('saml')(req, res, next);
  });

  // Shared by SAML (ACS) and OIDC (callback): create the session, then send the user back (with a ticket for JSP/Nexacro).
  // LOGIN_ALLOWED_GROUPS=Employees : only users in one of these groups may use SSO (e.g. employees only;
  // business partners use each app's own ID/password login). Group names match exactly.
  const allowedLoginGroups = (env.LOGIN_ALLOWED_GROUPS || '').split(',').map((g) => g.trim()).filter(Boolean);
  function completeLogin(req, res, next, user) {
    const { returnTo = '/', ticketMode = false } = req.session || {};
    if (allowedLoginGroups.length && !(user.groups || []).some((g) => allowedLoginGroups.includes(g))) {
      audit('login_denied', { ip: req.ip, user: user.email, reason: 'not in LOGIN_ALLOWED_GROUPS' });
      delete req.session.returnTo;
      delete req.session.ticketMode;
      return res.redirect(addParam(returnTo, 'sso', 'denied'));
    }
    req.logIn(user, { keepSessionInfo: true }, (loginErr) => {
      if (loginErr) return next(loginErr);
      delete req.session.returnTo;
      delete req.session.ticketMode;
      audit('login_ok', { ip: req.ip, user: user.email, ticket: ticketMode ? 'yes' : 'no' });
      if (ticketMode) return res.redirect(addParam(returnTo, 'ticket', issueTicket(user)));
      res.redirect(returnTo);
    });
  }
  const loginFailed = (req, res, reason) => {
    audit('login_failed', { ip: req.ip, reason });
    res.redirect(addParam((req.session && req.session.returnTo) || '/', 'sso', 'failed'));
  };

  if (oidc) {
    // IdP -> us after login: ?code=...&state=... (the IdP shows the password / OTP screens before this)
    app.get('/oidc/callback', limited(limitLogin, 'callback'), async (req, res, next) => {
      try {
        const { claims, idToken } = await oidc.finish(req);
        const email = claims.email || claims.preferred_username || claims.sub;
        const hr = await resolveHr({ ...claims, nameID: email, email });
        hr.hrSource = hr.hrSource.replace('saml', 'oidc'); // where the HR fields came from: oidc | oidc+nac
        completeLogin(req, res, next, {
          id: email,
          oidc: { idToken }, // only inside the session, to log out at the IdP later; never sent to apps
          email,
          name: claims.displayName || claims.name || claims.preferred_username || email,
          ...hr,
        });
      } catch (err) {
        log(`[sso] OIDC login rejected: ${err.message}`);
        loginFailed(req, res, err.message);
      }
    });
    // The IdP sends the browser here after it ended its own session (RP-initiated logout).
    app.get('/oidc/logged-out', (req, res) => {
      const state = logoutStates.get(req.query.state);
      if (state) logoutStates.delete(req.query.state);
      audit('slo_ack', { ip: req.ip });
      res.redirect(state ? state.returnTo : '/');
    });
  }

  if (!oidc) app.post('/saml/acs', limited(limitLogin, 'acs'), (req, res, next) => {
    passport.authenticate('saml', { keepSessionInfo: true }, (err, user) => {
      if (err || !user) {
        if (err) log(`[sso] SAML response rejected: ${err.message}`);
        return loginFailed(req, res, err ? err.message : 'no user');
      }
      completeLogin(req, res, next, user);
    })(req, res, next);
  });

  if (!oidc) app.get('/saml/metadata', (req, res) => {
    const strategy = passport._strategy('saml');
    res.type('application/xml').send(strategy.generateServiceProviderMetadata(null, null));
  });

  app.get('/api/me', (req, res) => {
    if (!req.isAuthenticated()) return res.status(401).json({ authenticated: false });
    res.json({ authenticated: true, user: publicUser(req.user) });
  });

  // Server-to-server: exchange a one-time ticket for the user. Needs SSO_CLIENT_SECRET.
  app.post('/api/sso/verify', limited(limitVerify, 'verify'), (req, res) => {
    if (!clientSecret) return res.status(404).json({ error: 'disabled' });
    const given = Buffer.from((req.headers.authorization || '').replace(/^Bearer /, ''));
    const expected = Buffer.from(clientSecret);
    if (given.length !== expected.length || !crypto.timingSafeEqual(given, expected)) {
      audit('verify_denied', { ip: req.ip, reason: 'bad_secret' });
      return res.status(401).json({ error: 'unauthorized' });
    }
    const body = req.body || {};
    const rec = tickets.get(body.ticket);
    tickets.delete(body.ticket); // single use
    if (!rec || rec.exp < Date.now()) {
      audit('verify_denied', { ip: req.ip, reason: 'invalid_ticket' });
      return res.status(400).json({ error: 'invalid_ticket' });
    }
    audit('verify_ok', { ip: req.ip, user: rec.user.email });
    if (body.format === 'form') return res.type('application/x-www-form-urlencoded').send(toForm(rec.user));
    res.json({ authenticated: true, user: rec.user });
  });

  // Full logout: end this app session, then ask the IdP to end its own session too (single logout).
  // /saml/logout?returnTo=<url>  (same returnTo rules as login). Without IdP logout URL it only ends our session.
  app.get('/saml/logout', limited(limitLogin, 'logout'), (req, res, next) => {
    const wanted = req.query.returnTo;
    const rt = wanted ? parseReturnTo(wanted) : { url: '/' };
    if (!rt) {
      return refuse(res, [
        'returnTo is not allowed.',
        'Use a path on this server (like /) or an absolute URL whose origin is listed in ALLOWED_RETURN_ORIGINS in server/.env.',
      ]);
    }
    const user = req.user;
    if (!user) return res.redirect(rt.url);
    const finish = (target) => req.logout((err) => {
      if (err) return next(err);
      req.session.destroy(() => res.redirect(target));
    });
    audit('logout', { ip: req.ip, user: user.email, slo: sloEnabled && (user.saml || user.oidc) ? 'yes' : 'no' });
    if (!sloEnabled || !(user.saml || user.oidc)) return finish(rt.url);
    const now = Date.now();
    for (const [k, v] of logoutStates) if (v.exp < now) logoutStates.delete(k);
    const state = crypto.randomBytes(16).toString('base64url');
    logoutStates.set(state, { returnTo: rt.url, exp: now + 10 * 60000 });
    if (oidc) {
      return oidc.endSessionUrl({ idToken: user.oidc && user.oidc.idToken, state }).then(
        (url) => finish(url || rt.url),
        (err) => { log(`[sso] could not build the IdP logout URL: ${err.message}`); finish(rt.url); }
      );
    }
    passport._strategy('saml').logout({ user: user.saml, query: { RelayState: state } }, (err, url) => {
      if (err) {
        log(`[sso] could not build the IdP logout request: ${err.message}`);
        return finish(rt.url); // the local session still ends
      }
      finish(url);
    });
  });

  // IdP -> us: the answer to our logout request (user returns here), or an IdP-initiated logout request
  // (e.g. the user logged out in another app). Signatures are checked by the SAML library.
  if (!oidc) app.all(
    '/saml/slo',
    limited(limitLogin, 'slo'),
    (req, res, next) => {
      const q = { ...req.query, ...(req.body || {}) };
      if (!sloEnabled || !(q.SAMLRequest || q.SAMLResponse)) return res.status(404).type('text/plain').send('Single logout is not enabled or the request is empty.\n');
      const who = req.user && req.user.email;
      if (q.SAMLRequest) audit('slo_request', { ip: req.ip, user: who }); // IdP-initiated logout
      passport.authenticate('saml', {})(req, res, (err) => {
        if (err) return next(err);
        audit('slo_ack', { ip: req.ip, user: who });
        const state = logoutStates.get(q.RelayState);
        if (state) logoutStates.delete(q.RelayState);
        res.redirect(state ? state.returnTo : '/');
      });
    },
    (err, req, res, next) => { // eslint-disable-line no-unused-vars
      audit('slo_failed', { ip: req.ip, reason: err.message });
      log(`[sso] SAML logout message rejected: ${err.message}`);
      res.redirect('/?sso=logout_failed');
    }
  );

  app.post('/api/logout', (req, res, next) => {
    const who = req.user && req.user.email;
    req.logout((err) => {
      audit('logout', { ip: req.ip, user: who });
      if (err) return next(err);
      req.session.destroy(() => res.json({ ok: true }));
    });
  });

  app.locals.summary = {
    spOrigin: new URL(baseUrl).origin,
    protocol,
    entityId: oidc ? env.OIDC_CLIENT_ID : issuer,
    acsUrl: oidc ? oidc.callbackUrl : `${baseUrl}/saml/acs`,
    idpEntryPoint: oidc ? env.OIDC_ISSUER : env.SAML_ENTRY_POINT,
    mfaRule: oidc && oidc.mfaRule ? `${oidc.mfaRule.claim}: ${oidc.mfaRule.values.join('|')}` : '',
    allowedReturnOrigins: [...allowedOrigins],
    ticketLogin: Boolean(clientSecret),
    cookieSameSite: sameSite,
    idpMetadataFile: env.SAML_IDP_METADATA_FILE || '',
    authnBinding: env.SAML_AUTHN_BINDING || 'redirect',
    accessRules: accessRules.map((r) => `${r.prefix} -> ${r.groups.join('|')}`),
    sessionStore: sessionStore ? 'file' : 'memory',
    singleLogout: sloEnabled,
    loginAllowedGroups: allowedLoginGroups,
    nacConfigured: Boolean(env.NAC_PRESET || env.NAC_API_URL),
    validateInResponseTo: env.SAML_VALIDATE_IN_RESPONSE_TO || 'ifPresent',
    sessionTtlMin: sessionTtlMs / 60000,
    production: env.NODE_ENV === 'production',
    warnings: prod.warnings,
  };

  app.locals.close = () => sessionStore && sessionStore.close();
  return app;
}

module.exports = { createApp, requireGroup };
