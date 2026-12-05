const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');
const { FileSessionStore } = require('./file-session-store');
const { start } = require('./e2e-helper');

const ATTRS = { displayName: 'Kim', email: 'kim@corp.com' };
const tmp = () => fs.mkdtempSync(path.join(os.tmpdir(), 'sess-'));
const p = (fn, ...a) => new Promise((res, rej) => fn(...a, (e, v) => (e ? rej(e) : res(v))));

test('file session store: set/get/destroy, expiry, unsafe ids never touch the disk', async () => {
  const dir = tmp();
  const st = new FileSessionStore({ dir, cleanupMs: 0 });
  await p(st.set.bind(st), 'abcdefgh12345678', { cookie: { expires: new Date(Date.now() + 60000).toISOString() }, user: 1 });
  assert.strictEqual((await p(st.get.bind(st), 'abcdefgh12345678')).user, 1);
  await p(st.set.bind(st), 'expired-session-1', { cookie: { expires: new Date(Date.now() - 1000).toISOString() } });
  assert.strictEqual(await p(st.get.bind(st), 'expired-session-1'), null);
  assert.ok(!fs.existsSync(path.join(dir, 'expired-session-1.json')));
  assert.strictEqual(await p(st.get.bind(st), '../../etc/passwd'), null);
  await assert.rejects(p(st.set.bind(st), '../evil', {}), /invalid session id/);
  await p(st.destroy.bind(st), 'abcdefgh12345678');
  assert.strictEqual(await p(st.get.bind(st), 'abcdefgh12345678'), null);
  fs.writeFileSync(path.join(dir, 'garbage123456.json'), '{oops');
  assert.strictEqual(await p(st.get.bind(st), 'garbage123456'), null); // corrupt file is dropped, not fatal
  fs.writeFileSync(path.join(dir, 'oldsess123456.json'), JSON.stringify({ exp: 1, sess: {} }));
  st.sweep();
  assert.ok(!fs.existsSync(path.join(dir, 'oldsess123456.json')));
});

test('login survives a server restart with SESSION_DIR; files are not world-readable', async () => {
  const dir = tmp();
  const a = await start({ SESSION_DIR: dir });
  const jar = a.jar;
  try {
    await a.req('/saml/login');
    await a.acs(ATTRS);
    assert.strictEqual((await a.req('/api/me')).status, 200);
    const files = fs.readdirSync(dir).filter((f) => f.endsWith('.json'));
    assert.ok(files.length >= 1);
    if (process.platform !== 'win32') assert.strictEqual(fs.statSync(path.join(dir, files[0])).mode & 0o077, 0);
  } finally { a.close(); }
  const b = await start({ SESSION_DIR: dir }, jar); // "restarted" server, same browser cookie
  try {
    const me = await (await b.req('/api/me')).json();
    assert.strictEqual(me.user.email, 'kim@corp.com');
    await b.req('/api/logout', { method: 'POST' });
    assert.strictEqual((await b.req('/api/me')).status, 401);
    assert.strictEqual(fs.readdirSync(dir).filter((f) => f.endsWith('.json')).length, 0);
  } finally { b.close(); }
});

test('/healthz is open and uncached', async () => {
  const s = await start();
  try {
    const r = await s.req('/healthz');
    assert.strictEqual(r.status, 200);
    assert.deepStrictEqual(await r.json(), { status: 'ok' });
    assert.strictEqual(r.headers.get('cache-control'), 'no-store');
  } finally { s.close(); }
});

test('server process exits cleanly on SIGTERM', { skip: process.platform === 'win32' }, async () => {
  const child = spawn(process.execPath, ['index.js'], {
    cwd: __dirname,
    env: { ...process.env, PORT: '0', SAML_ENTRY_POINT: 'https://idp.example.com/sso', SAML_IDP_CERT: 'AAAA', SESSION_SECRET: 's', APP_URL: 'http://localhost:3000' },
  });
  let out = '';
  child.stdout.on('data', (d) => { out += d; });
  child.stderr.on('data', (d) => { out += d; });
  await new Promise((r) => { const t = setInterval(() => { if (/Settings in use/.test(out)) { clearInterval(t); r(); } }, 50); });
  child.kill('SIGTERM');
  const code = await new Promise((r) => child.on('exit', r));
  assert.strictEqual(code, 0, out);
  assert.match(out, /shutting down/);
});
