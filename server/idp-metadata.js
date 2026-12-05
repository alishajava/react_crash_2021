// Reads a SAML IdP metadata XML (the file the IdP vendor sends) and extracts what the SP needs.
const fs = require('node:fs');
const { DOMParser } = require('@xmldom/xmldom');

const NS_MD = 'urn:oasis:names:tc:SAML:2.0:metadata';
const NS_DS = 'http://www.w3.org/2000/09/xmldsig#';
const REDIRECT = 'urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect';
const POST = 'urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST';

const all = (node, ns, name) => Array.from(node.getElementsByTagNameNS(ns, name));

function parseIdpMetadata(xml) {
  const errors = [];
  const doc = new DOMParser({ errorHandler: (_l, m) => errors.push(m) }).parseFromString(xml, 'text/xml');
  if (errors.length && !doc.documentElement) throw new Error('IdP metadata is not valid XML');
  let idp = all(doc, NS_MD, 'IDPSSODescriptor')[0];
  if (!idp) throw new Error('IdP metadata has no IDPSSODescriptor (is this the IdP metadata, not the SP metadata?)');
  let root = doc.documentElement;
  if (root.localName === 'EntitiesDescriptor') root = all(root, NS_MD, 'EntityDescriptor')[0] || root;
  const entityId = root.getAttribute('entityID') || '';

  const sso = all(idp, NS_MD, 'SingleSignOnService').map((n) => ({ binding: n.getAttribute('Binding'), location: n.getAttribute('Location') }));
  const pick = sso.find((s) => s.binding === REDIRECT) || sso.find((s) => s.binding === POST);
  if (!pick) throw new Error('IdP metadata has no SingleSignOnService with HTTP-Redirect or HTTP-POST binding');

  const certs = [];
  for (const kd of all(idp, NS_MD, 'KeyDescriptor')) {
    const use = kd.getAttribute('use');
    if (use && use !== 'signing') continue; // encryption certs are not used to verify signatures
    for (const c of all(kd, NS_DS, 'X509Certificate')) {
      const body = c.textContent.replace(/\s+/g, '');
      if (body && !certs.includes(body)) certs.push(body);
    }
  }
  if (!certs.length) throw new Error('IdP metadata has no signing certificate');

  const nameIdFormats = all(idp, NS_MD, 'NameIDFormat').map((n) => n.textContent.trim());
  const slo = all(idp, NS_MD, 'SingleLogoutService').map((n) => ({ binding: n.getAttribute('Binding'), location: n.getAttribute('Location') }));
  return {
    entityId,
    entryPoint: pick.location,
    binding: pick.binding === POST ? 'post' : 'redirect',
    certs,
    nameIdFormats,
    logoutUrl: (slo.find((s) => s.binding === REDIRECT) || slo[0] || {}).location || '',
  };
}

function loadIdpMetadata(file) {
  let xml;
  try { xml = fs.readFileSync(file, 'utf8').replace(/^﻿/, ''); } catch (e) { throw new Error(`Cannot read SAML_IDP_METADATA_FILE (${file}): ${e.message}`); }
  return parseIdpMetadata(xml);
}

module.exports = { parseIdpMetadata, loadIdpMetadata };
