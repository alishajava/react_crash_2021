# Vue 3

`sso.js`, `useAuth.js`, `router-guard.js`를 앱에 복사해서 씁니다(`vue` 3 필요, 가드는 `vue-router` 4 필요).

```js
// src/auth.js
import { createSso } from './sso';
import { createAuth } from './useAuth';
export const auth = createAuth(createSso({ baseUrl: import.meta.env.VITE_SSO_URL })); // 예: http://localhost:4000
```
```js
// src/main.js
import { auth } from './auth';
import { installAuthGuard } from './router-guard';
installAuthGuard(router, auth);
auth.refresh().finally(() => app.mount('#app'));
```
```js
// 라우트
{ path: '/admin', component: Admin, meta: { requiresAuth: true, group: 'Admins' } }   // group은 선택
```
```vue
<!-- 컴포넌트 -->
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

서버 설정: Vue 앱의 origin(예: `http://localhost:5173`)을 `ALLOWED_RETURN_ORIGINS`에 추가하세요.
CORS 없이 쓰는 방법: Vue 개발 서버나 웹 서버에서 `/api`와 `/saml`을 SSO 서버로 프록시해서 앱과 SSO 서버가 같은 origin을 쓰게 합니다.
보안 참고: 사용자 정보는 서버에서 내려오는 값입니다. **권한 검사는 서버에서도 반드시 하세요.** 라우터 가드는 화면만 숨깁니다.

`npm install && npm test`로 도우미 테스트를 실행합니다.
