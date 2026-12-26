# arguslog stack reference

Verified from repository files on 2026-12-26 at `f4976a7`. Recheck `AGENTS.md`, `CONTRIBUTING.md`,
`.github/copilot-instructions.md`, `package.json`, `settings.gradle.kts`, `gradle/libs.versions.toml` and
`.github/workflows/` when they change. Where this sheet and `AGENTS.md` or `CONTRIBUTING.md` disagree, those
documents win; where a document and the code disagree, the code is listed under "Known contradictions".

## Repository and architecture

- Arguslog: a multi-tenant error tracking platform in a polyglot monorepo. pnpm workspaces with Turbo for
  TypeScript, Gradle for Java, uv for Python. Remote: `github.com/petarnenov/arguslog`.
- Java projects (`settings.gradle.kts`; base package `org.arguslog.<service>`):

| Gradle project                                            | Role                                                                                                              |
| --------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------- |
| `:services:ingest`                                        | public event intake: DSN authentication, quota and rate limits, writes to Redis Streams (port 8080)               |
| `:services:api`                                           | authenticated REST/admin surface; the only owner of Flyway migrations and `services/api/openapi.json` (port 8081) |
| `:services:worker`                                        | Redis Streams consumer: scrub, fingerprint, persist, symbolicate, alert, retention and tier expiry (port 8082)    |
| `:java-sdk`                                               | published Java SDK (Maven Central)                                                                                |
| `:lib:crypto-aes-gcm`, `:lib:plan-tier`, `:lib:r2-config` | shared Java libraries                                                                                             |

- `services/keycloak` is a Docker image (realm template, theme), not a Gradle project.
- TypeScript workspaces (`pnpm-workspace.yaml`):

| Package                       | Directory                | Role                                                                                 |
| ----------------------------- | ------------------------ | ------------------------------------------------------------------------------------ |
| `@arguslog/web`               | `apps/web`               | authenticated dashboard SPA (React, Mantine, TanStack Query)                         |
| `@arguslog/landing`           | `apps/landing`           | separate marketing SPA (Vite, Mantine)                                               |
| `@arguslog/browser-extension` | `apps/browser-extension` | MV3 browser extension (WXT)                                                          |
| `@arguslog/sdk-*`             | `packages/sdk-*`         | published SDKs: core, browser, node, react, react-native, nextjs, vue, angular, web3 |
| `@arguslog/mcp-server`        | `packages/mcp-server`    | MCP server; tool catalog generated from `services/api/openapi.json`                  |
| `@arguslog/cli`               | `cli`                    | published CLI (releases, source maps)                                                |
| `@arguslog/e2e`               | `e2e`                    | Playwright suite                                                                     |
| `@arguslog/scripts`           | `scripts`                | backup, restore, doctor, seed, tag verification                                      |

- `python-sdk`: published Python SDK (Python >=3.9, hatchling, uv). `tools/figma-plugin` is standalone and uses npm.
- `pacts/` holds generated consumer contracts against ingest; `infra/` holds compose files, k6 load tests,
  dogfood SQL and the Railway runbook.
- There is no ADR directory. Design records are the plans in `docs/*.md` and `CHANGELOG.md`.

## Toolchain

| Tool                                       | Version                                         | Source                                       |
| ------------------------------------------ | ----------------------------------------------- | -------------------------------------------- |
| Node.js                                    | >=22 (`.nvmrc` 24, CI 22)                       | `package.json` `engines`, `.nvmrc`, `pr.yml` |
| pnpm                                       | 9.10.0                                          | `package.json` `packageManager`              |
| Turbo / Prettier / ESLint                  | 2.9.9 / 3.8.3 / 9.39.4                          | `pnpm-lock.yaml`                             |
| TypeScript / Vite / Vitest                 | 5.9.3 / 7.3.2 / 3.2.4                           | `pnpm-lock.yaml`                             |
| React / Mantine / TanStack Query / Zustand | 19.2.5 / 7.17.8 / 5.100.9 / 5.0.13              | `pnpm-lock.yaml`                             |
| Playwright                                 | 1.59.1                                          | `pnpm-lock.yaml`                             |
| JDK                                        | 21                                              | `gradle/libs.versions.toml`                  |
| Gradle                                     | 8.11.1, wrapper `./gradlew`                     | `gradle/wrapper/gradle-wrapper.properties`   |
| Spring Boot                                | 3.4.1                                           | `gradle/libs.versions.toml`                  |
| Flyway / Lettuce / Testcontainers          | 11.1.0 / 6.5.1 / 1.21.4                         | `gradle/libs.versions.toml`                  |
| Mockito / Pact                             | 5.15.2 / 4.6.16                                 | `gradle/libs.versions.toml`                  |
| Spotless                                   | 7.0.1 (google-java-format 1.25.2, ktlint 1.5.0) | `build.gradle.kts`                           |
| Python tooling                             | uv, pytest, ruff                                | `python-sdk/pyproject.toml`, `Makefile`      |

- Services compile with `-parameters -Xlint:all -Werror` (`buildSrc/src/main/kotlin/arguslog.spring-service.gradle.kts`);
  `java-sdk` compiles without `-Werror`.
- Vite resolves workspace SDKs from their built outputs: run `make build-sdks` once in a fresh worktree.

## Commands

Run from the repository root unless a row names another directory.

| Purpose                    | Command                                                                                                         | Notes                                                                                  |
| -------------------------- | --------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| Toolchain check            | `make doctor`                                                                                                   | Docker, JDK 21, Node, pnpm, mprocs, jq                                                 |
| Install                    | `pnpm install --frozen-lockfile`                                                                                | also wires the Husky pre-push hook                                                     |
| TypeScript static gate     | `pnpm format:check`, `pnpm lint`, `pnpm typecheck`                                                              | together `make preflight`, which is also the pre-push hook                             |
| Fix formatting             | `pnpm format`                                                                                                   | the whole tree; `make preflight-fix` re-runs the gate after it                         |
| One TypeScript package     | `pnpm --filter @arguslog/<pkg> lint` (or `typecheck`, `test`, `build`)                                          |                                                                                        |
| One TypeScript test        | `pnpm --filter @arguslog/web test -- <file>`                                                                    |                                                                                        |
| TypeScript tests           | `pnpm test`; with thresholds `pnpm test:coverage`                                                               | `landing`, `mcp-server` and `scripts` have no `test:coverage` script; run their `test` |
| One Java project           | `./gradlew :services:api:check`                                                                                 | compile, Spotless check, tests                                                         |
| One Java test              | `./gradlew :services:api:test --tests <FQCN>`                                                                   | Testcontainers needs Docker                                                            |
| All Java checks            | `./gradlew check`                                                                                               | first run pulls the Timescale image                                                    |
| Java formatting            | `./gradlew spotlessCheck`; fix with `./gradlew spotlessApply`                                                   |                                                                                        |
| Python (cwd `python-sdk/`) | `uv run pytest`, `uv run ruff check .`, `uv run ruff format --check .`                                          | `make python-test`, `make python-lint`                                                 |
| OpenAPI snapshot           | `ARGUSLOG_OPENAPI_WRITE=true ./gradlew :services:api:test --tests org.arguslog.api.openapi.OpenApiContractTest` | without the variable the test only compares                                            |
| MCP catalog                | `pnpm --filter @arguslog/mcp-server generate`                                                                   | after every OpenAPI change                                                             |
| Pact files                 | `pnpm --filter @arguslog/sdk-browser test:pact` (also `sdk-node`)                                               | writes `pacts/`                                                                        |
| E2E                        | `pnpm e2e:install` once, then `make e2e-local`                                                                  | needs the running local stack (`make`, `make seed`)                                    |
| Loop tooling tests         | `node --test <file>`                                                                                            | `.claude/skills/ar.*/scripts/*.test.mjs`                                               |

Never run `make reset`, `make fresh`, `make demo`, `make self-host-down` (they drop local volumes), `make stop`
(it stops every Gradle daemon and dev server) or any `make deploy-*` target from the loop.

Final gates of the delivery loop, from the repository root of the settled change, in this order; skip a line only
when the change touches none of its inputs and record that reason:

1. `pnpm format:check`, `pnpm lint`, `pnpm typecheck`
2. `pnpm test:coverage`, plus `pnpm --filter @arguslog/<pkg> test` for a touched package without that script
3. `./gradlew check`
4. `make python-lint` and `make python-test`
5. Contract drift: OpenAPI, MCP catalog and Pact regeneration leave no unexpected diff
6. `make e2e-local` when a criterion needs an end-to-end path

`pnpm test:coverage` runs the suites itself, so do not run `pnpm test` for the same package on the same tree.

Tree fingerprint (identifies the tree a gate tested; run logs are excluded), from the repository root:
`{ git rev-parse HEAD; git diff HEAD --binary -- . ':!.claude/goal-runs'; git ls-files -z --others --exclude-standard -- . ':!.claude/goal-runs' | xargs -0 shasum; } | shasum | cut -c1-12`.
A gate result is reused while the fingerprint is unchanged.

## Tests and coverage

- Java: JUnit 5, AssertJ, Mockito, Testcontainers (`timescale/timescaledb:latest-pg16`, `redis:7-alpine`), WireMock
  and Awaitility. Classes are named `*Test`; container tests run in the normal `test` task. There is no Java
  coverage tool: report Java coverage as `unavailable` and give a branch-to-test map instead of a number.
- TypeScript: Vitest with v8 coverage and thresholds per `vitest.config.ts`. 75 % for statements, branches,
  functions and lines in `apps/web` and `sdk-browser`; 75 % with 70 % branches in `cli`, `sdk-core`, `sdk-node`,
  `sdk-react`, `sdk-react-native`, `sdk-nextjs`, `sdk-vue`, `sdk-angular` and `sdk-web3`. `browser-extension` measures
  without a threshold. `apps/web` excludes pages, layouts, router, providers and auth wiring from coverage.
- Python: branch coverage is configured without a failure threshold.
- Thresholds are per module and are never lowered (`CONTRIBUTING.md`).
- Contracts: consumer Pacts in `java-sdk`, `sdk-browser` and `sdk-node`; `IngestProviderPactTest` replays `pacts/`;
  `OpenApiContractTest` compares `services/api/openapi.json` byte for byte.
- Row-level security is proved only through a `NOBYPASSRLS` role (`RowLevelSecurityIsolationTest`); other container
  tests connect as superuser and prove nothing about it.
- E2E projects: `dashboard`, `landing`, `auth` (`e2e/playwright.config.ts`). The browser extension has its own suite.

## Architecture and security invariants

- Java: ports and adapters, `org.arguslog.<service>.<layer>`: `domain`, `application` (use cases and ports),
  `adapter.in.*`, `adapter.out.*`. `services/api` also has feature slices (`admin`, `alerts`, `auth`, `releases`, `slack`,
  `tier`). No automated architecture test exists, so review checks the boundaries.
- Tenancy: org guards return 404 to non-members, `OrgContext` is set and cleared per request, and tenant queries in
  `services/api` run in a transaction that pins `arguslog.org_id` for row-level security.
- Authentication: JWT or PAT (`arglog_pat_`, argon2-hashed, scoped through `PatScopeGuard`) in api, DSN in ingest.
  Platform-admin endpoints accept only an allowlisted JWT, never a PAT. Slack routes rely on HMAC verification.
- Secrets at rest use AES-256-GCM (`lib/crypto-aes-gcm`); api and worker share the byte layout. A blank key falls back
  to a built-in development key with only a warning.
- Errors: api returns RFC 7807 `ProblemDetail`; ingest returns `{"error":"<code>"}`.
- Tier limits go through `org.arguslog.billing.PlanTier` and `TierLookupRepository`, never a hardcoded tier name.
- Generated files are never edited by hand: `services/api/openapi.json`, `packages/mcp-server/src/generated/*`,
  `pacts/*`, `services/keycloak/realm/arguslog-realm.json`.
- No secrets, tokens, DSNs with secrets or customer event data in code, tests, fixtures or logs.

## Runtime and deployment

- Railway hosts the services; each has a Dockerfile and `railway.toml` with a health check on
  `/actuator/health/readiness`. Java images run on `eclipse-temurin:21-jre`, web is served by Caddy.
- A push to `main` deploys api, ingest, worker and web to staging (`deploy-staging.yml`); staging E2E follows
  (`e2e-staging.yml`). Production is manual: `deploy.yml` or `make deploy-prod`, which ships the local source tree.
  Keycloak deploys only through `make deploy-keycloak`. Deploys belong to the user, never to the loop.
- Flyway runs when api starts, so an api deploy is also a schema deploy; expand first and contract in a later release.
- Self-hosting is supported: a new environment variable needs a default and an entry in `SELF_HOSTING.md`, and compose
  changes are checked by `self-host-smoke.yml`.
- SDKs, CLI, MCP server, Java SDK and Python SDK release on tags (`release-*.yml`); `scripts/verify-tag-version.mjs`
  compares tag and manifest. Releases and tags belong to the user.
- CI (`pr.yml`) runs for Pull Requests and pushes on `main` only and ignores documentation changes, so a Pull Request to
  `dev` relies on the local gates above.

## Branches, commits and tracker

- `CONTRIBUTING.md`: Pull Requests target `dev`; the maintainer fast-forwards `dev` into `main` (staging). Start changes
  from the latest `origin/dev`. TODO(target): recent history merges `feat/*` directly into `main`; ask the user for the
  base when `origin/dev` is behind `origin/main`.
- Conventional Commits, usually with a project scope (`feat(landing): ...`, `fix(e2e): ...`). No ticket key, no commitlint.
- Husky runs `make preflight` on push. The loop never uses `--no-verify`.
- Pull Requests use `.github/pull_request_template.md` and the checklist in `CONTRIBUTING.md`.
- Issue tracker: GitHub Issues (`#<n>`). No Jira or Confluence site is established: TODO(target).

## Known contradictions

- `CONTRIBUTING.md` says CI runs on every Pull Request; `pr.yml` covers only `main`.
- `CONTRIBUTING.md` omits `ARGUSLOG_OPENAPI_WRITE=true` from the OpenAPI regeneration command; without it nothing is
  written.
- `CONTRIBUTING.md` says no global stores; `apps/web/src/auth/useAuthStore.ts` uses Zustand for the auth session.
- `deploy-staging.yml` describes a green-CI gate, but it triggers on push without depending on `pr.yml`.

## Unknowns to preserve

- TODO(target): the production database role, and so whether row-level security is effective there.
- TODO(target): live Railway settings and GitHub branch protection.
- TODO(target): how `packages/*` and `cli` reach the public SDK mirror (`pnpm-public-mirror.yaml`).

Do not invent commands, versions, environments, dates or readiness claims for these; record `TODO(target)` where a
task needs one.
