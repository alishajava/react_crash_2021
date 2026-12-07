import { useEffect, useState } from 'react';
import logo from './logo.svg';
import './App.css';

function App() {
  const [auth, setAuth] = useState({ loading: true, user: null });

  useEffect(() => {
    fetch('/api/me', { credentials: 'include' })
      .then((r) => (r.ok ? r.json() : { user: null }))
      .then((d) => setAuth({ loading: false, user: d.user || null }))
      .catch(() => setAuth({ loading: false, user: null }));
  }, []);

  const login = () => {
    window.location.href = `/saml/login?returnTo=${encodeURIComponent(window.location.origin + window.location.pathname)}`;
  };
  const logout = async () => {
    // Ends this app's session and the IdP's too (single logout), then comes back to this page.
    window.location.href = `/saml/logout?returnTo=${encodeURIComponent(window.location.origin + window.location.pathname)}`;
  };

  if (auth.loading) return <div className="App">Loading…</div>;

  const ssoResult = new URLSearchParams(window.location.search).get('sso');
  const failed = ssoResult === 'failed';
  const denied = ssoResult === 'denied';

  return (
    <div className="App">
      <header className="App-header">
        <img src={logo} className="App-logo" alt="logo" />
        {auth.user ? (
          <>
            <p>Signed in as {auth.user.name} ({auth.user.email})</p>
            <ul style={{ fontSize: '1rem', textAlign: 'left' }}>
              {[
                ['Employee ID', auth.user.employeeId],
                ['Department', auth.user.department],
                ['Title', auth.user.title],
                ['Manager', auth.user.manager],
                ['Groups', (auth.user.groups || []).join(', ')],
              ]
                .filter(([, v]) => v)
                .map(([k, v]) => (
                  <li key={k}>{k}: {v}</li>
                ))}
            </ul>
            <button onClick={logout}>Sign out</button>
          </>
        ) : (
          <>
            {failed && <p role="alert">SSO login failed. Please try again.</p>}
            {denied && <p role="alert">SSO is for employees only. Business partners: use your own ID and password.</p>}
            <button onClick={login}>Sign in with SSO</button>
          </>
        )}
      </header>
    </div>
  );
}

export default App;
