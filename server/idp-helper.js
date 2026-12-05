// Test-only fake IdP: fresh self-signed cert + signed SAML Response (assertion signed).
const selfsigned = require('selfsigned');
const { createSigner } = require('./dev-idp/signer');

function makeIdp() {
  const pems = selfsigned.generate([{ name: 'commonName', value: 'fake-idp' }], { days: 2, keySize: 2048, algorithm: 'sha256' });
  return createSigner({ privateKey: pems.private, publicCert: pems.cert, issuer: 'fake-idp' });
}

module.exports = { makeIdp };
