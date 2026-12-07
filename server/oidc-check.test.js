const { test } = require('node:test');
const assert = require('node:assert');
const http = require('node:http');
const { makeOidcProvider } = require('./oidc-helper');
const { checkOidc, format } = require('./oidc-check');

const lv = (r, name) => (r.find((x) => x.name === name) || {}).level;

test('healthy provider passes without blocking problems', async () => {
  const idp = await makeOidcProvider();
  try {
    const r = await checkOidc(idp.issuer);
    assert.equal(r.filter((x) => x.level === 'fail').length, 0, format(r));
    assert.equal(lv(r, 'PKCE S256'), 'ok');
    assert.equal(lv(r, 'Signing keys (JWKS)'), 'ok');
    assert.equal(lv(r, 'HTTPS'), 'warn'); // test provider is http
  } finally { idp.close(); }
});

test('reports a wrong issuer, an unusable auth method, missing keys and a big clock difference', async () => {
  const srv = http.createServer((req, res) => {
    if (req.url.endsWith('/openid-configuration')) {
      const base = `http://127.0.0.1:${srv.address().port}`;
      res.writeHead(200, { 'content-type': 'application/json', date: new Date(Date.now() - 900000).toUTCString() });
      return res.end(JSON.stringify({
        issuer: base + '/other', authorization_endpoint: base + '/a', token_endpoint: base + '/t', jwks_uri: base + '/jwks',
        response_types_supported: ['code'], token_endpoint_auth_methods_supported: ['private_key_jwt'],
      }));
    }
    res.writeHead(200, { 'content-type': 'application/json' }); res.end('{"keys":[]}');
  });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  try {
    const r = await checkOidc(`http://127.0.0.1:${srv.address().port}`);
    assert.equal(lv(r, 'issuer value matches'), 'fail');
    assert.equal(lv(r, 'client_secret_post'), 'fail');
    assert.equal(lv(r, 'Signing keys (JWKS)'), 'fail');
    assert.equal(lv(r, 'Clock difference'), 'fail');
    assert.equal(lv(r, 'Logout (end_session_endpoint)'), 'warn');
  } finally { srv.close(); }
});

test('unreachable host and bad input fail clearly', async () => {
  const r1 = await checkOidc('http://127.0.0.1:9', { timeoutMs: 2000 });
  assert.equal(lv(r1, 'Discovery document'), 'fail');
  const r2 = await checkOidc('idp.example/realms/x');
  assert.equal(lv(r2, 'Issuer URL'), 'fail');
});
