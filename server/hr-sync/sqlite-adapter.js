// Database adapter for SQLite (node:sqlite). It shows the table layout and the exact upsert / deactivate
// rules. For Oracle / MySQL / PostgreSQL / MSSQL write the same four statements with that database's driver.
const { DatabaseSync } = require('node:sqlite');

const SCHEMA = `
CREATE TABLE IF NOT EXISTS hr_employee (
  employee_id TEXT PRIMARY KEY,
  name        TEXT,
  email       TEXT,
  department  TEXT,
  title       TEXT,
  manager_id  TEXT,
  status      TEXT,
  active      INTEGER NOT NULL DEFAULT 1,
  synced_at   TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS ix_hr_employee_email ON hr_employee(email);`;

function createSqliteAdapter(file = ':memory:') {
  const db = new DatabaseSync(file);
  db.exec(SCHEMA);
  const upsert = db.prepare(`INSERT INTO hr_employee (employee_id, name, email, department, title, manager_id, status, active, synced_at)
    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
    ON CONFLICT(employee_id) DO UPDATE SET name=excluded.name, email=excluded.email, department=excluded.department,
      title=excluded.title, manager_id=excluded.manager_id, status=excluded.status, active=excluded.active, synced_at=excluded.synced_at`);
  return {
    raw: db,
    async knownCount() { return db.prepare('SELECT COUNT(*) AS n FROM hr_employee WHERE active = 1').get().n; },
    async apply({ records, seenIds }) {
      const now = new Date().toISOString();
      db.exec('BEGIN');
      try {
        const before = new Map(db.prepare('SELECT employee_id, name, email, department, title, manager_id, active FROM hr_employee').all().map((r) => [r.employee_id, r]));
        let inserted = 0; let updated = 0;
        for (const r of records) {
          const old = before.get(r.employeeId);
          const changed = !old || old.name !== r.name || old.email !== r.email || old.department !== r.department || old.title !== r.title || old.manager_id !== r.manager || old.active !== (r.active ? 1 : 0);
          if (!old) inserted++; else if (changed) updated++;
          upsert.run(r.employeeId, r.name, r.email, r.department, r.title, r.manager, r.status, r.active ? 1 : 0, now);
        }
        // Not in the list any more = left the company: keep the row (history, foreign keys) but mark inactive.
        const seen = new Set(seenIds);
        let deactivated = 0;
        for (const [id, row] of before) {
          if (!seen.has(id) && row.active === 1) { db.prepare('UPDATE hr_employee SET active = 0, synced_at = ? WHERE employee_id = ?').run(now, id); deactivated++; }
        }
        db.exec('COMMIT');
        return { inserted, updated, deactivated };
      } catch (e) {
        db.exec('ROLLBACK');
        throw e;
      }
    },
    close() { db.close(); },
  };
}

module.exports = { createSqliteAdapter, SCHEMA };
