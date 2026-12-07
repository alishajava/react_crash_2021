const test = require('node:test');
const assert = require('node:assert');
const { createApp } = require('./app');
const { parseMfaRule, checkMfa } = require('./oidc');
const { makeOidcProvider } = require('./oidc-helper');
const { start } = require('./e2e-helper');

async function setup(claims = {}, extra = {}) {
  const idp = await makeOidcProvider({ claims });
  const s = await start({
    AUTH_PROTOCOL: 'oidc', OIDC_ISSUER: idp.issuer, OIDC_CLIENT_ID: idp.clientId, OIDC_CLIENT_SECRET: idp.clientSecret, ...extra,
  });
  const close = () => { s.close(); idp.close(); };
  // Drive the browser by hand: /saml/login -> IdP /authorize -> back to /oidc/callback
  async function login(path = '/saml/login?returnTo=%2Fhome', tweak = (u) => u) {
    const r1 = await s.req(path);
    assert.strictEqual(r1.status, 302, await r1.text());
    const authorize = await fetch(r1.headers.get('location'), { redirect: 'manual' });
    const back = new URL(tweak(authorize.headers.get('location')));
    return { r1, cb: await s.req(back.pathname + back.search), back };
  }
  return { idp, s, close, login };
}

test('OIDC login (code + PKCE + state + nonce): HR claims, groups, nothing secret exposed', async () => {
  const t = await setup({ employeeNumber: 'E9', department: '개발팀', title: '팀장', groups: ['Employees', 'Admins'] });
  try {
    const { r1, cb } = await t.login();
    assert.match(r1.headers.get('location'), /code_challenge_method=S256/);
    assert.match(r1.headers.get('location'), /nonce=/);
    assert.strictEqual(cb.status, 302);
    assert.strictEqual(cb.headers.get('location'), '/home');
    const me = await (await t.s.req('/api/me')).json();
    assert.deepStrictEqual(
      [me.user.email, me.user.name, me.user.employeeId, me.user.department, me.user.title, me.user.groups, me.user.oidc],
      ['kim@corp.example', '김영희', 'E9', '개발팀', '팀장', ['Employees', 'Admins'], undefined]
    );
    assert.ok(!JSON.stringify(me).includes('eyJ')); // no ID token in the response
    assert.strictEqual(t.s.server.listening, true);
    // SAML-only routes are not there
    assert.strictEqual((await t.s.req('/saml/metadata')).status, 404);
  } finally { t.close(); }
});

test('OIDC: wrong state, replayed callback and a callback without a login are rejected', async () => {
  const t = await setup();
  try {
    let { cb } = await t.login('/saml/login?returnTo=%2Fhome', (u) => u.replace(/state=[^&]+/, 'state=forged'));
    assert.match(cb.headers.get('location'), /sso=failed/);
    assert.strictEqual((await t.s.req('/api/me')).status, 401);
    const first = await t.login();
    assert.strictEqual(first.cb.headers.get('location'), '/home');
    const again = await t.s.req(first.back.pathname + first.back.search); // same code + state again
    assert.match(again.headers.get('location'), /sso=failed/);
    const fresh = await start({ AUTH_PROTOCOL: 'oidc', OIDC_ISSUER: t.idp.issuer, OIDC_CLIENT_ID: t.idp.clientId, OIDC_CLIENT_SECRET: t.idp.clientSecret });
    assert.match((await fresh.req('/oidc/callback?code=x&state=y')).headers.get('location'), /sso=failed/);
    fresh.close();
  } finally { t.close(); }
});

test('OIDC ticket mode works the same as SAML (JSP / Nexacro)', async () => {
  const t = await setup({}, { SSO_CLIENT_SECRET: 'x'.repeat(24), ALLOWED_RETURN_ORIGINS: 'http://localhost:8081' });
  try {
    const { cb } = await t.login('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8081/app'));
    const loc = new URL(cb.headers.get('location'));
    assert.strictEqual(loc.origin, 'http://localhost:8081');
    const v = await t.s.req('/api/sso/verify', { method: 'POST', headers: { authorization: 'Bearer ' + 'x'.repeat(24), 'content-type': 'application/json' }, body: JSON.stringify({ ticket: loc.searchParams.get('ticket') }) });
    const body = await v.json();
    assert.strictEqual(body.user.email, 'kim@corp.example');
    assert.strictEqual(body.user.oidc, undefined);
  } finally { t.close(); }
});

test('MFA rule: parse, check, and enforcement at login', async () => {
  assert.deepStrictEqual(parseMfaRule('amr:otp|mfa'), { claim: 'amr', values: ['otp', 'mfa'] });
  assert.strictEqual(parseMfaRule(''), null);
  assert.throws(() => parseMfaRule('amr'), /OIDC_REQUIRE_MFA/);
  assert.doesNotThrow(() => checkMfa({ claim: 'acr', values: ['2'] }, { acr: '2' }));
  assert.throws(() => checkMfa({ claim: 'amr', values: ['otp'] }, { amr: ['pwd'] }), /MFA required/);
  assert.throws(() => checkMfa({ claim: 'amr', values: ['otp'] }, {}), /MFA required/);

  const weak = await setup({ amr: ['pwd'] }, { OIDC_REQUIRE_MFA: 'amr:otp|mfa' });
  try {
    assert.match((await weak.login()).cb.headers.get('location'), /sso=failed/);
    assert.strictEqual((await weak.s.req('/api/me')).status, 401);
  } finally { weak.close(); }
  const strong = await setup({ amr: ['pwd', 'otp'] }, { OIDC_REQUIRE_MFA: 'amr:otp|mfa', OIDC_ACR_VALUES: 'mfa' });
  try {
    const { r1, cb } = await strong.login();
    assert.match(r1.headers.get('location'), /acr_values=mfa/);
    assert.strictEqual(cb.headers.get('location'), '/home');
    assert.strictEqual((await strong.s.req('/api/me')).status, 200);
  } finally { strong.close(); }
});

test('OIDC single logout: local session ends, IdP gets id_token_hint + state, user returns to returnTo', async () => {
  const t = await setup();
  try {
    await t.login();
    const r = await t.s.req('/saml/logout?returnTo=%2Fbye');
    assert.strictEqual(r.status, 302);
    const to = new URL(r.headers.get('location'));
    assert.strictEqual(to.origin + to.pathname, t.idp.issuer + '/logout');
    assert.ok(to.searchParams.get('id_token_hint').startsWith('eyJ'));
    assert.strictEqual(to.searchParams.get('post_logout_redirect_uri'), 'http://localhost:3000/oidc/logged-out');
    assert.strictEqual((await t.s.req('/api/me')).status, 401);
    const idpBack = await fetch(to, { redirect: 'manual' });
    const back = new URL(idpBack.headers.get('location'));
    const done = await t.s.req(back.pathname + back.search);
    assert.strictEqual(done.headers.get('location'), '/bye');
    const unknown = await t.s.req('/oidc/logged-out?state=nope');
    assert.strictEqual(unknown.headers.get('location'), '/');
  } finally { t.close(); }
});

test('OIDC config checks', () => {
  const base = { SESSION_SECRET: 's', APP_URL: 'http://localhost:3000' };
  assert.throws(() => createApp({ ...base, AUTH_PROTOCOL: 'oidc' }), /OIDC_ISSUER/);
  assert.throws(() => createApp({ ...base, AUTH_PROTOCOL: 'ldap' }), /AUTH_PROTOCOL/);
  const app = createApp({ ...base, AUTH_PROTOCOL: 'oidc', OIDC_ISSUER: 'http://x', OIDC_CLIENT_ID: 'c', OIDC_REQUIRE_MFA: 'amr:otp' });
  assert.strictEqual(app.locals.summary.protocol, 'oidc');
  assert.strictEqual(app.locals.summary.mfaRule, 'amr: otp');
  const prod = { ...base, NODE_ENV: 'production', AUTH_PROTOCOL: 'oidc', OIDC_CLIENT_ID: 'c', SESSION_SECRET: 'x'.repeat(40), APP_URL: 'https://sso.corp.com' };
  assert.throws(() => createApp({ ...prod, OIDC_ISSUER: 'http://idp.corp.com/realms/x' }), /https/);
  assert.throws(() => createApp({ ...prod, OIDC_ISSUER: 'https://localhost:8443/realms/x' }), /localhost/);
  assert.doesNotThrow(() => createApp({ ...prod, OIDC_ISSUER: 'https://idp.corp.com/realms/x', TRUST_PROXY: '1' }));
});
