// Minimal .env loader (no dependency, works on Windows). Variables already set in the environment win.
const fs = require('node:fs');
const path = require('node:path');

function parse(text) {
  const out = {};
  for (const raw of text.replace(/^\uFEFF/, '').split(/\r?\n/)) {
    const line = raw.trim();
    if (!line || line.startsWith('#')) continue;
    const m = line.match(/^(?:export\s+)?([A-Za-z_][A-Za-z0-9_]*)\s*=\s*(.*)$/);
    if (!m) continue;
    let v = m[2].trim();
    const q = v[0];
    if ((q === '"' || q === "'") && v.lastIndexOf(q) > 0) {
      v = v.slice(1, v.lastIndexOf(q)); // quoted: keep everything inside, including # and {}
    } else {
      v = v.replace(/\s+#.*$/, ''); // unquoted: drop trailing " # comment"
    }
    out[m[1]] = v;
  }
  return out;
}

function loadEnv(file = path.join(__dirname, '.env'), target = process.env) {
  if (!fs.existsSync(file)) return false;
  for (const [k, v] of Object.entries(parse(fs.readFileSync(file, 'utf8')))) {
    if (target[k] === undefined) target[k] = v;
  }
  return true;
}

module.exports = { loadEnv, parse };
