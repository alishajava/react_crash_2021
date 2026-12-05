// DEV-ONLY mock NAC (Genians / Cisco ISE look-alike) to try HR enrichment without the real product.
//   npm run dev-nac     then in .env:   NAC_API_URL=http://127.0.0.1:9060/api/users/{id}   (generic JSON)
//                                  or:  NAC_PRESET=cisco-ise  NAC_BASE_URL=http://127.0.0.1:9060  NAC_API_USER=dev NAC_API_PASSWORD=dev
const http = require('node:http');

const USERS = {
  'hong@corp.example.com': { employeeId: 'E1001', department: '개발팀', title: '선임', manager: 'kim@corp.example.com', groups: ['employees', 'admins'] },
  'kim@corp.example.com': { employeeId: 'E1002', department: '인사팀', title: '팀장', manager: '', groups: ['employees', 'hr'] },
};

function createDevNac({ token = 'dev-token', user = 'dev', password = 'dev', users = USERS } = {}) {
  return http.createServer((req, res) => {
    const json = (code, body) => { res.writeHead(code, { 'content-type': 'application/json' }); res.end(JSON.stringify(body)); };
    const auth = req.headers.authorization || '';
    const basic = 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64');
    if (auth !== `Bearer ${token}` && auth !== basic) return json(401, { error: 'unauthorized' });
    const url = new URL(req.url, 'http://x');
    let m = /^\/api\/users\/(.+)$/.exec(url.pathname);
    if (m) {
      const u = users[decodeURIComponent(m[1])];
      return u ? json(200, u) : json(404, { error: 'not_found' });
    }
    m = /^\/ers\/config\/internaluser\/name\/(.+)$/.exec(url.pathname); // Cisco ISE ERS shape
    if (m) {
      const id = decodeURIComponent(m[1]);
      const u = Object.entries(users).find(([k]) => k === id || k.split('@')[0] === id);
      if (!u) return json(404, { ERSResponse: { messages: [{ title: 'Resource Not Found' }] } });
      const v = u[1];
      return json(200, {
        InternalUser: {
          name: id,
          customAttributes: { employeeId: v.employeeId, department: v.department, title: v.title, manager: v.manager },
          identityGroups: v.groups.join(','),
        },
      });
    }
    json(404, { error: 'not_found' });
  });
}

module.exports = { createDevNac, USERS };

if (require.main === module) {
  if (process.env.NODE_ENV === 'production') { console.error('dev-nac refuses to run in production.'); process.exit(1); }
  const port = Number(process.env.NAC_PORT || 9060);
  createDevNac().listen(port, '127.0.0.1', () => {
    console.log(`Dev NAC on http://127.0.0.1:${port}  (Bearer dev-token  or  Basic dev:dev)`);
    console.log(`Users: ${Object.keys(USERS).join(', ')}`);
  });
}
