// End-to-end SSO flow against a fake IdP: login -> signed SAML response -> ACS -> session.
const test = require('node:test');
const assert = require('node:assert');

const { idp, BASE, start } = require('./e2e-helper');

const ATTRS = { displayName: 'Kim', email: 'kim@corp.com', employeeNumber: 'E1', department: 'Dev', title: 'Lead', memberOf: ['g1', 'g2'] };

test('login -> ACS keeps returnTo, creates session with HR attrs', async () => {
  const s = await start();
  try {
    assert.strictEqual((await s.req('/saml/login?next=/dashboard')).status, 302);
    const r = await s.acs(ATTRS);
    assert.strictEqual(r.status, 302);
    assert.strictEqual(r.headers.get('location'), '/dashboard');
    const me = await (await s.req('/api/me')).json();
    assert.deepStrictEqual(
      { e: me.user.email, n: me.user.name, id: me.user.employeeId, d: me.user.department, t: me.user.title, g: me.user.groups },
      { e: 'kim@corp.com', n: 'Kim', id: 'E1', d: 'Dev', t: 'Lead', g: ['g1', 'g2'] }
    );
  } finally { s.close(); }
});

test('unsigned / tampered response is rejected', async () => {
  const s = await start();
  try {
    await s.req('/saml/login');
    const r = await s.acs(ATTRS, { sign: false });
    assert.strictEqual(r.status, 302);
    assert.match(r.headers.get('location'), /sso=failed/);
    assert.strictEqual((await s.req('/api/me')).status, 401);
  } finally { s.close(); }
});

test('open-redirect attempts fall back to /', async () => {
  const s = await start();
  try {
    for (const bad of ['//evil.com', '/\\evil.com', 'https://evil.com/x', 'javascript:alert(1)']) {
      const s2 = await start();
      await s2.req('/saml/login?returnTo=' + encodeURIComponent(bad));
      const r = await s2.acs(ATTRS);
      assert.strictEqual(r.headers.get('location'), '/', bad);
      s2.close();
    }
  } finally { s.close(); }
});

test('absolute returnTo is honored only for allowed origins', async () => {
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080' });
  try {
    await s.req('/saml/login?returnTo=' + encodeURIComponent('http://localhost:8080/app/home?x=1'));
    const r = await s.acs(ATTRS);
    assert.strictEqual(r.headers.get('location'), 'http://localhost:8080/app/home?x=1');
    const s2 = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080' });
    await s2.req('/saml/login?returnTo=' + encodeURIComponent('http://evil.com/'));
    assert.strictEqual((await s2.acs(ATTRS)).headers.get('location'), '/');
    s2.close();
  } finally { s.close(); }
});

test('CORS: allowed origin gets credentials headers, others do not', async () => {
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080' });
  try {
    const ok = await s.req('/api/me', { headers: { origin: 'http://localhost:8080' } });
    assert.strictEqual(ok.headers.get('access-control-allow-origin'), 'http://localhost:8080');
    assert.strictEqual(ok.headers.get('access-control-allow-credentials'), 'true');
    const pre = await s.req('/api/logout', { method: 'OPTIONS', headers: { origin: 'http://localhost:8080', 'access-control-request-method': 'POST' } });
    assert.strictEqual(pre.status, 204);
    const bad = await s.req('/api/me', { headers: { origin: 'http://evil.com' } });
    assert.strictEqual(bad.headers.get('access-control-allow-origin'), null);
  } finally { s.close(); }
});

test('ticket mode: redirect with one-time ticket, verified server-to-server', async () => {
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080', SSO_CLIENT_SECRET: 'sekret' });
  const verify = (body, secret = 'sekret') =>
    s.req('/api/sso/verify', {
      method: 'POST',
      headers: { 'content-type': 'application/json', authorization: `Bearer ${secret}` },
      body: JSON.stringify(body),
    });
  try {
    await s.req('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8080/app/'));
    const loc = new URL((await s.acs(ATTRS)).headers.get('location'));
    assert.strictEqual(loc.origin + loc.pathname, 'http://localhost:8080/app/');
    const ticket = loc.searchParams.get('ticket');
    assert.ok(ticket && ticket.length >= 20);
    assert.strictEqual((await verify({ ticket }, 'wrong')).status, 401);
    const ok = await verify({ ticket, format: 'form' });
    assert.strictEqual(ok.status, 200);
    const p = new URLSearchParams(await ok.text());
    assert.deepStrictEqual(
      [p.get('id'), p.get('email'), p.get('name'), p.get('employeeId'), p.get('department'), p.get('groups')],
      ['kim@corp.com', 'kim@corp.com', 'Kim', 'E1', 'Dev', 'g1,g2']
    );
    assert.strictEqual((await verify({ ticket })).status, 400); // single use
  } finally { s.close(); }
});

test('ticket verify is disabled without SSO_CLIENT_SECRET, and mode=ticket falls back to cookie', async () => {
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080' });
  try {
    assert.strictEqual((await s.req('/api/sso/verify', { method: 'POST' })).status, 404);
    await s.req('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8080/app/'));
    assert.strictEqual((await s.acs(ATTRS)).headers.get('location'), 'http://localhost:8080/app/');
  } finally { s.close(); }
});
