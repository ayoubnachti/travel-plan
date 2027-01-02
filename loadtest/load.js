// Load test (TP-109, audit: "high traffic, actions under 5 seconds").
// Run it with scripts/load-test.sh.
//
// Reads only, apart from the logins: no booking, payment, feedback or republish.
// setup() logs in once per role (a demo traveler, a demo manager, the admin). Then virtual users
// ramp up to VUS, hold, and ramp down. One scenario per role; each user waits about 1 s between actions:
//   travelers (7 in 10): upcoming travels, one travel's details, search, autocomplete,
//                        recommendations, My trips
//   managers  (2 in 10, at least 1): own travels, statistics
//   admins    (1 in 10, at least 1): users, statistics
// Next to it, one login per second (its own "login" action).
//
// Every request has an "action" tag and a fixed "name" tag (so a path with an id is one metric,
// not one per URL). Thresholds: no failed request and every request under 5 s, per action.
// The summary shows, per action: requests, failed, p50, p95, p99 and max.
import http from 'k6/http';
import { check, sleep } from 'k6';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';
const VUS = Number(__ENV.VUS || 50);
const RAMP = Number(__ENV.RAMP || 60); // seconds
const HOLD = Number(__ENV.HOLD || 180); // seconds
const RAMP_DOWN = Number(__ENV.RAMP_DOWN || 30); // seconds
const LOGIN_RATE = Number(__ENV.LOGIN_RATE || 1); // logins per second
const RESULT = __ENV.RESULT_NAME || 'load';

const USERS = {
  traveler: __ENV.TRAVELER_USER || 'demo.traveler.one',
  manager: __ENV.MANAGER_USER || 'demo.manager.one',
  admin: __ENV.ADMIN_USER || 'admin',
  // The login action uses another traveler, so it never touches the session of the one above.
  login: __ENV.LOGIN_USER || 'demo.traveler.two',
};

const SEARCHES = ['sahara', 'desert', 'atlas', 'coast', 'fes'];
const SUGGESTS = ['sa', 'de', 'at', 'co', 'fe'];

// action -> fixed name tag (docs/contracts.md). The real URL is built in the functions below.
const ACTIONS = {
  upcoming: '/api/travels/upcoming',
  'travel-details': '/api/travels/{id}',
  search: '/api/search/travels',
  autocomplete: '/api/search/suggest',
  recommendations: '/api/recommendations',
  'my-trips': '/api/bookings/me',
  'manager-travels': '/api/travels?managerId={id}',
  'manager-stats': '/api/stats/managers/me',
  'admin-users': '/api/users',
  'admin-stats': '/api/stats/admin',
  login: '/api/auth/login',
};

const thresholds = {
  http_req_failed: ['rate==0'],
  http_req_duration: ['max<5000'],
};
for (const action of Object.keys(ACTIONS)) {
  // A threshold per action also makes k6 keep the numbers per action for the summary.
  thresholds[`http_req_duration{action:${action}}`] = ['max<5000'];
  thresholds[`http_req_failed{action:${action}}`] = ['rate==0'];
}

const total = RAMP + HOLD + RAMP_DOWN;

// One scenario per role, so the mix doesn't depend on VU numbers (the login scenario takes some).
// 1 in 10 admin, 2 in 10 managers, the rest travelers; at least 1 of each.
const ADMIN_VUS = Math.max(1, Math.round(VUS * 0.1));
const MANAGER_VUS = Math.max(1, Math.round(VUS * 0.2));
const TRAVELER_VUS = Math.max(1, VUS - ADMIN_VUS - MANAGER_VUS);

function ramp(exec, target) {
  return {
    executor: 'ramping-vus',
    exec,
    startVUs: 0,
    stages: [
      { duration: `${RAMP}s`, target },
      { duration: `${HOLD}s`, target },
      { duration: `${RAMP_DOWN}s`, target: 0 },
    ],
    gracefulRampDown: '10s',
  };
}

export const options = {
  scenarios: {
    travelers: ramp('traveler', TRAVELER_VUS),
    managers: ramp('manager', MANAGER_VUS),
    admins: ramp('admin', ADMIN_VUS),
    logins: {
      executor: 'constant-arrival-rate',
      exec: 'login',
      rate: LOGIN_RATE,
      timeUnit: '1s',
      duration: `${total}s`,
      preAllocatedVUs: 2,
      maxVUs: 10,
    },
  },
  thresholds,
  summaryTrendStats: ['med', 'p(95)', 'p(99)', 'max'],
  // Access tokens live 15 minutes: scripts/load-test.sh refuses a run longer than 10.
  setupTimeout: '60s',
};

function jsonHeaders(token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers.Authorization = `Bearer ${token}`;
  return headers;
}

function postLogin(username, password, action) {
  return http.post(`${BASE_URL}/api/auth/login`, JSON.stringify({ username, password }), {
    headers: jsonHeaders(),
    tags: { action, name: ACTIONS.login },
  });
}

// Logs in during setup. Never logs the password: only the user name and the status.
function setupLogin(role, password) {
  const username = USERS[role];
  const res = postLogin(username, password, 'setup');
  if (res.status !== 200) {
    throw new Error(`LOGIN FAILED: ${role} "${username}" got status ${res.status} from ${BASE_URL}`);
  }
  return res.json('accessToken');
}

export function setup() {
  if (!__ENV.DEMO_USER_PASSWORD || !__ENV.ADMIN_PASSWORD) {
    throw new Error('DEMO_USER_PASSWORD and ADMIN_PASSWORD must both be set');
  }
  const tokens = {
    traveler: setupLogin('traveler', __ENV.DEMO_USER_PASSWORD),
    manager: setupLogin('manager', __ENV.DEMO_USER_PASSWORD),
    admin: setupLogin('admin', __ENV.ADMIN_PASSWORD),
  };

  const me = http.get(`${BASE_URL}/api/users/me`, {
    headers: jsonHeaders(tokens.manager),
    tags: { action: 'setup', name: '/api/users/me' },
  });
  if (me.status !== 200) throw new Error(`GET /api/users/me as the manager: status ${me.status}`);

  const upcoming = http.get(`${BASE_URL}/api/travels/upcoming?page=0&size=1`, {
    headers: jsonHeaders(tokens.traveler),
    tags: { action: 'setup', name: ACTIONS.upcoming },
  });
  const travelId = upcoming.status === 200 ? upcoming.json('content.0.id') : null;
  if (!travelId) {
    throw new Error(`no upcoming travel to open (status ${upcoming.status}): add demo data first`);
  }
  return { tokens, managerId: me.json('id'), travelId };
}

function get(action, path, token) {
  const res = http.get(`${BASE_URL}${path}`, {
    headers: jsonHeaders(token),
    tags: { action, name: ACTIONS[action] },
  });
  check(res, { [`${action} answers 200`]: (r) => r.status === 200 }, { action });
  sleep(1);
  return res;
}

function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

export function traveler(data) {
  const t = data.tokens.traveler;
  get('upcoming', '/api/travels/upcoming?page=0&size=20', t);
  get('travel-details', `/api/travels/${data.travelId}`, t);
  get('search', `/api/search/travels?q=${pick(SEARCHES)}&page=0&size=20`, t);
  get('autocomplete', `/api/search/suggest?q=${pick(SUGGESTS)}`, t);
  get('recommendations', '/api/recommendations', t);
  get('my-trips', '/api/bookings/me', t);
}

export function manager(data) {
  const t = data.tokens.manager;
  get('manager-travels', `/api/travels?managerId=${data.managerId}`, t);
  get('manager-stats', '/api/stats/managers/me', t);
}

export function admin(data) {
  const t = data.tokens.admin;
  get('admin-users', '/api/users', t);
  get('admin-stats', '/api/stats/admin', t);
}

export function login() {
  const res = postLogin(USERS.login, __ENV.DEMO_USER_PASSWORD, 'login');
  check(res, { 'login answers 200': (r) => r.status === 200 }, { action: 'login' });
}

// ---- summary: one line per action, then the thresholds ----

function fmt(ms) {
  if (ms === undefined || ms === null) return '-';
  return ms >= 1000 ? `${(ms / 1000).toFixed(2)} s` : `${Math.round(ms)} ms`;
}

function pad(s, n) {
  s = String(s);
  return s.length >= n ? s : s + ' '.repeat(n - s.length);
}

function lpad(s, n) {
  s = String(s);
  return s.length >= n ? s : ' '.repeat(n - s.length) + s;
}

export function handleSummary(data) {
  // setup_data holds the access tokens: never write them to a file.
  delete data.setup_data;
  const m = data.metrics;
  const lines = [];
  const cols = ['action', 'requests', 'failed', 'p50', 'p95', 'p99', 'max', 'result'];
  const widths = [17, 9, 7, 8, 8, 8, 8, 6];
  const row = (v) => v.map((x, i) => (i === 0 ? pad(x, widths[i]) : lpad(x, widths[i]))).join(' ');
  lines.push('## Per action');
  lines.push('');
  lines.push(row(cols));
  let allOk = true;
  for (const action of Object.keys(ACTIONS)) {
    const d = m[`http_req_duration{action:${action}}`];
    const f = m[`http_req_failed{action:${action}}`];
    const v = d ? d.values : {};
    const fails = f ? f.values.passes : 0; // http_req_failed counts a failed request as a "pass"
    const count = f ? f.values.passes + f.values.fails : 0;
    const ok = [d, f].every((x) => !x || Object.values(x.thresholds || {}).every((t) => t.ok));
    allOk = allOk && ok;
    lines.push(
      row([action, count, fails, fmt(v.med), fmt(v['p(95)']), fmt(v['p(99)']), fmt(v.max), ok ? 'ok' : 'FAILED']),
    );
  }
  const all = m.http_req_duration ? m.http_req_duration.values : {};
  const allFailed = m.http_req_failed ? m.http_req_failed.values : { passes: 0, fails: 0 };
  lines.push(
    row([
      'all (with setup)',
      allFailed.passes + allFailed.fails,
      allFailed.passes,
      fmt(all.med),
      fmt(all['p(95)']),
      fmt(all['p(99)']),
      fmt(all.max),
      '',
    ]),
  );
  lines.push('');
  lines.push('## Thresholds');
  lines.push('');
  const results = [];
  for (const [name, metric] of Object.entries(m)) {
    for (const [expr, t] of Object.entries(metric.thresholds || {})) {
      if (!t.ok) allOk = false;
      results.push(`${t.ok ? 'ok    ' : 'FAILED'} ${name} ${expr}`);
    }
  }
  lines.push(...results.sort((a, b) => a.slice(7).localeCompare(b.slice(7))));
  lines.push('');
  const iters = m.iterations ? m.iterations.values.count : 0;
  const reqRate = m.http_reqs ? m.http_reqs.values.rate.toFixed(1) : '0';
  lines.push(`Iterations: ${iters}. Requests per second: ${reqRate}.`);
  lines.push(`Result: ${allOk ? 'every threshold passed' : 'AT LEAST ONE THRESHOLD FAILED'}`);
  const text = `${lines.join('\n')}\n`;
  return {
    stdout: `\n${text}`,
    [`/work/results/${RESULT}.summary.txt`]: text,
    [`/work/results/${RESULT}.summary.json`]: JSON.stringify(data, null, 2),
  };
}
