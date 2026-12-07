import test from 'node:test';
import assert from 'node:assert';
import { createSso } from './sso.js';
import { createAuth } from './useAuth.js';

const json = (status, body) => ({ status, ok: status < 400, json: async () => body });

test('me(): user / null on 401 / throws on 500', async () => {
  const calls = [];
  const f = async (url, opts) => { calls.push([url, opts]); return json(200, { authenticated: true, user: { email: 'a@x.com' } }); };
  const sso = createSso({ baseUrl: 'http://sso.test/', fetchImpl: f });
  assert.deepStrictEqual(await sso.me(), { email: 'a@x.com' });
  assert.strictEqual(calls[0][0], 'http://sso.test/api/me');
  assert.strictEqual(calls[0][1].credentials, 'include');
  assert.strictEqual(await createSso({ baseUrl: 'http://s', fetchImpl: async () => json(401, {}) }).me(), null);
  await assert.rejects(createSso({ baseUrl: 'http://s', fetchImpl: async () => json(500, {}) }).me(), /HTTP 500/);
});

test('login() redirects to the SSO server with an encoded returnTo', () => {
  let target;
  const loc = { href: 'http://localhost:5173/#/admin?x=1', assign: (u) => { target = u; } };
  createSso({ baseUrl: 'http://localhost:4000', location: loc }).login();
  assert.strictEqual(target, 'http://localhost:4000/saml/login?returnTo=' + encodeURIComponent('http://localhost:5173/#/admin?x=1'));
});

test('logout() POSTs with credentials', async () => {
  let seen;
  await createSso({ baseUrl: 'http://s', fetchImpl: async (u, o) => { seen = [u, o]; return json(200, {}); } }).logout();
  assert.deepStrictEqual([seen[0], seen[1].method, seen[1].credentials], ['http://s/api/logout', 'POST', 'include']);
});

test('logoutEverywhere() navigates to the SSO server single-logout URL', () => {
  let to;
  const sso = createSso({ baseUrl: 'http://s/', location: { origin: 'http://app', pathname: '/x', href: 'http://app/x?y', assign: (u) => { to = u; } } });
  sso.logoutEverywhere();
  assert.strictEqual(to, 'http://s/saml/logout?returnTo=' + encodeURIComponent('http://app/x'));
  sso.logoutEverywhere('http://app/bye');
  assert.strictEqual(to, 'http://s/saml/logout?returnTo=' + encodeURIComponent('http://app/bye'));
});

test('createAuth (Vue 3 reactive state): loading -> user, groups, logout, errors', async () => {
  let user = { email: 'a@x.com', groups: ['Admins'] };
  const sso = { me: async () => user, logout: async () => {}, login() {} };
  const auth = createAuth(sso);
  assert.strictEqual(auth.state.loading, true);
  await Promise.all([auth.refresh(), auth.refresh()]); // deduplicated
  assert.strictEqual(auth.state.loading, false);
  assert.strictEqual(auth.state.user.email, 'a@x.com');
  assert.ok(auth.hasGroup('Admins') && !auth.hasGroup('Other'));
  await auth.logout();
  assert.strictEqual(auth.state.user, null);

  const broken = createAuth({ me: async () => { throw new Error('down'); }, logout() {}, login() {} });
  await broken.refresh();
  assert.strictEqual(broken.state.user, null);
  assert.match(broken.state.error.message, /down/);
});

test('router guard: public passes, anonymous -> login redirect, group check -> forbidden', async () => {
  const { installAuthGuard } = await import('./router-guard.js');
  globalThis.window = { location: { href: 'http://localhost:5173/' } };
  let guard;
  const router = { beforeEach: (fn) => { guard = fn; }, resolve: (to) => ({ href: '/#' + to.fullPath }) };
  let loggedInTo = null;
  const state = { loading: false, user: null };
  const auth = { state, refresh: async () => {}, login: (u) => { loggedInTo = u; }, hasGroup: (g) => (state.user.groups || []).includes(g) };
  installAuthGuard(router, auth);

  assert.strictEqual(await guard({ meta: {}, fullPath: '/' }), true);
  assert.strictEqual(await guard({ meta: { requiresAuth: true }, fullPath: '/admin?x=1' }), false);
  assert.strictEqual(loggedInTo, 'http://localhost:5173/#/admin?x=1');
  state.user = { groups: ['Users'] };
  assert.strictEqual(await guard({ meta: { requiresAuth: true }, fullPath: '/me' }), true);
  assert.strictEqual(await guard({ meta: { requiresAuth: true, group: 'Admins' }, fullPath: '/admin' }), '/forbidden');
  delete globalThis.window;
});
