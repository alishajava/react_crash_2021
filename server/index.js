require('./load-env').loadEnv(); // reads server/.env (variables already in the environment take precedence)
const { createApp } = require('./app');

const port = process.env.PORT || 4000;
const app = createApp();

const server = app.listen(port, () => {
  const c = app.locals.summary;
  console.log(`SAML SP listening on :${port}`);
  console.log('Settings in use (restart this server after editing server/.env):');
  console.log(`  SP origin (APP_URL) ........ ${c.spOrigin}`);
  console.log(`  Protocol ................... ${c.protocol.toUpperCase()}`);
  console.log(`  ${c.protocol === 'oidc' ? 'Callback URL / Client ID ..' : 'ACS URL / Entity ID ........'} ${c.acsUrl}  |  ${c.entityId}`);
  console.log(`  ${c.protocol === 'oidc' ? 'IdP issuer ................. ' : 'IdP SSO URL ................ '}${c.idpEntryPoint}`);
  if (c.protocol === 'oidc') console.log(`  MFA check on token ......... ${c.mfaRule || 'none (the IdP alone enforces MFA)'}`);
  console.log(`  Allowed return origins ..... ${c.allowedReturnOrigins.join(', ')}`);
  console.log(`  Ticket login (JSP/Nexacro) . ${c.ticketLogin ? 'ENABLED' : 'DISABLED - set SSO_CLIENT_SECRET to enable'}`);
  console.log(`  Cookie SameSite ............ ${c.cookieSameSite}`);
  console.log(`  Single logout (SLO) ........ ${c.singleLogout ? "ENABLED" : "disabled (no IdP logout URL)"}`);
  console.log(`  Session store .............. ${c.sessionStore} (idle timeout ${c.sessionTtlMin} min)`);
  if (c.loginAllowedGroups.length) console.log(`  SSO allowed groups ......... ${c.loginAllowedGroups.join(', ')} (others are refused)`);
  if (c.accessRules.length) console.log(`  Access rules ............... ${c.accessRules.join('; ')}`);
  console.log(`  NAC (HR info) lookup ....... ${c.nacConfigured ? 'configured' : 'not configured (SAML attributes only)'}`);
  for (const w of c.warnings) console.warn(`  WARNING: ${w}`);
});

// Graceful shutdown (Windows service stop, Ctrl+C, docker/systemd stop): finish open requests, then exit.
let stopping = false;
function shutdown(signal) {
  if (stopping) return;
  stopping = true;
  console.log(`${signal} received, shutting down...`);
  app.locals.close();
  server.close(() => process.exit(0));
  server.closeIdleConnections();
  setTimeout(() => process.exit(1), 10000).unref(); // do not hang forever on stuck connections
}
process.on('SIGTERM', () => shutdown('SIGTERM'));
process.on('SIGINT', () => shutdown('SIGINT'));
