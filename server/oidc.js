// OpenID Connect login (Authorization Code flow + PKCE) as an alternative to SAML (AUTH_PROTOCOL=oidc).
// The IdP shows the login screen and, if configured, the OTP prompt; this module only runs the protocol
// and (optionally) checks from the token that a second factor was really used.
const crypto = require('node:crypto');

const DEFAULT_CLAIMS = { employeeId: 'employeeNumber', department: 'department', title: 'title', manager: 'manager', groups: 'groups' };

// "amr:otp|mfa"  -> the token claim "amr" must contain one of otp, mfa.   "acr:2" -> claim "acr" must equal 2.
function parseMfaRule(text) {
  if (!text) return null;
  const i = text.indexOf(':');
  const claim = i > 0 ? text.slice(0, i).trim() : '';
  const values = i > 0 ? text.slice(i + 1).split('|').map((v) => v.trim()).filter(Boolean) : [];
  if (!claim || !values.length) throw new Error('OIDC_REQUIRE_MFA must look like amr:otp|mfa  or  acr:2');
  return { claim, values };
}

function checkMfa(rule, claims) {
  if (!rule) return;
  const have = [].concat(claims[rule.claim] === undefined ? [] : claims[rule.claim]).map(String);
  if (!have.some((v) => rule.values.includes(v))) {
    throw new Error(`MFA required: token claim "${rule.claim}" is ${JSON.stringify(claims[rule.claim])}, expected one of ${rule.values.join(', ')}`);
  }
}

function createOidc(env, baseUrl) {
  const issuer = env.OIDC_ISSUER;
  const clientId = env.OIDC_CLIENT_ID;
  const secret = env.OIDC_CLIENT_SECRET || '';
  const callbackUrl = `${baseUrl}/oidc/callback`;
  const loggedOutUrl = `${baseUrl}/oidc/logged-out`;
  const mfaRule = parseMfaRule(env.OIDC_REQUIRE_MFA);
  const allowHttp = env.NODE_ENV !== 'production' && issuer.startsWith('http://');
  const claimMap = { ...DEFAULT_CLAIMS };
  if (env.OIDC_ATTR_MAP) {
    try { Object.assign(claimMap, JSON.parse(env.OIDC_ATTR_MAP)); } catch { throw new Error('OIDC_ATTR_MAP must be valid JSON'); }
  }

  let lib; let configPromise;
  const load = () => {
    if (!configPromise) {
      configPromise = (async () => {
        lib = await import('openid-client');
        const auth = secret ? lib.ClientSecretPost(secret) : lib.None();
        return lib.discovery(new URL(issuer), clientId, undefined, auth, allowHttp ? { execute: [lib.allowInsecureRequests] } : undefined);
      })();
      configPromise.catch(() => { configPromise = null; }); // retry on the next login if the IdP was down
    }
    return configPromise;
  };

  return {
    callbackUrl, loggedOutUrl, claimMap, mfaRule,

    /** Where to send the browser. Remembers state / nonce / PKCE verifier in the session. */
    async authUrl(req) {
      const config = await load();
      const verifier = lib.randomPKCECodeVerifier();
      const state = lib.randomState();
      const nonce = lib.randomNonce();
      req.session.oidc = { verifier, state, nonce };
      const params = {
        redirect_uri: callbackUrl,
        scope: env.OIDC_SCOPE || 'openid email profile',
        code_challenge: await lib.calculatePKCECodeChallenge(verifier),
        code_challenge_method: 'S256',
        state,
        nonce,
      };
      if (env.OIDC_ACR_VALUES) params.acr_values = env.OIDC_ACR_VALUES;
      if (env.OIDC_PROMPT) params.prompt = env.OIDC_PROMPT;
      return lib.buildAuthorizationUrl(config, params).href;
    },

    /** Handles the redirect back from the IdP. Returns { claims, idToken }. Throws when anything does not verify. */
    async finish(req) {
      const saved = req.session && req.session.oidc;
      if (!saved) throw new Error('no login in progress (session expired or callback opened twice)');
      delete req.session.oidc; // one use
      const config = await load();
      const current = new URL(callbackUrl);
      current.search = new URL(req.originalUrl, 'http://x').search; // behind a proxy req.protocol/host may differ
      const tokens = await lib.authorizationCodeGrant(config, current, {
        pkceCodeVerifier: saved.verifier,
        expectedState: saved.state,
        expectedNonce: saved.nonce,
        idTokenExpected: true,
      });
      let claims = { ...tokens.claims() };
      if (env.OIDC_USERINFO === 'true') {
        const info = await lib.fetchUserInfo(config, tokens.access_token, claims.sub);
        claims = { ...info, ...claims };
      }
      checkMfa(mfaRule, claims);
      return { claims, idToken: tokens.id_token };
    },

    /** IdP logout URL (RP-initiated logout), or null when the IdP offers none. */
    async endSessionUrl({ idToken, state }) {
      const config = await load();
      if (!config.serverMetadata().end_session_endpoint) return null;
      const params = { post_logout_redirect_uri: loggedOutUrl, state };
      if (idToken) params.id_token_hint = idToken;
      else params.client_id = clientId;
      return lib.buildEndSessionUrl(config, params).href;
    },

    randomState: () => crypto.randomBytes(16).toString('base64url'),
  };
}

module.exports = { createOidc, parseMfaRule, checkMfa, DEFAULT_CLAIMS };
