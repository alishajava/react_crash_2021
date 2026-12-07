// Pre-flight check of an OIDC provider (e.g. the Keycloak run by the vendor). Read-only: only GET requests.
// Usage:  node oidc-check.js https://idp.example/realms/corp [--claims employeeNumber,groups]
const EXPECT_CLAIMS_DEFAULT = ['employeeNumber', 'department', 'groups'];

async function getJson(url, timeoutMs) {
  const res = await fetch(url, { signal: AbortSignal.timeout(timeoutMs), redirect: 'manual' });
  let body = null;
  try { body = await res.json(); } catch { /* not json */ }
  return { res, body };
}

// returns [{ level: 'ok'|'warn'|'fail'|'info', name, detail }]
async function checkOidc(issuerIn, { expectClaims = EXPECT_CLAIMS_DEFAULT, timeoutMs = 8000 } = {}) {
  const out = [];
  const add = (level, name, detail = '') => out.push({ level, name, detail });
  const issuer = String(issuerIn || '').replace(/\/+$/, '');
  if (!/^https?:\/\//.test(issuer)) {
    add('fail', 'Issuer URL', 'must start with https:// (got: ' + (issuerIn || 'empty') + ')');
    return out;
  }
  if (issuer.startsWith('https://')) add('ok', 'HTTPS');
  else add('warn', 'HTTPS', 'http issuer: fine for a lab, NOT allowed in production');

  let doc;
  try {
    const { res, body } = await getJson(issuer + '/.well-known/openid-configuration', timeoutMs);
    const skew = res.headers.get('date') ? Math.round((Date.now() - new Date(res.headers.get('date')).getTime()) / 1000) : null;
    if (res.status !== 200 || !body) {
      add('fail', 'Discovery document', `GET /.well-known/openid-configuration -> HTTP ${res.status}${body ? '' : ' (not JSON)'}`);
      return out;
    }
    doc = body;
    add('ok', 'Discovery document');
    if (skew !== null) {
      const a = Math.abs(skew);
      if (a > 300) add('fail', 'Clock difference', `${skew}s between this server and the IdP: tokens will be rejected. Fix NTP.`);
      else if (a > 60) add('warn', 'Clock difference', `${skew}s between this server and the IdP`);
      else add('ok', 'Clock difference', `${skew}s`);
    }
  } catch (e) {
    const cause = e.cause && (e.cause.code || e.cause.message) ? ` (${e.cause.code || e.cause.message})` : '';
    const hint = /CERT|SELF_SIGNED|UNABLE_TO_VERIFY/i.test(cause) ? ' - TLS certificate is not trusted: set NODE_EXTRA_CA_CERTS to the corporate CA file' : '';
    add('fail', 'Discovery document', `cannot reach ${issuer}: ${e.message}${cause}${hint}`);
    return out;
  }

  if (doc.issuer === issuer) add('ok', 'issuer value matches');
  else add('fail', 'issuer value matches', `configured ${issuer} but the IdP says ${doc.issuer} (tokens will be rejected; use the IdP's value)`);

  for (const k of ['authorization_endpoint', 'token_endpoint', 'jwks_uri']) {
    if (doc[k]) add('ok', k, doc[k]); else add('fail', k, 'missing');
  }
  const list = (k) => (Array.isArray(doc[k]) ? doc[k] : null);
  const rt = list('response_types_supported');
  if (!rt || rt.includes('code')) add('ok', 'Authorization Code flow'); else add('fail', 'Authorization Code flow', 'response_types_supported has no "code"');
  const pk = list('code_challenge_methods_supported');
  if (pk && pk.includes('S256')) add('ok', 'PKCE S256');
  else add('warn', 'PKCE S256', pk ? 'S256 not listed' : 'not advertised (Keycloak may still accept it; ask the vendor, test a real login)');
  const am = list('token_endpoint_auth_methods_supported');
  if (!am || am.includes('client_secret_post')) add('ok', 'client_secret_post');
  else add('fail', 'client_secret_post', 'IdP only offers ' + am.join(', ') + ' (this server sends the secret in the POST body)');
  const alg = list('id_token_signing_alg_values_supported');
  if (!alg || alg.includes('RS256')) add('ok', 'ID token signature RS256'); else add('warn', 'ID token signature', 'RS256 not listed: ' + alg.join(', '));

  try {
    const { res, body } = await getJson(doc.jwks_uri, timeoutMs);
    const keys = body && Array.isArray(body.keys) ? body.keys.filter((k) => !k.use || k.use === 'sig') : [];
    if (res.status === 200 && keys.length) add('ok', 'Signing keys (JWKS)', keys.length + ' key(s)');
    else add('fail', 'Signing keys (JWKS)', `HTTP ${res.status}, no usable key`);
  } catch (e) {
    add('fail', 'Signing keys (JWKS)', e.message);
  }

  if (doc.end_session_endpoint) add('ok', 'Logout (end_session_endpoint)');
  else add('warn', 'Logout (end_session_endpoint)', 'missing: integrated logout will not reach the IdP');
  if (doc.backchannel_logout_supported) add('ok', 'Back-channel logout', 'supported by the IdP');
  else add('info', 'Back-channel logout', 'not advertised: other apps stay logged in until their own session ends');

  const cs = list('claims_supported');
  if (cs) {
    const miss = expectClaims.filter((c) => !cs.includes(c));
    if (miss.length) add('info', 'Claims listed by the IdP', 'not listed: ' + miss.join(', ') + ' (many IdPs do not list custom claims: confirm with a real token)');
    else add('ok', 'Claims listed by the IdP', expectClaims.join(', '));
  } else {
    add('info', 'Claims', 'the IdP does not list claims: confirm employee number / groups with a real token');
  }
  return out;
}

const MARK = { ok: '[ OK ]', warn: '[WARN]', fail: '[FAIL]', info: '[INFO]' };
function format(results) {
  return results.map((r) => `${MARK[r.level]} ${r.name}${r.detail ? ' - ' + r.detail : ''}`).join('\n');
}

module.exports = { checkOidc, format };

if (require.main === module) {
  const args = process.argv.slice(2);
  const issuer = args.find((a) => !a.startsWith('--')) || process.env.OIDC_ISSUER;
  const ci = args.indexOf('--claims');
  const expectClaims = ci >= 0 && args[ci + 1] ? args[ci + 1].split(',') : undefined;
  if (!issuer) {
    console.error('usage: node oidc-check.js <issuer-url> [--claims a,b,c]   (or set OIDC_ISSUER)');
    process.exit(2);
  }
  checkOidc(issuer, { expectClaims }).then((r) => {
    console.log(format(r));
    const fails = r.filter((x) => x.level === 'fail').length;
    console.log(fails ? `\n${fails} problem(s) found.` : '\nNo blocking problem found. (This does not replace one real login test.)');
    process.exit(fails ? 1 : 0);
  });
}
