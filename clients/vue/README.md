# Vue 3

Copy `sso.js`, `useAuth.js`, `router-guard.js` into your app (needs `vue` 3; `vue-router` 4 for the guard).

```js
// src/auth.js
import { createSso } from './sso';
import { createAuth } from './useAuth';
export const auth = createAuth(createSso({ baseUrl: import.meta.env.VITE_SSO_URL })); // e.g. http://localhost:4000
```
```js
// src/main.js
import { auth } from './auth';
import { installAuthGuard } from './router-guard';
installAuthGuard(router, auth);
auth.refresh().finally(() => app.mount('#app'));
```
```js
// routes
{ path: '/admin', component: Admin, meta: { requiresAuth: true, group: 'Admins' } }   // group optional
```
```vue
<!-- in a component -->
<script setup>
import { auth } from '../auth';
</script>
<template>
  <div v-if="auth.state.user">
    {{ auth.state.user.name }} · {{ auth.state.user.department }}
    <button @click="auth.logout()">Sign out</button>
  </div>
  <button v-else @click="auth.login()">Sign in with SSO</button>
</template>
```

Server: add the Vue app's origin (e.g. `http://localhost:5173`) to `ALLOWED_RETURN_ORIGINS`.
Alternative without CORS: proxy `/api` and `/saml` through the Vue dev server / your web server so the app and the SSO server share one origin.
Security note: the user object comes from the server; **authorize on the server too** — route guards only hide screens.

`npm install && npm test` runs the helper tests.
