// Tiny DEV-ONLY SAML IdP: pick a user, get a signed SAML response posted to the SP's ACS.
// There is no password check. Never expose it, never point a real SP at it.
const http = require('node:http');
const zlib = require('node:zlib');

// The AuthnRequest ID (HTTP-Redirect binding: deflated + base64). Echoed back as InResponseTo.
function requestId(samlRequest) {
  try {
    const xml = zlib.inflateRawSync(Buffer.from(samlRequest, 'base64')).toString('utf8');
    const m = /<(?:\w+:)?AuthnRequest[^>]*\sID="([^"]+)"/.exec(xml);
    return m && /^[\w.-]+$/.test(m[1]) ? m[1] : '';
  } catch { return ''; }
}

const esc = (s) => String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
const page = (body) =>
  `<!doctype html><html><head><meta charset="utf-8"><title>Dev IdP</title>
<style>body{font:16px system-ui;max-width:560px;margin:40px auto;padding:0 16px}button{display:block;width:100%;margin:8px 0;padding:12px;font:inherit;cursor:pointer;text-align:left}.warn{background:#fff3cd;padding:8px 12px;border-radius:6px}</style>
</head><body>${body}</body></html>`;

function createDevIdpServer({ signer, users, acsUrl, audience }) {
  return http.createServer((req, res) => {
    const url = new URL(req.url, 'http://localhost');
    const send = (code, html) => { res.writeHead(code, { 'content-type': 'text/html; charset=utf-8', 'cache-control': 'no-store' }); res.end(html); };

    if (req.method === 'GET' && url.pathname === '/sso') {
      const buttons = users.map((u, i) => `<button name="user" value="${i}">${esc(u.label || u.email)}<br><small>${esc(u.email)}</small></button>`).join('');
      return send(200, page(`<h1>Dev IdP</h1><p class="warn">개발용 가짜 로그인입니다. 비밀번호 확인 없이 사용자를 고릅니다.</p><p>로그인할 사용자를 선택하세요:</p><form method="post" action="/login"><input type="hidden" name="irt" value="${esc(requestId(url.searchParams.get('SAMLRequest') || ''))}">${buttons}</form>`));
    }

    if (req.method === 'POST' && url.pathname === '/login') {
      let body = '';
      req.on('data', (c) => { body += c; if (body.length > 10000) req.destroy(); });
      req.on('end', () => {
        const form = new URLSearchParams(body);
        const u = users[Number(form.get('user'))];
        const irt = /^[\w.-]+$/.test(form.get('irt') || '') ? form.get('irt') : undefined;
        if (!u) return send(400, page('<p>알 수 없는 사용자입니다.</p>'));
        const { label, email, ...attrs } = u;
        const saml = signer.signedResponse({ nameID: email, attrs: { email, ...attrs }, audience, acsUrl, inResponseTo: irt });
        // ACS URL comes from config, never from the request.
        send(200, page(`<p>로그인 중…</p><form method="post" action="${esc(acsUrl)}"><input type="hidden" name="SAMLResponse" value="${saml}"><noscript><button>계속</button></noscript></form><script>document.forms[0].submit()</script>`));
      });
      return;
    }

    if (url.pathname === '/') return send(200, page('<h1>Dev IdP</h1><p>SSO URL: <code>/sso</code></p>'));
    send(404, page('<p>Not found</p>'));
  });
}

module.exports = { createDevIdpServer };
