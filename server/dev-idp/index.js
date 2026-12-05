// Run:  npm run dev-idp      (DEV ONLY; listens on 127.0.0.1)
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');
const selfsigned = require('selfsigned');
const { loadEnv } = require('../load-env');
const { createSigner } = require('./signer');
const { createDevIdpServer } = require('./server');

loadEnv();
if (process.env.NODE_ENV === 'production') {
  console.error('dev-idp is for local development only.');
  process.exit(1);
}

const port = Number(process.env.DEV_IDP_PORT || 8080);
const appUrl = (process.env.APP_URL || 'http://localhost:3000').replace(/\/+$/, '');
const acsUrl = `${appUrl}/saml/acs`;
const audience = process.env.SAML_ISSUER || `${appUrl}/saml/metadata`;
const ssoUrl = `http://localhost:${port}/sso`;

// The key pair is created once and reused, so SAML_IDP_CERT in .env stays valid across restarts.
const keyFile = path.join(__dirname, '.keys.json');
let keys;
if (fs.existsSync(keyFile)) {
  keys = JSON.parse(fs.readFileSync(keyFile, 'utf8'));
} else {
  const p = selfsigned.generate([{ name: 'commonName', value: 'dev-idp' }], { days: 3650, keySize: 2048, algorithm: 'sha256' });
  keys = { privateKey: p.private, publicCert: p.cert };
  fs.writeFileSync(keyFile, JSON.stringify(keys), { mode: 0o600 });
}
const signer = createSigner({ ...keys, issuer: ssoUrl });
const users = JSON.parse(fs.readFileSync(path.join(__dirname, 'users.json'), 'utf8'));

// First run: create server/.env with everything needed. An existing .env is never modified.
const envFile = path.join(__dirname, '..', '.env');
const lines = [`SAML_ENTRY_POINT=${ssoUrl}`, `SAML_IDP_CERT=${signer.certBody}`];
if (!fs.existsSync(envFile)) {
  fs.writeFileSync(envFile, [`APP_URL=${appUrl}`, ...lines, `SESSION_SECRET=${crypto.randomBytes(32).toString('hex')}`, ''].join('\n'));
  console.log(`Created ${envFile} (APP_URL, SAML_ENTRY_POINT, SAML_IDP_CERT, SESSION_SECRET).`);
} else {
  console.log(`${envFile} already exists. Make sure it contains:\n\n${lines.join('\n')}\n`);
}

createDevIdpServer({ signer, users, acsUrl, audience }).listen(port, '127.0.0.1', () => {
  console.log(`Dev IdP (DEV ONLY) running: ${ssoUrl}`);
  console.log(`Sends users to: ${acsUrl}   audience: ${audience}`);
  console.log('Users: edit server/dev-idp/users.json');
});
