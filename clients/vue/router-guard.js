// vue-router 4: routes with meta.requiresAuth need a login; others stay public.
//   { path: '/admin', component: Admin, meta: { requiresAuth: true, group: 'Admins' } }   // group is optional
export function installAuthGuard(router, auth, { forbiddenRoute = '/forbidden' } = {}) {
  router.beforeEach(async (to) => {
    if (!to.meta.requiresAuth) return true;
    if (auth.state.loading) await auth.refresh();
    if (!auth.state.user) {
      // Come back to exactly this route (works for history and hash mode).
      auth.login(new URL(router.resolve(to).href, window.location.href).toString());
      return false; // navigation is replaced by the redirect to the IdP
    }
    if (to.meta.group && !auth.hasGroup(to.meta.group)) return forbiddenRoute;
    return true;
  });
}
