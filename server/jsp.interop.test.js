// Runs the Java SsoClient against the real Node SSO server (needs javac/java; skipped otherwise).
const test = require('node:test');
const assert = require('node:assert');
const { execFileSync, execFile, spawnSync } = require('node:child_process');
const { promisify } = require('node:util');
const execFileAsync = promisify(execFile);
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { start } = require('./e2e-helper');

const hasJava = spawnSync('javac', ['-version']).status === 0;
const SRC = path.join(__dirname, '..', 'clients', 'jsp');
const ATTRS = { displayName: '김 철수', email: 'kim@corp.com', department: '개발팀', memberOf: ['g1', 'g2'] };

test('Java SsoClient + NexacroXml against the real server', { skip: !hasJava && 'javac not available' }, async () => {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'jsp-'));
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080', SSO_CLIENT_SECRET: 'sekret' });
  try {
    execFileSync('javac', ['-encoding', 'UTF-8', '-d', out,
      path.join(SRC, 'src/com/example/sso/SsoClient.java'),
      path.join(SRC, 'src/com/example/sso/NexacroXml.java'),
      path.join(SRC, 'test/SsoClientCheck.java')], { stdio: 'pipe' });
    await s.req('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8080/app/'));
    const ticket = new URL((await s.acs(ATTRS)).headers.get('location')).searchParams.get('ticket');
    const base = `http://127.0.0.1:${s.server.address().port}`;
    // async: the server runs in this process, so the event loop must stay free while Java calls it
    const { stdout: text } = await execFileAsync('java', ['-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-cp', out, 'SsoClientCheck', base, 'sekret', ticket],
      { encoding: 'utf8' });
    assert.match(text, /user=kim@corp\.com\|김 철수\|개발팀\|g1,g2/);
    assert.match(text, /reuse=null/);
    assert.match(text, /wrongSecret=rejected/);
    assert.match(text, /login=http:\/\/127\.0\.0\.1:\d+\/saml\/login\?mode=ticket&returnTo=http%3A%2F%2Flocalhost%3A8080%2Fapp%3Fa%3D1%26b%3D2/);
    assert.match(text, /<Dataset id="ds_user">.*<Col id="department">개발팀<\/Col>.*<Col id="groups">g1,g2<\/Col>/);
  } finally {
    s.close();
    fs.rmSync(out, { recursive: true, force: true });
  }
});

// SsoFilter needs the servlet API jar: set SERVLET_API_JAR=/path/javax.servlet-api-4.0.1.jar to run this.
const SERVLET_JAR = process.env.SERVLET_API_JAR;
test('Java SsoFilter (mock servlet objects) against the real server', { skip: (!hasJava || !SERVLET_JAR) && 'needs javac + SERVLET_API_JAR' }, async () => {
  const out = fs.mkdtempSync(path.join(os.tmpdir(), 'jspf-'));
  const s = await start({ ALLOWED_RETURN_ORIGINS: 'http://localhost:8080', SSO_CLIENT_SECRET: 'sekret' });
  try {
    execFileSync('javac', ['-encoding', 'UTF-8', '-cp', SERVLET_JAR, '-d', out,
      ...fs.readdirSync(path.join(SRC, 'src/com/example/sso')).map((f) => path.join(SRC, 'src/com/example/sso', f)),
      path.join(SRC, 'test/SsoFilterCheck.java')], { stdio: 'pipe' });
    await s.req('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8080/app/page.jsp'));
    const ticket = new URL((await s.acs(ATTRS)).headers.get('location')).searchParams.get('ticket');
    await s.req('/saml/login?mode=ticket&returnTo=' + encodeURIComponent('http://localhost:8080/app/page.jsp'));
    const ticket2 = new URL((await s.acs(ATTRS)).headers.get('location')).searchParams.get('ticket'); // second, for the timeout tests
    const base = `http://127.0.0.1:${s.server.address().port}`;
    const { stdout } = await execFileAsync('java', ['-cp', `${out}:${SERVLET_JAR}`, 'SsoFilterCheck', base, 'sekret', ticket, ticket2], { encoding: 'utf8' });
    const q = (u) => encodeURIComponent(u);
    assert.ok(stdout.includes(`A.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/page.jsp?x=1')} chained=false`), stdout);
    assert.ok(stdout.includes(`G.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/p.jsp')}`), stdout);
    assert.ok(stdout.includes('D.error=401 chained=false'), stdout);
    assert.ok(stdout.includes('F.chained=true'), stdout);
    assert.ok(stdout.includes(`E.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/page.jsp?x=1')} session=false`), stdout);
    assert.ok(stdout.includes('B.redirect=/app/page.jsp?x=1 oldSessionInvalidated=true user=kim@corp.com'), stdout);
    assert.ok(stdout.includes('C.chained=true'), stdout);
    assert.ok(stdout.includes(`N.redirect=${base}/saml/logout?returnTo=${q('http://localhost:8080/app/')} invalidated=true`), stdout);
    assert.ok(stdout.includes('P.redirect=/app/login.jsp?returnTo=%2Fapp%2Fpage.jsp%3Fx%3D1'), stdout);
    assert.ok(stdout.includes('Q.chained=true'), stdout);
    assert.ok(stdout.includes(`R.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/page.jsp?x=1')}`), stdout);
    assert.ok(stdout.includes(`S.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/')}`), stdout); // //evil.com refused
    assert.ok(stdout.includes(`T.redirect=${base}/saml/login?mode=ticket&returnTo=${q('http://localhost:8080/app/')}`), stdout); // outside the app
    assert.ok(stdout.includes('U.chained=true'), stdout);
    assert.ok(stdout.includes('V.chained=false error=403'), stdout);
    assert.ok(stdout.includes('W.chained=true error=0'), stdout);
    assert.ok(stdout.includes('X.error=401'), stdout);
    assert.ok(stdout.includes('Y.idle=1200 loginAt=true'), stdout);
    assert.ok(stdout.includes('Z1.redirect=/app/app-password.jsp?returnTo=%2Fapp%2Fpage.jsp%3Fx%3D1 chained=false'), stdout);
    assert.ok(stdout.includes('Z2.error=403 chained=false'), stdout);
    assert.ok(stdout.includes('Z3.chained=true'), stdout);
    assert.ok(stdout.includes('Z4.chained=true'), stdout);
    assert.ok(stdout.includes('Z5.redirect=/app/app-password.jsp?returnTo=%2Fapp%2Fpage.jsp'), stdout);
    assert.ok(stdout.includes(`Z6.chained=false invalidated=true redirect=${base}/saml/login?mode=ticket`), stdout);
    assert.ok(stdout.includes('H.chained=true error=0'), stdout);
    assert.ok(stdout.includes('I.chained=false error=403'), stdout);
    assert.ok(stdout.includes('J.chained=true error=0'), stdout);
    assert.ok(stdout.includes('K.chained=false error=403'), stdout);
    assert.ok(stdout.includes('L.chained=false error=403'), stdout);
  } finally {
    s.close();
    fs.rmSync(out, { recursive: true, force: true });
  }
});
