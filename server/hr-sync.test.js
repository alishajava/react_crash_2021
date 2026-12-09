const test = require('node:test');
const assert = require('node:assert');
const { createDevNac, USERS } = require('./dev-nac');
const { config, syncOnce } = require('./hr-sync/sync');

let sqlite = null;
try { sqlite = require('./hr-sync/sqlite-adapter'); } catch { /* old Node without node:sqlite */ }

async function nac(users) {
  const s = createDevNac({ users }).listen(0, '127.0.0.1');
  await new Promise((r) => s.once('listening', r));
  return { s, url: `http://127.0.0.1:${s.address().port}/api/users`, close: () => s.close() };
}
const q = (a, sql, ...p) => a.raw.prepare(sql).all(...p);

test('HR sync: insert, update, deactivate leavers, no change on rerun', { skip: !sqlite && 'needs node:sqlite' }, async () => {
  const users = JSON.parse(JSON.stringify(USERS));
  users['lee@corp.example'] = { name: '이철수', employeeId: 'E1003', department: '영업팀', title: '사원', manager: 'E1001', groups: [] };
  const n = await nac(users);
  const a = sqlite.createSqliteAdapter();
  try {
    const cfg = config({ HR_SYNC_URL: n.url, HR_SYNC_ROOT: 'items', HR_SYNC_API_TOKEN: 'dev-token' });
    const log = () => {};
    let r = await syncOnce({ cfg, db: a, log });
    assert.deepStrictEqual([r.inserted, r.updated, r.deactivated], [3, 0, 0]);
    assert.strictEqual(q(a, 'SELECT department FROM hr_employee WHERE employee_id = ?', 'E1001')[0].department, '개발팀');
    r = await syncOnce({ cfg, db: a, log });
    assert.deepStrictEqual([r.inserted, r.updated, r.deactivated], [0, 0, 0]);

    users['hong@corp.example'].department = '기획팀'; // transfer
    delete users['lee@corp.example'];                  // left the company
    r = await syncOnce({ cfg, db: a, log });
    assert.deepStrictEqual([r.inserted, r.updated, r.deactivated], [0, 1, 1]);
    assert.strictEqual(q(a, 'SELECT department FROM hr_employee WHERE employee_id = ?', 'E1001')[0].department, '기획팀');
    const lee = q(a, 'SELECT active FROM hr_employee WHERE employee_id = ?', 'E1003')[0];
    assert.strictEqual(lee.active, 0); // row kept, marked inactive
  } finally { a.close(); n.close(); }
});

test('HR sync: a broken or empty API answer never wipes the database; auth failure changes nothing', { skip: !sqlite && 'needs node:sqlite' }, async () => {
  const users = JSON.parse(JSON.stringify(USERS));
  users['lee@corp.example'] = { name: '이철수', employeeId: 'E1003', department: '영업팀', title: '사원', manager: '', groups: [] };
  users['park@corp.example'] = { name: '박민수', employeeId: 'E1004', department: '영업팀', title: '사원', manager: '', groups: [] };
  const n = await nac(users);
  const a = sqlite.createSqliteAdapter();
  try {
    const good = config({ HR_SYNC_URL: n.url, HR_SYNC_ROOT: 'items', HR_SYNC_API_TOKEN: 'dev-token' });
    await syncOnce({ cfg: good, db: a, log: () => {} });
    assert.strictEqual(q(a, 'SELECT COUNT(*) AS c FROM hr_employee WHERE active = 1')[0].c, 4);

    await assert.rejects(syncOnce({ cfg: config({ HR_SYNC_URL: n.url, HR_SYNC_ROOT: 'nothing_here', HR_SYNC_API_TOKEN: 'dev-token' }), db: a, log: () => {} }), /no list/);
    await assert.rejects(syncOnce({ cfg: config({ HR_SYNC_URL: n.url, HR_SYNC_ROOT: 'items', HR_SYNC_API_TOKEN: 'wrong' }), db: a, log: () => {} }), /401/);
    for (const k of Object.keys(users)) delete users[k]; // the API now answers with an empty list
    await assert.rejects(syncOnce({ cfg: good, db: a, log: () => {} }), /Nothing was changed/);
    assert.strictEqual(q(a, 'SELECT COUNT(*) AS c FROM hr_employee WHERE active = 1')[0].c, 4);
  } finally { a.close(); n.close(); }
});

test('HR sync: field mapping, status values, paging, duplicate and missing ids', async () => {
  const pages = [
    { data: { list: [{ id: 'E1', nm: 'A', dept: 'X', stat: 'ACTIVE' }, { id: 'E1', nm: 'dup', dept: 'Y', stat: 'ACTIVE' }] }, nextPage: '/p2' },
    { data: { list: [{ id: 'E2', nm: 'B', dept: 'Y', stat: 'RETIRED' }, { nm: 'no id' }] }, nextPage: null },
  ];
  const http = require('node:http');
  const srv = http.createServer((req, res) => { res.setHeader('content-type', 'application/json'); res.end(JSON.stringify(req.url === '/p2' ? pages[1] : pages[0])); });
  await new Promise((r) => srv.listen(0, '127.0.0.1', r));
  const rows = [];
  const fake = { knownCount: async () => 0, apply: async ({ records }) => { rows.push(...records); return { inserted: records.length, updated: 0, deactivated: 0 }; } };
  try {
    const cfg = config({
      HR_SYNC_URL: `http://127.0.0.1:${srv.address().port}/p1`, HR_SYNC_ROOT: 'data.list', HR_SYNC_NEXT: 'nextPage',
      HR_SYNC_FIELD_MAP: JSON.stringify({ employeeId: 'id', name: 'nm', department: 'dept', status: 'stat' }), HR_SYNC_ACTIVE_VALUES: 'ACTIVE',
    });
    const r = await syncOnce({ cfg, db: fake, log: () => {} });
    assert.deepStrictEqual([r.fetched, r.applied, r.skipped], [4, 2, 2]);
    assert.deepStrictEqual(rows.map((x) => [x.employeeId, x.name, x.department, x.active]), [['E1', 'A', 'X', true], ['E2', 'B', 'Y', false]]);
  } finally { srv.close(); }
  assert.throws(() => config({}), /HR_SYNC_URL/);
  assert.throws(() => config({ HR_SYNC_URL: 'x', HR_SYNC_FIELD_MAP: '{' }), /HR_SYNC_FIELD_MAP/);
});

test('HR sync from a DB view: same rules as REST (field map, leavers, safety stop)', { skip: !sqlite && 'needs node:sqlite' }, async () => {
  const { DatabaseSync } = require('node:sqlite');
  const { createSqliteViewReader } = require('./hr-sync/sqlite-view-reader');
  // the HR/NAC side: a table and the view they expose to us (Oracle-style upper-case columns)
  const src = new DatabaseSync(':memory:');
  src.exec(`CREATE TABLE emp (EMP_NO TEXT, EMP_NM TEXT, MAIL TEXT, DEPT_NM TEXT, POS_NM TEXT, MGR_NO TEXT, STAT_CD TEXT);
            CREATE VIEW HR_EMP_V AS SELECT * FROM emp;`);
  const add = src.prepare('INSERT INTO emp VALUES (?,?,?,?,?,?,?)');
  add.run('E1001', '홍길동', 'hong@corp.example', '개발팀', '과장', null, 'W');
  add.run('E1002', '김영희', 'kim@corp.example', '인사팀', '대리', 'E1001', 'W');
  add.run('E1003', '이철수', 'lee@corp.example', '영업팀', '사원', 'E1001', 'R'); // R = retired

  const reader = createSqliteViewReader(src);
  const a = sqlite.createSqliteAdapter();
  const log = () => {};
  try {
    const cfg = config({
      HR_SYNC_SOURCE: 'view', HR_SYNC_VIEW: 'HR_EMP_V', HR_SYNC_ACTIVE_VALUES: 'W',
      HR_SYNC_FIELD_MAP: JSON.stringify({ employeeId: 'EMP_NO', name: 'EMP_NM', email: 'MAIL', department: 'DEPT_NM', title: 'POS_NM', manager: 'MGR_NO', status: 'STAT_CD' }),
    });
    let r = await syncOnce({ cfg, db: a, reader, log });
    assert.deepStrictEqual([r.inserted, r.updated, r.deactivated], [3, 0, 0]);
    const rows = q(a, 'SELECT employee_id, department, manager_id, active FROM hr_employee ORDER BY employee_id');
    assert.deepStrictEqual(rows.map((x) => [x.employee_id, x.department, x.manager_id, x.active]),
      [['E1001', '개발팀', null, 1], ['E1002', '인사팀', 'E1001', 1], ['E1003', '영업팀', 'E1001', 0]]);

    src.exec("DELETE FROM emp WHERE EMP_NO = 'E1002'");
    r = await syncOnce({ cfg, db: a, reader, log });
    assert.strictEqual(r.deactivated, 1);

    src.exec('DELETE FROM emp'); // view suddenly empty (broken grant, wrong schema...) -> nothing changes
    await assert.rejects(syncOnce({ cfg, db: a, reader, log }), /Nothing was changed/);
    assert.strictEqual(q(a, 'SELECT COUNT(*) AS n FROM hr_employee WHERE active = 1')[0].n, 1);
  } finally { a.close(); src.close(); }
});

test('HR sync config: view source needs a safe view name, REST needs a URL', () => {
  assert.throws(() => config({ HR_SYNC_SOURCE: 'view' }), /HR_SYNC_VIEW/);
  assert.throws(() => config({ HR_SYNC_SOURCE: 'view', HR_SYNC_VIEW: 'emp; DROP TABLE x' }), /HR_SYNC_VIEW/);
  assert.strictEqual(config({ HR_SYNC_SOURCE: 'view', HR_SYNC_VIEW: 'HRADM.HR_EMP_V' }).view, 'HRADM.HR_EMP_V');
  assert.throws(() => config({}), /HR_SYNC_URL/);
  assert.throws(() => config({ HR_SYNC_SOURCE: 'ftp' }), /HR_SYNC_SOURCE/);
});
