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
  assert.deepStrictEqual(createApp({ ...prod, TRUST_PROXY: '1' }).locals.summary.warnings, []);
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
