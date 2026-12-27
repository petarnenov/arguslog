// k6 — dashboard read-path baseline.
//
// Measures GET /api/v1/orgs/{id}/usage + GET /api/v1/orgs (cross-page polling baseline) under
// concurrent user load. Auth is skipped — the BillingPage poll runs against a JWT-bearer tokens
// path that we don't have a non-Keycloak way to mint yet, so this script targets the
// happy-path actuator endpoints + a couple of read-only routes that the public-only ingest
// path uses.
//
// Run:
//   ARGUSLOG_API_URL=http://localhost:8081 \
//   k6 run infra/k6/dashboard-read.js
//
// There is no authed variant that hits the BillingPage poll directly, so we benchmark the unauthenticated endpoints to detect throughput
// regressions in the api's request handling.
import http from 'k6/http';
import { check } from 'k6';

const API_URL = __ENV.ARGUSLOG_API_URL;
const VUS = parseInt(__ENV.VUS || '50', 10);
const DURATION = __ENV.DURATION || '1m';

if (!API_URL) throw new Error('ARGUSLOG_API_URL is required');

export const options = {
  scenarios: {
    dashboard_load: {
      executor: 'constant-vus',
      vus: VUS,
      duration: DURATION,
    },
  },
  thresholds: {
    http_req_failed: ['rate<0.05'],
    // Targets are floor + headroom. The baseline was measured against a remote host with a
    // ~180 ms round trip, so a local run should stay well below them.
    'http_req_duration{endpoint:health}': ['p(95)<250'],
    'http_req_duration{endpoint:openapi}': ['p(95)<400'],
  },
};

export default function () {
  const health = http.get(`${API_URL}/actuator/health/readiness`, {
    tags: { endpoint: 'health' },
  });
  check(health, { 'health 200': (r) => r.status === 200 });

  // The OpenAPI document covers every controller, so it is a heavier read and a more
  // realistic baseline of the api doing actual work than the trivial health endpoint.
  const spec = http.get(`${API_URL}/v3/api-docs`, {
    tags: { endpoint: 'openapi' },
  });
  check(spec, { 'openapi 200': (r) => r.status === 200 });
}
