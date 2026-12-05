require('./load-env').loadEnv(); // reads server/.env (variables already in the environment take precedence)
const { createApp } = require('./app');

const port = process.env.PORT || 4000;
createApp().listen(port, () => console.log(`SAML SP listening on :${port}`));
