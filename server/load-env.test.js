const test = require('node:test');
const assert = require('node:assert');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { parse, loadEnv } = require('./load-env');

test('parse: comments, quotes, JSON values, inline comments, CRLF, export', () => {
  const v = parse([
    '# comment',
    'A=plain   # trailing comment',
    'B="with # hash"',
    "C='{\"x\":\"y\"}'",
    'export D=1',
    'E=',
    'F=http://localhost:3000',
    'bad line',
  ].join('\r\n'));
  assert.deepStrictEqual(v, { A: 'plain', B: 'with # hash', C: '{"x":"y"}', D: '1', E: '', F: 'http://localhost:3000' });
});

test('loadEnv: existing env wins; missing file is fine', () => {
  const f = path.join(fs.mkdtempSync(path.join(os.tmpdir(), 'env-')), '.env');
  fs.writeFileSync(f, 'X=file\nY=file\n');
  const target = { X: 'shell' };
  assert.strictEqual(loadEnv(f, target), true);
  assert.deepStrictEqual(target, { X: 'shell', Y: 'file' });
  assert.strictEqual(loadEnv(f + '.nope', {}), false);
});

test('parse: a UTF-8 BOM (added by some editors) does not hide the first variable', () => {
  assert.deepStrictEqual(parse('\uFEFFAPP_URL=http://localhost:4000\r\nB=2'), { APP_URL: 'http://localhost:4000', B: '2' });
});
