// Session store that keeps one JSON file per session, so logins survive a server restart.
// Single server instance only (several instances need a shared store such as Redis).
const fs = require('node:fs');
const path = require('node:path');
const session = require('express-session');

const SAFE_SID = /^[A-Za-z0-9_-]{8,128}$/; // express-session ids are URL-safe; anything else never touches the disk

class FileSessionStore extends session.Store {
  constructor({ dir, ttlMs = 8 * 3600 * 1000, cleanupMs = 10 * 60 * 1000 }) {
    super();
    this.dir = path.resolve(dir);
    this.ttlMs = ttlMs;
    fs.mkdirSync(this.dir, { recursive: true, mode: 0o700 });
    this.sweep();
    if (cleanupMs > 0) {
      this.timer = setInterval(() => this.sweep(), cleanupMs);
      this.timer.unref();
    }
  }

  file(sid) { return SAFE_SID.test(sid) ? path.join(this.dir, `${sid}.json`) : null; }

  expiry(sess) {
    const e = sess && sess.cookie && sess.cookie.expires;
    return e ? new Date(e).getTime() : Date.now() + this.ttlMs;
  }

  get(sid, cb) {
    const f = this.file(sid);
    if (!f) return cb(null, null);
    fs.readFile(f, 'utf8', (err, text) => {
      if (err) return cb(err.code === 'ENOENT' ? null : err, null);
      let rec;
      try { rec = JSON.parse(text); } catch { return this.destroy(sid, () => cb(null, null)); }
      if (rec.exp < Date.now()) return this.destroy(sid, () => cb(null, null));
      cb(null, rec.sess);
    });
  }

  set(sid, sess, cb = () => {}) {
    const f = this.file(sid);
    if (!f) return cb(new Error('invalid session id'));
    const tmp = `${f}.${process.pid}.tmp`;
    fs.writeFile(tmp, JSON.stringify({ exp: this.expiry(sess), sess }), { mode: 0o600 }, (err) => {
      if (err) return cb(err);
      fs.rename(tmp, f, cb); // atomic: readers never see half a file
    });
  }

  touch(sid, sess, cb) { this.set(sid, sess, cb); }

  destroy(sid, cb = () => {}) {
    const f = this.file(sid);
    if (!f) return cb(null);
    fs.unlink(f, (err) => cb(err && err.code !== 'ENOENT' ? err : null));
  }

  sweep() {
    let names = [];
    try { names = fs.readdirSync(this.dir); } catch { return; }
    for (const n of names) {
      const full = path.join(this.dir, n);
      try {
        if (n.endsWith('.tmp')) { if (Date.now() - fs.statSync(full).mtimeMs > 60000) fs.unlinkSync(full); continue; }
        if (!n.endsWith('.json')) continue;
        if (JSON.parse(fs.readFileSync(full, 'utf8')).exp < Date.now()) fs.unlinkSync(full);
      } catch { try { fs.unlinkSync(full); } catch { /* already gone */ } }
    }
  }

  close() { if (this.timer) clearInterval(this.timer); }
}

module.exports = { FileSessionStore };
