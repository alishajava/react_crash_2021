// DEV-ONLY mock NAC to try HR enrichment / HR sync without the real product. Three shapes:
//   generic REST  : GET /api/users, /api/users/{id}             (Bearer dev-token or Basic dev:dev)
//   Cisco ISE ERS : GET /ers/config/internaluser/name/{id}       (Bearer dev-token or Basic dev:dev)
//   "/mc2/rest"   : GET /mc2/rest/users?page=&pageSize=, /mc2/rest/users/{userId}   (?apiKey=dev-api-key)
//                   NAC products whose REST API lives under /mc2/rest (port 8443, API key in the query string,
//                   user fields user_id, user_name, user_dept, user_position, user_email, user_status ...).
//                   The LIST response shape is NOT in the public spec ("Map"): this mock answers
//                   { total, page, pageSize, result: [...] } - check the real device and set the root accordingly.
//                   user_status 1 = in use, 0 = not in use is also an assumption of this mock.
//   npm run dev-nac     then in .env:   NAC_API_URL=http://127.0.0.1:9060/api/users/{id}   (generic JSON)
//                                  or:  NAC_PRESET=cisco-ise  NAC_BASE_URL=http://127.0.0.1:9060  NAC_API_USER=dev NAC_API_PASSWORD=dev
//                                  or:  NAC_PRESET=nac-mc2    NAC_BASE_URL=http://127.0.0.1:9060  NAC_API_KEY=dev-api-key
const http = require('node:http');

const USERS = {
  'hong@corp.example': { name: '홍길동', employeeId: 'E1001', department: '개발팀', title: '선임', manager: 'kim@corp.example', groups: ['employees', 'admins'] },
  'kim@corp.example': { name: '김영희', employeeId: 'E1002', department: '인사팀', title: '팀장', manager: '', groups: ['employees', 'hr'] },
};

// "/mc2/rest" user records (UserVo field names from the public spec). E1003 has left (user_status 0).
const MC2_USERS = [
  { user_id: 'E1001', user_name: '홍길동', user_email: 'hong@corp.example', user_dept: '개발팀', user_position: '선임', user_status: 1, user_company: '본사', user_custom01: 'E1002' },
  { user_id: 'E1002', user_name: '김영희', user_email: 'kim@corp.example', user_dept: '인사팀', user_position: '팀장', user_status: 1, user_company: '본사', user_custom01: '' },
  { user_id: 'E1003', user_name: '이퇴사', user_email: 'lee@corp.example', user_dept: '영업팀', user_position: '사원', user_status: 0, user_company: '본사', user_custom01: 'E1002' },
  { user_id: 'E1004', user_name: '박보안', user_email: 'park@corp.example', user_dept: '정보보안팀', user_position: '책임', user_status: 1, user_company: '본사', user_custom01: 'E1002' },
  { user_id: 'E1005', user_name: '최운영', user_email: 'choi@corp.example', user_dept: '인프라팀', user_position: '선임', user_status: 1, user_company: '본사', user_custom01: 'E1004' },
];

function mc2(url, users, apiKey, json) {
  if (url.searchParams.get('apiKey') !== apiKey) return json(401, { error: 'Unauthorized' });
  if (url.pathname === '/mc2/rest/users') {
    const page = Math.max(1, Number(url.searchParams.get('page') || 1));
    const size = Math.max(1, Number(url.searchParams.get('pageSize') || 30)); // spec default 30
    return json(200, { total: users.length, page, pageSize: size, result: users.slice((page - 1) * size, page * size) });
  }
  const m = /^\/mc2\/rest\/users\/([^/]+)$/.exec(url.pathname);
  if (m) {
    const u = users.find((x) => x.user_id === decodeURIComponent(m[1]));
    return u ? json(200, u) : json(404, { error: 'Not Found' });
  }
  return json(404, { error: 'Not Found' });
}

function createDevNac({ token = 'dev-token', user = 'dev', password = 'dev', users = USERS, apiKey = 'dev-api-key', mc2Users = MC2_USERS } = {}) {
  return http.createServer((req, res) => {
    const json = (code, body) => { res.writeHead(code, { 'content-type': 'application/json;charset=UTF-8' }); res.end(JSON.stringify(body)); };
    if (req.url.startsWith('/mc2/rest/')) return mc2(new URL(req.url, 'http://x'), mc2Users, apiKey, json); // API key, not headers
    const auth = req.headers.authorization || '';
    const basic = 'Basic ' + Buffer.from(`${user}:${password}`).toString('base64');
    if (auth !== `Bearer ${token}` && auth !== basic) return json(401, { error: 'unauthorized' });
    const url = new URL(req.url, 'http://x');
    if (url.pathname === '/api/users') { // full list (for the HR sync scheduler): { items: [...] }
      return json(200, { items: Object.entries(users).map(([email, v]) => ({ email, ...v })) });
    }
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

module.exports = { createDevNac, USERS, MC2_USERS };

if (require.main === module) {
  if (process.env.NODE_ENV === 'production') { console.error('dev-nac refuses to run in production.'); process.exit(1); }
  const port = Number(process.env.NAC_PORT || 9060);
  createDevNac().listen(port, '127.0.0.1', () => {
    console.log(`Dev NAC on http://127.0.0.1:${port}  (Bearer dev-token  or  Basic dev:dev;  /mc2/rest/... ?apiKey=dev-api-key)`);
    console.log(`Users: ${Object.keys(USERS).join(', ')}`);
  });
}
