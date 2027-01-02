// Load test for failover (TP-28, ADR-003, docs/ops/failover.md).
// Run it with scripts/failover-test.sh, which kills a container during the run.
//
// Each virtual user loops over the 5 services through the gateway, as the admin (catalog: a search).
// Every answer is counted by service, status and X-Instance-Id (the replica that
// answered), so the results show the load balancing and what happened at the kill.
import http from 'k6/http';
import { check } from 'k6';
import { Counter } from 'k6/metrics';

const BASE_URL = __ENV.BASE_URL || 'http://host.docker.internal:8080';

const APIS = {
  users: '/api/users',
  travels: '/api/travels/ping',
  bookings: '/api/bookings/ping',
  'payment-methods': '/api/payment-methods/ping',
  // catalog has no ping route: a search (docs/contracts.md section 6). 200 even with no match.
  search: '/api/search/travels?q=sahara&size=5',
};

const answers = new Counter('answers');

export const options = {
  scenarios: {
    failover: {
      executor: 'constant-vus',
      vus: Number(__ENV.VUS || 6),
      duration: __ENV.DURATION || '60s',
    },
  },
  // The audit claim: no failed request while one replica dies.
  thresholds: { http_req_failed: ['rate==0'] },
  summaryTrendStats: ['avg', 'p(50)', 'p(95)', 'p(99)', 'max'],
};

export function setup() {
  if (!__ENV.ADMIN_PASSWORD) {
    throw new Error('ADMIN_PASSWORD is not set');
  }
  const res = http.post(
    `${BASE_URL}/api/auth/login`,
    JSON.stringify({ username: __ENV.ADMIN_USER || 'admin', password: __ENV.ADMIN_PASSWORD }),
    { headers: { 'Content-Type': 'application/json' }, tags: { api: 'login' } },
  );
  if (res.status !== 200) {
    throw new Error(`login failed with status ${res.status}`);
  }
  // Access tokens live 15 minutes: keep a run shorter than that.
  return { token: res.json('accessToken') };
}

export default function (data) {
  for (const [api, path] of Object.entries(APIS)) {
    const res = http.get(`${BASE_URL}${path}`, {
      headers: { Authorization: `Bearer ${data.token}` },
      tags: { api },
    });
    check(res, { [`${api} answers 200`]: (r) => r.status === 200 });
    answers.add(1, {
      api,
      status: String(res.status),
      instance: res.headers['X-Instance-Id'] || 'none',
    });
  }
}
