// Vue 3 state around createSso(). Create ONE instance (e.g. in src/auth.js) and share it.
import { reactive, readonly } from 'vue';

export function createAuth(sso) {
  const state = reactive({ loading: true, user: null, error: null });
  let inflight = null;

  function refresh() {
    if (!inflight) {
      inflight = sso
        .me()
        .then((user) => { state.user = user; state.error = null; })
        .catch((e) => { state.user = null; state.error = e; })
        .finally(() => { state.loading = false; inflight = null; });
    }
    return inflight;
  }

  async function logout() {
    await sso.logout();
    state.user = null;
  }

  const hasGroup = (g) => !!state.user && (state.user.groups || []).includes(g);

  return { state: readonly(state), refresh, login: sso.login, logout, logoutEverywhere: sso.logoutEverywhere, hasGroup };
}
