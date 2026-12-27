# @arguslog/e2e

End-to-end Playwright suite for the Arguslog dashboard and landing page. Runs locally
against `make demo` or any self-hosted Arguslog stack.

**URLs.** A non-local target is named by four variables.

| Surface   | Variable                    |
| --------- | --------------------------- |
| Dashboard | `ARGUSLOG_E2E_BASE_URL`     |
| API       | `ARGUSLOG_E2E_API_URL`      |
| Ingest    | `ARGUSLOG_E2E_INGEST_URL`   |
| Keycloak  | `ARGUSLOG_E2E_KEYCLOAK_URL` |

With a local dashboard (`localhost` or `127.0.0.1`), unset variables default to
`http://localhost:5173` (dashboard), `http://localhost:8081` (API),
`http://localhost:8080` (ingest) and `http://localhost:8180` (Keycloak). The landing
page defaults to `http://localhost:5174`; `ARGUSLOG_E2E_LANDING_URL` overrides it.

---

## What this suite covers

**Happy paths only** — error / validation / permission-denied coverage lives in the
unit suite (`apps/web/src/__tests__/`). This suite proves the primary user flows work
end-to-end against a real backend.

- **Landing** (`tests/landing/`, 5 specs): hero CTA, platforms catalog API, status
  page, header CTAs, theme toggle.
- **Auth** (`tests/auth/`, 1 spec): unauthenticated visit redirects to Keycloak.
- **Dashboard** (`tests/dashboard/`, 14 specs): one spec per route — onboarding,
  orgs landing, projects, issues, issue detail, Connect screen (DSN/PAT + test
  event), keys, releases, alert rules, alert destinations, members, tokens, admin,
  cross-cutting navigation smoke.

Every authenticated test creates a fresh org (and optionally project + DSN) named
`e2e-<run-id>-<hash>`, runs against that isolated data, then `DELETE`s the org on
teardown (cascades to projects, DSNs, alert rules, releases, members).

---

## Running locally

### Against `make demo` (full local stack)

```bash
# Terminal 1: bring the stack up
make demo

# Terminal 2: mint a PAT for the demo user (or any local user) via the
# dashboard's /me/tokens UI, then:
export ARGUSLOG_E2E_RUNNER_PAT=<arglog_pat_…>
cd e2e
pnpm test:local
```

---

## One-time setup

**Just one thing**: mint a long-lived PAT for the E2E user and export its plaintext as
`ARGUSLOG_E2E_RUNNER_PAT`. The auth fixture seeds an OIDC user blob into
the page's `localStorage` where `access_token` is the PAT plaintext — the dashboard
treats the user as signed in, and every API call ships the PAT as `Authorization:
Bearer …`, which the backend's `PatAuthenticationFetcher` resolves to the PAT owner's identity.

No Keycloak seed client, no separate test user with a password, no OIDC password
grant. The PAT-owner IS the E2E test user.

### Mint the PAT

Sign in to the dashboard (`http://localhost:5173/me/tokens` on the local stack) as
whoever you want the E2E test user to be.

Any regular account is fine — does not need platform-admin. Mint a PAT named
`e2e-runner-permanent` with these scopes:

- `orgs:read`, `orgs:write`
- `projects:read`, `projects:write`
- `keys:read`, `keys:write`
- `releases:read`, `releases:write`
- `issues:read`, `events:read`
- `members:read`, `members:write`
- `alerts:read`, `alerts:write`
- `tokens:read`, `tokens:write`

Copy the plaintext once (it's only shown once).

---

## Cleanup integrity

Every authenticated spec uses the `seededOrg` / `seededProject` / `seededDsn` fixtures
which create unique orgs (`e2e-<runId>-<hash>`) and delete them in teardown. The
cascade deletes everything scoped under the org.

**If a spec is killed mid-teardown** (worker timeout, etc.) the orphan org stays until
the next run, when `lib/globalSetup.ts` deletes the runner's `e2e-*` orgs before any spec.
Manual sweep:

```bash
# Lists e2e-* orgs older than 1h that are stale.
curl -sH "Authorization: Bearer $ARGUSLOG_E2E_RUNNER_PAT" \
  "${ARGUSLOG_E2E_API_URL:-http://localhost:8081}/api/v1/orgs" \
  | jq -r '.[] | select(.slug | startswith("e2e-")) | select(.createdAt < (now - 3600 | strftime("%Y-%m-%dT%H:%M:%SZ"))) | .id'

# Delete them
for id in $(...command above...); do
  curl -X DELETE -H "Authorization: Bearer $ARGUSLOG_E2E_RUNNER_PAT" \
    "${ARGUSLOG_E2E_API_URL:-http://localhost:8081}/api/v1/orgs/${id}"
done
```

---

## Adding a new spec

1. Pick the right directory: `tests/landing/` for the landing page, `tests/dashboard/`
   for authenticated routes, `tests/auth/` for sign-in flow tests.
2. Import from `../../fixtures/index.js` for authenticated specs (gives you
   `authedPage` + `seededOrg|Project|Dsn` fixtures with auto-cleanup).
3. Use Page Objects from `../../pages/` rather than raw selectors — keeps the suite
   robust to copy / DOM tweaks.
4. Happy paths only. No error / validation coverage in this suite.
5. Run `pnpm typecheck` + `pnpm lint` before committing.

---

## Why PAT-as-OIDC-token (and not real Keycloak login)?

- The dashboard's API client (`apps/web/src/api/client.ts`) just reads
  `useAuthStore.accessToken` and sends it as `Authorization: Bearer …`.
- The backend's `PatAuthenticationFetcher` handles
  `Bearer arglog_pat_*` strings as Personal Access Tokens, alongside regular
  OIDC JWTs. So a PAT in the access_token slot Just Works.
- `oidc-client-ts`'s `WebStorageStateStore` only reads the user blob — it
  doesn't re-validate the access_token signature on every load. As long as
  `expires_at` is in the future, the user is "valid".
- Therefore: seed an OIDC user blob with `access_token = <PAT>` +
  `expires_at = far_future`, and the dashboard treats the user as signed in
  with no Keycloak roundtrip. The PAT is the E2E test user's identity for
  every request the dashboard makes.

Net effect: a single PAT secret replaces what would otherwise be a Keycloak
seed client + a test user + an OIDC password-grant flow + token-refresh
plumbing.

---

## What this suite deliberately doesn't cover

- **Cross-browser** — Chromium only. Firefox/WebKit add ~15min of CI; the
  user-visible Mantine + React rendering doesn't differ enough to justify it yet.
- **Mobile viewports** — desktop-first product, no mobile coverage.
- **Visual regression / pixel diffing** — out of scope.
- **Performance budgets** — Lighthouse / web-vitals belongs in a separate workflow.
- **Negative paths** — validation errors, permission denials, network failures.
  Covered by unit tests.
- **Browser-extension flows** — see `apps/browser-extension/playwright.config.ts`
  for the sidepanel extension's own E2E suite.
