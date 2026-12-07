// A tiny OIDC identity provider for tests (auto-approves the login). Checks PKCE and client secret like a real one.
const http = require('node:http');
const crypto = require('node:crypto');

async function makeOidcProvider({ clientId = 'sso-server', clientSecret = 'test-client-secret-1234', claims = {} } = {}) {
  const jose = await import('jose');
  const { publicKey, privateKey } = await jose.generateKeyPair('RS256');
  const jwk = { ...(await jose.exportJWK(publicKey)), kid: 'k1', alg: 'RS256', use: 'sig' };
  const codes = new Map();
  const state = { claims, seen: [], issuer: '' };

  const server = http.createServer(async (req, res) => {
    const url = new URL(req.url, state.issuer || 'http://x');
    const json = (code, body) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(body)); };
    if (url.pathname === '/.well-known/openid-configuration') {
      return json(200, {
        issuer: state.issuer,
        authorization_endpoint: `${state.issuer}/authorize`,
        token_endpoint: `${state.issuer}/token`,
        jwks_uri: `${state.issuer}/jwks`,
        end_session_endpoint: `${state.issuer}/logout`,
        response_types_supported: ['code'],
        subject_types_supported: ['public'],
        id_token_signing_alg_values_supported: ['RS256'],
        token_endpoint_auth_methods_supported: ['client_secret_post'],
        code_challenge_methods_supported: ['S256'],
      });
    }
    if (url.pathname === '/jwks') return json(200, { keys: [jwk] });
    if (url.pathname === '/authorize') {
      const q = url.searchParams;
      state.seen.push(Object.fromEntries(q));
      if (q.get('client_id') !== clientId || q.get('response_type') !== 'code' || q.get('code_challenge_method') !== 'S256' || !q.get('code_challenge')) {
        return json(400, { error: 'invalid_request' });
      }
      const code = crypto.randomBytes(12).toString('hex');
      codes.set(code, { challenge: q.get('code_challenge'), nonce: q.get('nonce'), redirect: q.get('redirect_uri') });
      const back = new URL(q.get('redirect_uri'));
      back.searchParams.set('code', code);
      back.searchParams.set('state', q.get('state'));
      back.searchParams.set('iss', state.issuer);
      res.writeHead(302, { location: back.toString() });
      return res.end();
    }
    if (url.pathname === '/token' && req.method === 'POST') {
      let body = '';
      for await (const c of req) body += c;
      const f = new URLSearchParams(body);
      const rec = codes.get(f.get('code'));
      codes.delete(f.get('code')); // single use
      const challenge = rec && crypto.createHash('sha256').update(f.get('code_verifier') || '').digest('base64url');
      if (!rec || f.get('client_secret') !== clientSecret || f.get('client_id') !== clientId || challenge !== rec.challenge || f.get('redirect_uri') !== rec.redirect) {
        return json(400, { error: 'invalid_grant' });
      }
      const now = Math.floor(Date.now() / 1000);
      const idToken = await new jose.SignJWT({ nonce: rec.nonce, email: 'kim@corp.example', name: '김영희', ...state.claims })
        .setProtectedHeader({ alg: 'RS256', kid: 'k1' })
        .setIssuer(state.issuer).setAudience(clientId).setSubject('user-1').setIssuedAt(now).setExpirationTime(now + 300)
        .sign(privateKey);
      return json(200, { access_token: 'at-' + crypto.randomBytes(6).toString('hex'), token_type: 'Bearer', expires_in: 300, id_token: idToken });
    }
    if (url.pathname === '/logout') {
      state.seen.push({ logout: Object.fromEntries(url.searchParams) });
      const back = new URL(url.searchParams.get('post_logout_redirect_uri'));
      if (url.searchParams.get('state')) back.searchParams.set('state', url.searchParams.get('state'));
      res.writeHead(302, { location: back.toString() });
      return res.end();
    }
    json(404, { error: 'not_found' });
  });
  await new Promise((r) => server.listen(0, '127.0.0.1', r));
  state.issuer = `http://127.0.0.1:${server.address().port}`;
  return { issuer: state.issuer, clientId, clientSecret, state, close: () => server.close() };
}

module.exports = { makeOidcProvider };
