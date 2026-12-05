require('./load-env').loadEnv(); // reads server/.env (variables already in the environment take precedence)
const { createApp } = require('./app');

const port = process.env.PORT || 4000;
const app = createApp();

app.listen(port, () => {
  const c = app.locals.summary;
  console.log(`SAML SP listening on :${port}`);
  console.log('Settings in use (restart this server after editing server/.env):');
  console.log(`  SP origin (APP_URL) ........ ${c.spOrigin}`);
  console.log(`  ACS URL / Entity ID ........ ${c.acsUrl}  |  ${c.entityId}`);
  console.log(`  IdP SSO URL ................ ${c.idpEntryPoint}`);
  console.log(`  Allowed return origins ..... ${c.allowedReturnOrigins.join(', ')}`);
  console.log(`  Ticket login (JSP/Nexacro) . ${c.ticketLogin ? 'ENABLED' : 'DISABLED - set SSO_CLIENT_SECRET to enable'}`);
  console.log(`  Cookie SameSite ............ ${c.cookieSameSite}`);
  console.log(`  NAC (HR info) lookup ....... ${c.nacConfigured ? 'configured' : 'not configured (SAML attributes only)'}`);
});
