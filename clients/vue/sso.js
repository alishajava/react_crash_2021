// Framework-free SSO client. Talks to the SSO server (SAML SP) with the session cookie.
//   const sso = createSso({ baseUrl: 'http://localhost:4000' });
export function createSso({ baseUrl, fetchImpl, location } = {}) {
  const base = String(baseUrl || '').replace(/\/+$/, '');
  const doFetch = fetchImpl || ((...a) => globalThis.fetch(...a));
  const loc = () => location || globalThis.window.location;

  /** @returns the logged-in user, or null when not logged in. Throws on network/server errors. */
  async function me() {
    const res = await doFetch(`${base}/api/me`, { credentials: 'include' });
    if (res.status === 401) return null;
    if (!res.ok) throw new Error(`SSO /api/me failed: HTTP ${res.status}`);
    return (await res.json()).user || null;
  }

  /** Full-page redirect to the IdP. The SSO server sends the user back to returnTo afterwards. */
  function login(returnTo) {
    const back = returnTo || loc().href;
    loc().assign(`${base}/saml/login?returnTo=${encodeURIComponent(back)}`);
  }

  /** Ends only this SSO session (the IdP session stays: the next login is silent). */
  async function logout() {
    await doFetch(`${base}/api/logout`, { method: 'POST', credentials: 'include' });
  }

  /** Single logout: full-page redirect that also ends the IdP session, then returns to returnTo. */
  function logoutEverywhere(returnTo) {
    const back = returnTo || loc().origin + loc().pathname;
    loc().assign(`${base}/saml/logout?returnTo=${encodeURIComponent(back)}`);
  }

  return { me, login, logout, logoutEverywhere };
}
