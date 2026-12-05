// Test-only fake IdP: self-signed cert + signed SAML Response (assertion signed).
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { SignedXml } = require('xml-crypto');

function makeIdp() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'fake-idp-'));
  const key = path.join(dir, 'key.pem');
  const crt = path.join(dir, 'crt.pem');
  execFileSync('openssl', ['req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-keyout', key, '-out', crt,
    '-subj', '/CN=fake-idp', '-days', '2'], { stdio: 'ignore' });
  const privateKey = fs.readFileSync(key, 'utf8');
  const publicCert = fs.readFileSync(crt, 'utf8');
  fs.rmSync(dir, { recursive: true, force: true });
  const certBody = publicCert.replace(/-----[A-Z ]+-----|\s/g, '');

  const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');

  function signedResponse({ nameID, attrs = {}, audience, acsUrl, sign = true, notOnOrAfterMs = 5 * 60 * 1000 }) {
    const now = new Date();
    const iso = (d) => d.toISOString();
    const exp = new Date(now.getTime() + notOnOrAfterMs);
    const attrXml = Object.entries(attrs)
      .map(([k, v]) => `<saml:Attribute Name="${esc(k)}">${[].concat(v).map((x) => `<saml:AttributeValue>${esc(x)}</saml:AttributeValue>`).join('')}</saml:Attribute>`)
      .join('');
    const xml =
      `<samlp:Response xmlns:samlp="urn:oasis:names:tc:SAML:2.0:protocol" xmlns:saml="urn:oasis:names:tc:SAML:2.0:assertion" ID="_resp1" Version="2.0" IssueInstant="${iso(now)}" Destination="${acsUrl}">` +
      `<saml:Issuer>fake-idp</saml:Issuer>` +
      `<samlp:Status><samlp:StatusCode Value="urn:oasis:names:tc:SAML:2.0:status:Success"/></samlp:Status>` +
      `<saml:Assertion ID="_assert1" Version="2.0" IssueInstant="${iso(now)}">` +
      `<saml:Issuer>fake-idp</saml:Issuer>` +
      `<saml:Subject><saml:NameID Format="urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress">${esc(nameID)}</saml:NameID>` +
      `<saml:SubjectConfirmation Method="urn:oasis:names:tc:SAML:2.0:cm:bearer"><saml:SubjectConfirmationData NotOnOrAfter="${iso(exp)}" Recipient="${acsUrl}"/></saml:SubjectConfirmation></saml:Subject>` +
      `<saml:Conditions NotBefore="${iso(new Date(now.getTime() - 60000))}" NotOnOrAfter="${iso(exp)}"><saml:AudienceRestriction><saml:Audience>${esc(audience)}</saml:Audience></saml:AudienceRestriction></saml:Conditions>` +
      `<saml:AuthnStatement AuthnInstant="${iso(now)}" SessionIndex="_s1"><saml:AuthnContext><saml:AuthnContextClassRef>urn:oasis:names:tc:SAML:2.0:ac:classes:Password</saml:AuthnContextClassRef></saml:AuthnContext></saml:AuthnStatement>` +
      `<saml:AttributeStatement>${attrXml}</saml:AttributeStatement>` +
      `</saml:Assertion></samlp:Response>`;
    if (!sign) return Buffer.from(xml).toString('base64');
    const sig = new SignedXml({
      privateKey,
      publicCert,
      signatureAlgorithm: 'http://www.w3.org/2001/04/xmldsig-more#rsa-sha256',
      canonicalizationAlgorithm: 'http://www.w3.org/2001/10/xml-exc-c14n#',
    });
    sig.addReference({
      xpath: "//*[local-name(.)='Assertion']",
      transforms: ['http://www.w3.org/2000/09/xmldsig#enveloped-signature', 'http://www.w3.org/2001/10/xml-exc-c14n#'],
      digestAlgorithm: 'http://www.w3.org/2001/04/xmlenc#sha256',
    });
    sig.computeSignature(xml, {
      location: { reference: "//*[local-name(.)='Assertion']/*[local-name(.)='Issuer']", action: 'after' },
    });
    return Buffer.from(sig.getSignedXml()).toString('base64');
  }

  return { certBody, signedResponse };
}

module.exports = { makeIdp };
