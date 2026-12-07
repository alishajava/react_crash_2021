const test = require('node:test');
const assert = require('node:assert');
const { createApp } = require('./app');
const { idp, BASE, start } = require('./e2e-helper');

const ATTRS = { displayName: 'Kim', email: 'kim@corp.com' };
const baseEnv = { SAML_ENTRY_POINT: 'https://idp.example.com/sso', SAML_IDP_CERT: idp.certBody, SESSION_SECRET: 's', APP_URL: BASE };

test('security headers and no-store on /api', async () => {
  const s = await start();
  try {
    const r = await s.req('/api/me');
    assert.strictEqual(r.headers.get('cache-control'), 'no-store');
    assert.strictEqual(r.headers.get('x-content-type-options'), 'nosniff');
    assert.strictEqual(r.headers.get('x-frame-options'), 'DENY');
  } finally { s.close(); }
});

test('logout from a foreign Origin is refused (CSRF); allowed origin works', async () => {
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:5173' });
  try {
    await s.req('/saml/login');
    await s.acs(ATTRS);
    const bad = await s.req('/api/logout', { method: 'POST', headers: { origin: 'https://evil.com' } });
    assert.strictEqual(bad.status, 403);
    assert.strictEqual((await s.req('/api/me')).status, 200); // still logged in
    const ok = await s.req('/api/logout', { method: 'POST', headers: { origin: 'http://localhost:5173' } });
    assert.ok(ok.status < 300);
    assert.strictEqual((await s.req('/api/me')).status, 401);
  } finally { s.close(); }
});

test('rate limits: login and ticket verify return 429 with Retry-After', async () => {
  const s = await start({ RATE_LIMIT_LOGIN: '3', RATE_LIMIT_VERIFY: '2', SSO_CLIENT_SECRET: 'x'.repeat(24) });
  try {
    for (let i = 0; i < 3; i++) assert.strictEqual((await s.req('/saml/login')).status, 302);
    const r = await s.req('/saml/login');
    assert.strictEqual(r.status, 429);
    assert.ok(Number(r.headers.get('retry-after')) >= 1);
    const v = () => s.req('/api/sso/verify', { method: 'POST', headers: { authorization: 'Bearer wrong', 'content-type': 'application/json' }, body: '{"ticket":"a"}' });
    assert.strictEqual((await v()).status, 401);
    assert.strictEqual((await v()).status, 401);
    assert.strictEqual((await v()).status, 429);
  } finally { s.close(); }
});

test('an assertion cannot be replayed', async () => {
  const s = await start();
  try {
    await s.req('/saml/login');
    const body = new URLSearchParams({
      SAMLResponse: idp.signedResponse({ nameID: 'kim@corp.com', attrs: ATTRS, audience: `${BASE}/saml/metadata`, acsUrl: `${BASE}/saml/acs` }),
    });
    const post = (c) => c.req('/saml/acs', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body });
    assert.doesNotMatch((await post(s)).headers.get('location'), /sso=failed/);
    const again = await s.req('/saml/acs', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body });
    assert.match(again.headers.get('location'), /sso=failed/);
  } finally { s.close(); }
});

test('InResponseTo: a response answering an unknown request is rejected', async () => {
  const s = await start();
  try {
    await s.req('/saml/login');
    const r = await s.acs(ATTRS, { inResponseTo: '_never_sent' });
    assert.match(r.headers.get('location'), /sso=failed/);
    assert.strictEqual((await s.req('/api/me')).status, 401);
  } finally { s.close(); }
});

test('production refuses weak secrets and localhost IdP, warns about http', () => {
  const prod = { ...baseEnv, NODE_ENV: 'production', SESSION_SECRET: 'x'.repeat(40), APP_URL: 'https://sso.corp.com' };
  assert.throws(() => createApp({ ...prod, SESSION_SECRET: 'short' }), /SESSION_SECRET/);
  assert.throws(() => createApp({ ...prod, SSO_CLIENT_SECRET: 'dev-secret-change-me' }), /SSO_CLIENT_SECRET/);
  assert.throws(() => createApp({ ...prod, SAML_ENTRY_POINT: 'http://localhost:8080/sso' }), /localhost/);
  const app = createApp({ ...prod, APP_URL: 'http://sso.corp.com' });
  assert.ok(app.locals.summary.warnings.some((w) => /https/.test(w)));
  assert.ok(app.locals.summary.warnings.some((w) => /TRUST_PROXY/.test(w)));
  assert.deepStrictEqual(createApp({ ...prod, TRUST_PROXY: '1', LOGIN_ALLOWED_GROUPS: 'Employees', SESSION_DIR: require('node:os').tmpdir() + '/sso-test-sessions' }).locals.summary.warnings, []);
});

test('audit log records login without secrets', async () => {
  const lines = [];
  const server = createApp({ ...baseEnv, SSO_CLIENT_SECRET: 'topsecret-topsecret-topsecret' }, { log: (l) => lines.push(l) }).listen(0);
  await new Promise((r) => server.once('listening', r));
  try {
    await fetch(`http://127.0.0.1:${server.address().port}/api/sso/verify`, { method: 'POST', headers: { authorization: 'Bearer bad' } });
    assert.ok(lines.some((l) => /\[audit\].*event=verify_denied.*reason=bad_secret/.test(l)));
    assert.ok(!lines.join('\n').includes('topsecret'));
  } finally { server.close(); }
});

test('ACCESS_RULES: 401 anonymous, 403 wrong group, passes with group; whole-segment match', async () => {
  const s = await start({ ACCESS_RULES: '{"/api/admin":["admins"],"/api/report":["hr","admins"]}' });
  try {
    assert.strictEqual((await s.req('/api/admin/x')).status, 401);
    await s.req('/saml/login');
    await s.acs({ ...ATTRS, memberOf: ['employees'] });
    assert.strictEqual((await s.req('/api/admin/x')).status, 403);
    assert.strictEqual((await s.req('/api/administrator')).status, 404); // not covered by "/api/admin"
    assert.strictEqual((await s.req('/api/report')).status, 403);
    assert.strictEqual((await s.req('/api/me')).status, 200);
  } finally { s.close(); }
  const s2 = await start({ ACCESS_RULES: '{"/api/admin":["admins"]}' });
  try {
    await s2.req('/saml/login');
    await s2.acs({ ...ATTRS, memberOf: ['employees', 'admins'] });
    assert.strictEqual((await s2.req('/api/admin/x')).status, 404); // allowed through to the (absent) handler
  } finally { s2.close(); }
});

test('ACCESS_RULES: bad JSON / shape is rejected at startup', () => {
  assert.throws(() => createApp({ ...baseEnv, ACCESS_RULES: '{' }), /ACCESS_RULES/);
  assert.throws(() => createApp({ ...baseEnv, ACCESS_RULES: '{"api":["a"]}' }), /ACCESS_RULES/);
  assert.throws(() => createApp({ ...baseEnv, ACCESS_RULES: '{"/api/a":[]}' }), /ACCESS_RULES/);
});

test('single logout: ends our session, sends the browser to the IdP logout URL, never leaks SAML session data', async () => {
  const s = await start({ SAML_LOGOUT_URL: 'https://idp.example.com/slo' });
  try {
    await s.req('/saml/login');
    await s.acs(ATTRS);
    const me = await (await s.req('/api/me')).json();
    assert.strictEqual(me.user.saml, undefined);
    const r = await s.req('/saml/logout?returnTo=%2Fbye');
    assert.strictEqual(r.status, 302);
    const loc = new URL(r.headers.get('location'));
    assert.strictEqual(loc.origin + loc.pathname, 'https://idp.example.com/slo');
    assert.ok(loc.searchParams.get('SAMLRequest'));
    assert.ok(loc.searchParams.get('RelayState'));
    assert.strictEqual((await s.req('/api/me')).status, 401); // local session is gone already
  } finally { s.close(); }
});

test('single logout: bad returnTo refused; without IdP logout URL only the local session ends; /saml/slo guards', async () => {
  const s = await start();
  try {
    await s.req('/saml/login');
    await s.acs(ATTRS);
    assert.strictEqual((await s.req('/saml/logout?returnTo=https%3A%2F%2Fevil.com')).status, 400);
    assert.strictEqual((await s.req('/api/me')).status, 200); // refused logout did nothing
    const r = await s.req('/saml/logout');
    assert.strictEqual(r.headers.get('location'), '/');
    assert.strictEqual((await s.req('/api/me')).status, 401);
    assert.strictEqual((await s.req('/saml/slo?SAMLResponse=x')).status, 404); // SLO not enabled
  } finally { s.close(); }
  const s2 = await start({ SAML_LOGOUT_URL: 'https://idp.example.com/slo' });
  try {
    assert.strictEqual((await s2.req('/saml/slo')).status, 404); // empty
    const bad = await s2.req('/saml/slo?SAMLResponse=bogus');
    assert.strictEqual(bad.status, 302);
    assert.match(bad.headers.get('location'), /logout_failed/); // unsigned/garbage message rejected, no 500
  } finally { s2.close(); }
});

test('LOGIN_ALLOWED_GROUPS: employees may use SSO, others are refused with sso=denied (no session)', async () => {
  const s = await start({ LOGIN_ALLOWED_GROUPS: 'Employees' });
  try {
    await s.req('/saml/login?returnTo=%2Fhome');
    const no = await s.acs({ ...ATTRS, memberOf: ['Partners'] });
    assert.strictEqual(no.headers.get('location'), '/home?sso=denied');
    assert.strictEqual((await s.req('/api/me')).status, 401);
    const none = await s.acs({ ...ATTRS }); // no groups at all
    assert.match(none.headers.get('location'), /sso=denied/);
  } finally { s.close(); }
  const s2 = await start({ LOGIN_ALLOWED_GROUPS: 'Employees, Staff' });
  try {
    await s2.req('/saml/login?returnTo=%2Fhome');
    const ok = await s2.acs({ ...ATTRS, memberOf: ['Staff'] });
    assert.strictEqual(ok.headers.get('location'), '/home');
    assert.strictEqual((await s2.req('/api/me')).status, 200);
  } finally { s2.close(); }
});

test('production warns when SSO is not limited to the employee group (partners must not get SSO)', () => {
  const prod = { ...baseEnv, NODE_ENV: 'production', SESSION_SECRET: 'x'.repeat(40), APP_URL: 'https://sso.corp.com', TRUST_PROXY: '1' };
  assert.ok(createApp(prod).locals.summary.warnings.some((w) => /LOGIN_ALLOWED_GROUPS/.test(w)));
  assert.ok(!createApp({ ...prod, LOGIN_ALLOWED_GROUPS: 'Employees' }).locals.summary.warnings.some((w) => /LOGIN_ALLOWED_GROUPS/.test(w)));
});
