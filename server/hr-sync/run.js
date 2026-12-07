// node hr-sync/run.js            run once (use with Windows Task Scheduler / cron)
// node hr-sync/run.js --every 60 run now and then every 60 minutes (keeps running)
require('../load-env').loadEnv();
const { config, syncOnce } = require('./sync');
const { createSqliteAdapter } = require('./sqlite-adapter');

const cfg = config();
const adapter = process.env.HR_SYNC_DB === 'sqlite' || !process.env.HR_SYNC_DB
  ? createSqliteAdapter(process.env.HR_SYNC_SQLITE_FILE || 'hr.db')
  : (() => { throw new Error(`HR_SYNC_DB=${process.env.HR_SYNC_DB} has no adapter yet. Write one like hr-sync/sqlite-adapter.js for your database.`); })();

const everyIdx = process.argv.indexOf('--every');
const everyMin = everyIdx > 0 ? Number(process.argv[everyIdx + 1]) : 0;

async function once() {
  try { await syncOnce({ cfg, db: adapter }); return true; } catch (e) { console.error(`[hr-sync] FAILED: ${e.message}`); return false; }
}

(async () => {
  const ok = await once();
  if (!everyMin) { adapter.close(); process.exit(ok ? 0 : 1); }
  const t = setInterval(once, everyMin * 60000);
  const stop = () => { clearInterval(t); adapter.close(); process.exit(0); };
  process.on('SIGINT', stop); process.on('SIGTERM', stop);
})();
