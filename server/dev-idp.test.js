// Dev IdP -> real SP: pick a user, follow the auto-posted SAML response, expect a session with HR attributes.
const test = require('node:test');
const assert = require('node:assert');
const selfsigned = require('selfsigned');
const { createSigner } = require('./dev-idp/signer');
const { createDevIdpServer } = require('./dev-idp/server');
const { start, BASE } = require('./e2e-helper');
const users = require('./dev-idp/users.json');

test('dev IdP login page -> signed response -> SP session', async () => {
  const p = selfsigned.generate([{ name: 'commonName', value: 'dev-idp' }], { days: 2, keySize: 2048, algorithm: 'sha256' });
  const signer = createSigner({ privateKey: p.private, publicCert: p.cert });
  const idp = createDevIdpServer({ signer, users, acsUrl: `${BASE}/saml/acs`, audience: `${BASE}/saml/metadata` }).listen(0, '127.0.0.1');
  await new Promise((r) => idp.once('listening', r));
  const idpUrl = `http://127.0.0.1:${idp.address().port}`;
  const sp = await start({ SAML_ENTRY_POINT: `${idpUrl}/sso`, SAML_IDP_CERT: signer.certBody });
  try {
    const login = await sp.req('/saml/login');
    assert.ok(login.headers.get('location').startsWith(`${idpUrl}/sso?SAMLRequest=`));
    const pick = await (await fetch(login.headers.get('location'))).text();
    assert.match(pick, /홍길동/);

    const posted = await (await fetch(`${idpUrl}/login`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: 'user=0' })).text();
    assert.ok(posted.includes(`action="${BASE}/saml/acs"`));
    const saml = posted.match(/name="SAMLResponse" value="([^"]+)"/)[1];

    const acs = await sp.req('/saml/acs', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ SAMLResponse: saml }) });
    assert.strictEqual(acs.status, 302);
    const me = (await (await sp.req('/api/me')).json()).user;
    assert.deepStrictEqual(
      [me.email, me.name, me.employeeId, me.department, me.title, me.manager, me.groups],
      ['hong@corp.example', '홍길동', 'E1001', '개발팀', '팀장', 'kim@corp.example', ['Employees', 'Admins']]
    );
    // user without attributes still logs in
    const guest = await (await fetch(`${idpUrl}/login`, { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: 'user=2' })).text();
    const sp2 = await start({ SAML_ENTRY_POINT: `${idpUrl}/sso`, SAML_IDP_CERT: signer.certBody });
    await sp2.req('/saml/login');
    await sp2.req('/saml/acs', { method: 'POST', headers: { 'content-type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams({ SAMLResponse: guest.match(/name="SAMLResponse" value="([^"]+)"/)[1] }) });
    assert.strictEqual((await (await sp2.req('/api/me')).json()).user.email, 'guest@partner.example');
    sp2.close();
    assert.strictEqual((await fetch(`${idpUrl}/login`, { method: 'POST', body: 'user=99' })).status, 400);
  } finally {
    sp.close();
    idp.close();
  }
});
