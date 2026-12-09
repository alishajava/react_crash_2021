// HR sync: read employees from the HR source (REST API list, or a DB view the NAC/HR side opens to us)
// and copy them into the database tables that the
// business systems read. Run by a scheduler (Windows Task Scheduler / cron / --every). The SSO server itself
// never calls the HR system at login; it only says WHO logged in (employee number / email).
const FIELDS = ['employeeId', 'name', 'email', 'department', 'title', 'manager', 'status'];
const DEFAULT_MAP = { employeeId: 'employeeId', name: 'name', email: 'email', department: 'department', title: 'title', manager: 'manager', status: 'status' };

const getPath = (o, p) => String(p).split('.').reduce((x, k) => (x === null || x === undefined ? undefined : x[k]), o);

function config(env = process.env) {
  let map = { ...DEFAULT_MAP };
  if (env.HR_SYNC_FIELD_MAP) {
    try { map = { ...map, ...JSON.parse(env.HR_SYNC_FIELD_MAP) }; } catch { throw new Error('HR_SYNC_FIELD_MAP must be valid JSON'); }
  }
  const source = (env.HR_SYNC_SOURCE || 'rest').toLowerCase();
  if (source !== 'rest' && source !== 'view') throw new Error('HR_SYNC_SOURCE must be "rest" or "view"');
  if (source === 'rest' && !env.HR_SYNC_URL) throw new Error('HR_SYNC_URL is required (the REST endpoint that lists all employees)');
  const view = env.HR_SYNC_VIEW || '';
  if (source === 'view' && !/^[A-Za-z_][A-Za-z0-9_$#]*(\.[A-Za-z_][A-Za-z0-9_$#]*)?$/.test(view)) {
    throw new Error('HR_SYNC_VIEW must be a view name like HR_EMP_V or SCHEMA.HR_EMP_V');
  }
  return {
    source,
    view, // HR_SYNC_SOURCE=view: the view we SELECT from (read-only account)
    url: env.HR_SYNC_URL || '',
    root: env.HR_SYNC_ROOT || '', // dot path to the array in the response ("items", "data.list"); empty = response is the array
    next: env.HR_SYNC_NEXT || '', // dot path to the next-page URL, if the API pages its list
    map,
    activeValues: (env.HR_SYNC_ACTIVE_VALUES || '').split(',').map((s) => s.trim()).filter(Boolean), // status values meaning "employed"
    minRatio: Number(env.HR_SYNC_MIN_RATIO || 0.5), // refuse to deactivate when the API returns < 50% of known employees
    timeoutMs: Number(env.HR_SYNC_TIMEOUT_MS || 15000),
    maxPages: Number(env.HR_SYNC_MAX_PAGES || 200),
    headers() {
      const h = { Accept: 'application/json' };
      if (env.HR_SYNC_API_TOKEN) h.Authorization = `Bearer ${env.HR_SYNC_API_TOKEN}`;
      else if (env.HR_SYNC_API_USER) h.Authorization = `Basic ${Buffer.from(`${env.HR_SYNC_API_USER}:${env.HR_SYNC_API_PASSWORD || ''}`).toString('base64')}`;
      return h;
    },
  };
}

async function fetchAll(cfg) {
  const out = [];
  let url = cfg.url;
  for (let page = 0; url; page++) {
    if (page >= cfg.maxPages) throw new Error(`HR API has more than ${cfg.maxPages} pages (HR_SYNC_MAX_PAGES)`);
    const res = await fetch(url, { headers: cfg.headers(), signal: AbortSignal.timeout(cfg.timeoutMs) });
    if (!res.ok) throw new Error(`HR API responded ${res.status} for ${url}`);
    const body = await res.json();
    const items = cfg.root ? getPath(body, cfg.root) : body;
    if (!Array.isArray(items)) throw new Error(`HR API response has no list at "${cfg.root || '(top level)'}"`);
    out.push(...items);
    const next = cfg.next ? getPath(body, cfg.next) : '';
    url = next ? new URL(next, url).toString() : '';
  }
  return out;
}

function toRecord(raw, cfg) {
  const r = {};
  for (const f of FIELDS) {
    const v = getPath(raw, cfg.map[f]);
    r[f] = v === undefined || v === null || v === '' ? null : String(v);
  }
  if (!r.employeeId) return null; // the key is mandatory
  r.active = cfg.activeValues.length ? cfg.activeValues.includes(r.status) : true;
  return r;
}

/**
 * One sync run. `db` is the target adapter: knownCount(), apply({ records, seenIds }).
 * `reader` is the view-source adapter (readAll(view) -> rows) when HR_SYNC_SOURCE=view.
 * The same safety rules apply to both sources. Returns a summary.
 */
async function syncOnce({ cfg, db, reader, log = console.log }) {
  let raw;
  if (cfg.source === 'view') {
    if (!reader) throw new Error('HR_SYNC_SOURCE=view needs a view reader for your database');
    raw = await reader.readAll(cfg.view);
    if (!Array.isArray(raw)) throw new Error('view reader did not return a list');
  } else {
    raw = await fetchAll(cfg);
  }
  const records = []; const skipped = [];
  const seen = new Set();
  for (const item of raw) {
    const rec = toRecord(item, cfg);
    if (!rec || seen.has(rec.employeeId)) { skipped.push(rec ? rec.employeeId : '(no id)'); continue; }
    seen.add(rec.employeeId);
    records.push(rec);
  }
  // Safety: a broken API answer (empty list, error page parsed as empty) must not deactivate everybody.
  const known = await db.knownCount();
  if (known > 0 && records.length < known * cfg.minRatio) {
    throw new Error(`HR source returned ${records.length} employees but ${known} are known (< ${Math.round(cfg.minRatio * 100)}%). Nothing was changed.`);
  }
  if (records.length === 0) throw new Error('HR source returned no usable employees. Nothing was changed.');
  const result = await db.apply({ records, seenIds: [...seen] });
  const summary = { fetched: raw.length, applied: records.length, skipped: skipped.length, ...result };
  log(`[hr-sync] ${JSON.stringify(summary)}`);
  return summary;
}

module.exports = { config, syncOnce, fetchAll, toRecord };
