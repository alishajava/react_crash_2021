// View-source reader for SQLite (demo / tests). It shows the contract a real reader must keep:
//   readAll(viewName) -> array of row objects (column name -> value), read-only, the whole view at once.
// For Oracle / MSSQL / MySQL / PostgreSQL do the same SELECT with that driver and a READ-ONLY account.
// Column names: Oracle returns UPPER_CASE names - write HR_SYNC_FIELD_MAP with the names the driver returns.
const { DatabaseSync } = require('node:sqlite');

function createSqliteViewReader(fileOrDb) {
  const db = typeof fileOrDb === 'string' ? new DatabaseSync(fileOrDb, { readOnly: true }) : fileOrDb;
  return {
    async readAll(view) {
      // view name is validated by config(); quote each part as an identifier anyway
      const name = view.split('.').map((p) => `"${p.replace(/"/g, '""')}"`).join('.');
      return db.prepare(`SELECT * FROM ${name}`).all();
    },
    close() { if (typeof fileOrDb === 'string') db.close(); },
  };
}

module.exports = { createSqliteViewReader };
