const crypto = require('crypto');
const express = require('express');
const session = require('express-session');
const passport = require('passport');
const { Strategy: SamlStrategy } = require('@node-saml/passport-saml');
const { createHrResolver } = require('./hr');

const USER_FIELDS = ['id', 'email', 'name', 'employeeId', 'department', 'title', 'manager', 'hrSource'];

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

function createApp(env = process.env) {
  const required = ['SAML_ENTRY_POINT', 'SAML_IDP_CERT', 'SESSION_SECRET'];
  const missing = required.filter((k) => !env[k]);
  if (missing.length) throw new Error(`Missing env: ${missing.join(', ')}`);

  const baseUrl = env.APP_URL || 'http://localhost:3000'; // browser-facing origin (CRA proxies /api, /saml)
  const resolveHr = createHrResolver(env);
  const issuer = env.SAML_ISSUER || `${baseUrl}/saml/metadata`;

  // Other apps (Vue, JSP, Nexacro, ...) allowed to receive users back / call /api from the browser.
  const allowedOrigins = new Set(
    (env.ALLOWED_RETURN_ORIGINS || '').split(',').map((s) => s.trim()).filter(Boolean).map((o) => new URL(o).origin)
  );
  allowedOrigins.add(new URL(baseUrl).origin); // the SP's own origin is always allowed
  const clientSecret = env.SSO_CLIENT_SECRET || ''; // enables server-to-server ticket verification
  const ticketTtl = Number(env.TICKET_TTL_MS || 60000);
  const tickets = new Map(); // one-time login tickets: ticket -> { user, exp }

  const sameSite = (env.COOKIE_SAMESITE || 'lax').toLowerCase();

  passport.use(
    new SamlStrategy(
      {
        callbackUrl: `${baseUrl}/saml/acs`,
        entryPoint: env.SAML_ENTRY_POINT,
        issuer,
        idpCert: env.SAML_IDP_CERT,
        wantAssertionsSigned: true,
        wantAuthnResponseSigned: false,
        identifierFormat: null,
      },
      (profile, done) => {
        const email = profile.email || profile.nameID;
        resolveHr(profile)
          .then((hr) =>
            done(null, {
              id: profile.nameID,
              email,
              name: profile.displayName || profile.cn || profile.email || profile.nameID,
              ...hr,
            })
          )
          .catch(done);
      },
      (profile, done) => done(null, profile) // logout verify
    )
  );
  passport.serializeUser((u, done) => done(null, u));
  passport.deserializeUser((u, done) => done(null, u));

  const app = express();
  if (env.TRUST_PROXY) app.set('trust proxy', Number(env.TRUST_PROXY) || env.TRUST_PROXY);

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

  app.use(
    session({
      secret: env.SESSION_SECRET,
      resave: false,
      saveUninitialized: false,
      cookie: {
        httpOnly: true,
        sameSite,
        secure: env.NODE_ENV === 'production' || sameSite === 'none',
      },
    })
  );
  app.use(express.urlencoded({ extended: false }));
  app.use(express.json());
  app.use(passport.initialize());
  app.use(passport.session());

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
    tickets.set(ticket, { user, exp: now + ticketTtl });
    return ticket;
  }

  const refuse = (res, lines) => res.status(400).type('text/plain').send(lines.join('\n') + '\n');

  app.get('/saml/login', (req, res, next) => {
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
    passport.authenticate('saml')(req, res, next);
  });

  app.post('/saml/acs', (req, res, next) => {
    const { returnTo = '/', ticketMode = false } = req.session || {};
    passport.authenticate('saml', { keepSessionInfo: true }, (err, user) => {
      if (err || !user) {
        if (err) console.warn(`[sso] SAML response rejected: ${err.message}`);
        return res.redirect(addParam(returnTo, 'sso', 'failed'));
      }
      req.logIn(user, { keepSessionInfo: true }, (loginErr) => {
        if (loginErr) return next(loginErr);
        delete req.session.returnTo;
        delete req.session.ticketMode;
        if (ticketMode) return res.redirect(addParam(returnTo, 'ticket', issueTicket(user)));
        res.redirect(returnTo);
      });
    })(req, res, next);
  });

  app.get('/saml/metadata', (req, res) => {
    const strategy = passport._strategy('saml');
    res.type('application/xml').send(strategy.generateServiceProviderMetadata(null, null));
  });

  app.get('/api/me', (req, res) => {
    if (!req.isAuthenticated()) return res.status(401).json({ authenticated: false });
    res.json({ authenticated: true, user: req.user });
  });

  // Server-to-server: exchange a one-time ticket for the user. Needs SSO_CLIENT_SECRET.
  app.post('/api/sso/verify', (req, res) => {
    if (!clientSecret) return res.status(404).json({ error: 'disabled' });
    const given = Buffer.from((req.headers.authorization || '').replace(/^Bearer /, ''));
    const expected = Buffer.from(clientSecret);
    if (given.length !== expected.length || !crypto.timingSafeEqual(given, expected)) {
      return res.status(401).json({ error: 'unauthorized' });
    }
    const body = req.body || {};
    const rec = tickets.get(body.ticket);
    tickets.delete(body.ticket); // single use
    if (!rec || rec.exp < Date.now()) return res.status(400).json({ error: 'invalid_ticket' });
    if (body.format === 'form') return res.type('application/x-www-form-urlencoded').send(toForm(rec.user));
    res.json({ authenticated: true, user: rec.user });
  });

  app.post('/api/logout', (req, res, next) => {
    req.logout((err) => {
      if (err) return next(err);
      req.session.destroy(() => res.json({ ok: true }));
    });
  });

  app.locals.summary = {
    spOrigin: new URL(baseUrl).origin,
    entityId: issuer,
    acsUrl: `${baseUrl}/saml/acs`,
    idpEntryPoint: env.SAML_ENTRY_POINT,
    allowedReturnOrigins: [...allowedOrigins],
    ticketLogin: Boolean(clientSecret),
    cookieSameSite: sameSite,
    nacConfigured: Boolean(env.NAC_PRESET || env.NAC_API_URL),
  };

  return app;
}

module.exports = { createApp };
