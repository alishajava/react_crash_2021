// Some IdPs (e.g. Keycloak "group list") send one <Attribute> element PER VALUE with the same name.
// The SAML library keeps only the last of them, so a user in two groups would show one group.
// This reads the verified assertion and returns every value of every attribute name, in order.
const { DOMParser } = require('@xmldom/xmldom');

const NS = 'urn:oasis:names:tc:SAML:2.0:assertion';

function allAttributeValues(assertionXml) {
  const out = {};
  if (!assertionXml) return out;
  const doc = new DOMParser({ errorHandler: () => {} }).parseFromString(assertionXml, 'text/xml');
  for (const attr of Array.from(doc.getElementsByTagNameNS(NS, 'Attribute'))) {
    const name = attr.getAttribute('Name');
    if (!name) continue;
    for (const v of Array.from(attr.getElementsByTagNameNS(NS, 'AttributeValue'))) {
      const text = (v.textContent || '').trim();
      if (text) (out[name] = out[name] || []).push(text);
    }
  }
  return out;
}

// Copy into the profile every attribute that has several values, as an array.
function mergeRepeatedAttributes(profile, assertionXml) {
  const all = allAttributeValues(assertionXml);
  for (const [name, values] of Object.entries(all)) {
    if (values.length > 1) profile[name] = values;
  }
  return profile;
}

module.exports = { allAttributeValues, mergeRepeatedAttributes };
