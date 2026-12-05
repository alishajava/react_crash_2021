// Shared test harness: app + fake IdP + a tiny cookie-keeping HTTP client.
const { createApp } = require('./app');
const { makeIdp } = require('./idp-helper');

const idp = makeIdp();
const BASE = 'http://localhost:3000';
const baseEnv = {
  SAML_ENTRY_POINT: 'https://idp.example.com/sso',
  SAML_IDP_CERT: idp.certBody,
  SESSION_SECRET: 's',
  APP_URL: BASE,
};

async function start(extra = {}) {
  const server = createApp({ ...baseEnv, ...extra }).listen(0);
  await new Promise((r) => server.once('listening', r));
  const url = `http://127.0.0.1:${server.address().port}`;
  const jar = {};
  async function req(path, opts = {}) {
    const headers = { ...(opts.headers || {}) };
    const cookie = Object.entries(jar).map(([k, v]) => `${k}=${v}`).join('; ');
    if (cookie) headers.cookie = cookie;
    const res = await fetch(url + path, { ...opts, headers, redirect: 'manual' });
    for (const c of res.headers.getSetCookie()) {
      const [kv] = c.split(';');
      const i = kv.indexOf('=');
      jar[kv.slice(0, i)] = kv.slice(i + 1);
    }
    return res;
  }
  const acs = (attrs, returnToSaml = {}) =>
    req('/saml/acs', {
      method: 'POST',
      headers: { 'content-type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({
        SAMLResponse: idp.signedResponse({
          nameID: 'kim@corp.com',
          attrs,
          audience: `${BASE}/saml/metadata`,
          acsUrl: `${BASE}/saml/acs`,
          ...returnToSaml,
        }),
      }),
    });
  return { server, req, acs, close: () => server.close() };
}

module.exports = { idp, BASE, start };
