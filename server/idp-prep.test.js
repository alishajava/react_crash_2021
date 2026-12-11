const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { parseIdpMetadata } = require('./idp-metadata');
const { createApp } = require('./app');
const { createHrResolver } = require('./hr');
const { createDevNac } = require('./dev-nac');
const { idp, BASE, start } = require('./e2e-helper');

const META = (extra = '') => `<?xml version="1.0"?>
<md:EntityDescriptor xmlns:md="urn:oasis:names:tc:SAML:2.0:metadata" xmlns:ds="http://www.w3.org/2000/09/xmldsig#" entityID="https://idp.vendor.example/idp">
 <md:IDPSSODescriptor protocolSupportEnumeration="urn:oasis:names:tc:SAML:2.0:protocol">
  <md:KeyDescriptor use="signing"><ds:KeyInfo><ds:X509Data><ds:X509Certificate>
   AAAA
   BBBB</ds:X509Certificate></ds:X509Data></ds:KeyInfo></md:KeyDescriptor>
  <md:KeyDescriptor use="encryption"><ds:KeyInfo><ds:X509Data><ds:X509Certificate>ENCR</ds:X509Certificate></ds:X509Data></ds:KeyInfo></md:KeyDescriptor>
  <md:KeyDescriptor><ds:KeyInfo><ds:X509Data><ds:X509Certificate>CCCC</ds:X509Certificate></ds:X509Data></ds:KeyInfo></md:KeyDescriptor>
  <md:NameIDFormat>urn:oasis:names:tc:SAML:1.1:nameid-format:emailAddress</md:NameIDFormat>
  <md:SingleSignOnService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-POST" Location="https://idp.vendor.example/post"/>
  ${extra}
  <md:SingleSignOnService Binding="urn:oasis:names:tc:SAML:2.0:bindings:HTTP-Redirect" Location="https://idp.vendor.example/redirect"/>
 </md:IDPSSODescriptor>
</md:EntityDescriptor>`;

test('IdP metadata: entityID, redirect preferred, signing certs only (rollover keeps both)', () => {
  const m = parseIdpMetadata(META());
  assert.strictEqual(m.entityId, 'https://idp.vendor.example/idp');
  assert.strictEqual(m.entryPoint, 'https://idp.vendor.example/redirect');
  assert.strictEqual(m.binding, 'redirect');
  assert.deepStrictEqual(m.certs, ['AAAABBBB', 'CCCC']);
  assert.match(m.nameIdFormats[0], /emailAddress/);
});

test('IdP metadata: errors are explained', () => {
  assert.throws(() => parseIdpMetadata('<a/>'), /IDPSSODescriptor/);
  assert.throws(() => parseIdpMetadata(META().replace(/<md:KeyDescriptor[\s\S]*?<\/md:KeyDescriptor>/g, '')), /signing certificate/);
});

test('app: SAML_IDP_METADATA_FILE fills entry point and cert; explicit env wins', () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'md-'));
  const file = path.join(dir, 'idp.xml');
  fs.writeFileSync(file, '﻿' + META());
  const app = createApp({ SESSION_SECRET: 's', APP_URL: BASE, SAML_IDP_METADATA_FILE: file });
  assert.strictEqual(app.locals.summary.idpEntryPoint, 'https://idp.vendor.example/redirect');
  const app2 = createApp({ SESSION_SECRET: 's', APP_URL: BASE, SAML_IDP_METADATA_FILE: file, SAML_ENTRY_POINT: 'https://other/sso' });
  assert.strictEqual(app2.locals.summary.idpEntryPoint, 'https://other/sso');
  assert.throws(() => createApp({ SESSION_SECRET: 's', SAML_IDP_METADATA_FILE: path.join(dir, 'nope.xml') }), /SAML_IDP_METADATA_FILE/);
});

test('custom attribute names and claim-URI defaults for email / name', async () => {
  const s = await start({ SAML_EMAIL_ATTR: 'userPrincipal', SAML_NAME_ATTR: 'fullName' });
  try {
    await s.req('/saml/login');
    await s.acs({ userPrincipal: 'p@corp.com', fullName: '박 부장' });
    const me = await (await s.req('/api/me')).json();
    assert.deepStrictEqual([me.user.email, me.user.name], ['p@corp.com', '박 부장']);
  } finally { s.close(); }
  const s2 = await start();
  try {
    await s2.req('/saml/login');
    await s2.acs({ 'http://schemas.xmlsoap.org/ws/2005/05/identity/claims/emailaddress': 'c@corp.com', mail: 'm@corp.com' });
    const me = await (await s2.req('/api/me')).json();
    assert.strictEqual(me.user.email, 'm@corp.com'); // 'mail' comes before the claim URI in the default order
  } finally { s2.close(); }
});

test('NAC_REQUIRED=true fails closed when the NAC is down', async () => {
  const resolve = createHrResolver({ NAC_API_URL: 'http://127.0.0.1:1/x/{id}', NAC_REQUIRED: 'true', NAC_TIMEOUT_MS: '500' });
  await assert.rejects(resolve({ nameID: 'a@b.c' }), /NAC_REQUIRED/);
});

test('dev NAC: generic and Cisco ISE shapes feed the HR resolver', async () => {
  const nac = createDevNac().listen(0, '127.0.0.1');
  await new Promise((r) => nac.once('listening', r));
  const base = `http://127.0.0.1:${nac.address().port}`;
  try {
    const generic = await createHrResolver({ NAC_API_URL: `${base}/api/users/{id}`, NAC_API_TOKEN: 'dev-token' })({ nameID: 'hong@corp.example', email: 'hong@corp.example' });
    assert.deepStrictEqual([generic.employeeId, generic.department, generic.groups], ['E1001', '개발팀', ['employees', 'admins']]);
    const ise = await createHrResolver({ NAC_PRESET: 'cisco-ise', NAC_BASE_URL: base, NAC_API_USER: 'dev', NAC_API_PASSWORD: 'dev', NAC_LOOKUP_KEY: 'email', NAC_STRIP_DOMAIN: 'true' })({ nameID: 'kim@corp.example', email: 'kim@corp.example' });
    assert.deepStrictEqual([ise.employeeId, ise.title, ise.groups], ['E1002', '팀장', ['employees', 'hr']]);
    const bad = await createHrResolver({ NAC_API_URL: `${base}/api/users/{id}`, NAC_API_TOKEN: 'wrong' })({ nameID: 'hong@corp.example' });
    assert.strictEqual(bad.hrSource, 'saml'); // 401 -> falls back, login not blocked
  } finally { nac.close(); }
});

test('dev NAC "/mc2/rest" shape: API key in the query, user_* fields, paged list', async () => {
  const nac = createDevNac().listen(0, '127.0.0.1');
  await new Promise((r) => nac.once('listening', r));
  const base = `http://127.0.0.1:${nac.address().port}`;
  const warn = console.warn; const warned = [];
  console.warn = (m) => warned.push(String(m));
  try {
    const hr = await createHrResolver({ NAC_PRESET: 'nac-mc2', NAC_BASE_URL: base, NAC_API_KEY: 'dev-api-key' })({ nameID: 'hong@corp.example', employeeNumber: 'E1001' });
    assert.deepStrictEqual([hr.hrSource, hr.employeeId, hr.department, hr.title, hr.manager], ['saml+nac', 'E1001', '개발팀', '선임', 'E1002']);
    const bad = await createHrResolver({ NAC_PRESET: 'nac-mc2', NAC_BASE_URL: base, NAC_API_KEY: 'secret-wrong-key' })({ nameID: 'x', employeeNumber: 'E1001' });
    assert.strictEqual(bad.hrSource, 'saml');
    assert.ok(warned.length && warned.every((w) => !w.includes('secret-wrong-key')), 'API key must not be logged');
    const p2 = await (await fetch(`${base}/mc2/rest/users?page=2&pageSize=2&apiKey=dev-api-key`)).json();
    assert.deepStrictEqual([p2.total, p2.result.map((u) => u.user_id)], [5, ['E1003', 'E1004']]);
    assert.strictEqual((await fetch(`${base}/mc2/rest/users`)).status, 401);
  } finally { console.warn = warn; nac.close(); }
});

test('repeated same-name attributes (one element per value) are merged into a list', () => {
  const { allAttributeValues, mergeRepeatedAttributes } = require('./saml-attrs');
  const xml = `<saml:Assertion xmlns:saml="urn:oasis:names:tc:SAML:2.0:assertion"><saml:AttributeStatement>
    <saml:Attribute Name="memberOf"><saml:AttributeValue>Employees</saml:AttributeValue></saml:Attribute>
    <saml:Attribute Name="memberOf"><saml:AttributeValue>Admins</saml:AttributeValue></saml:Attribute>
    <saml:Attribute Name="email"><saml:AttributeValue>a@b.c</saml:AttributeValue></saml:Attribute>
    <saml:Attribute Name="x"><saml:AttributeValue>1</saml:AttributeValue><saml:AttributeValue>2</saml:AttributeValue></saml:Attribute>
  </saml:AttributeStatement></saml:Assertion>`;
  assert.deepStrictEqual(allAttributeValues(xml), { memberOf: ['Employees', 'Admins'], email: ['a@b.c'], x: ['1', '2'] });
  const p = mergeRepeatedAttributes({ memberOf: 'Admins', email: 'a@b.c' }, xml);
  assert.deepStrictEqual([p.memberOf, p.email, p.x], [['Employees', 'Admins'], 'a@b.c', ['1', '2']]);
  assert.deepStrictEqual(allAttributeValues(''), {});
});
