# arguslog stack reference

Verified from repository files on 2026-12-27 in the working tree on top of `1cda0ba` (the move to Micronaut and Helm is not committed there). Recheck `AGENTS.md`, `CONTRIBUTING.md`,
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
| `:java-sdk:micronaut`                                     | published Micronaut SDK (Maven Central)                                                                           |
| `:lib:crypto-aes-gcm`, `:lib:plan-tier`, `:lib:r2-config` | shared Java libraries                                                                                             |
| `:lib:service-operations`                                 | shared service beans: self-monitoring, readiness scope and actuator response format                               |

- The three services are Micronaut applications on Java 25. The published `java-sdk` artifacts are compiled for Java 25
  too; `java-sdk` has the Spring Boot integration and `java-sdk/micronaut` the Micronaut one.
- `services/keycloak` is a Docker image (theme, identity-provider patcher), not a Gradle project; the realm is
  `infra/helm/arguslog/files/realm.json`, mounted by the chart.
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
- `pacts/` holds generated consumer contracts against ingest; `infra/` holds the Helm chart
  (`helm/arguslog`), the kind scripts (`kind/`), k6 load tests and dogfood SQL.
- There is no ADR directory. Design records are the plans in `docs/*.md` and `CHANGELOG.md`.

## Toolchain

| Tool                                         | Version                                                  | Source                                              |
| -------------------------------------------- | -------------------------------------------------------- | --------------------------------------------------- |
| Node.js                                      | >=22 (`.nvmrc` 24, CI 22)                                | `package.json` `engines`, `.nvmrc`, `pr.yml`        |
| pnpm                                         | 9.10.0                                                   | `package.json` `packageManager`                     |
| Turbo / Prettier / ESLint                    | 2.9.9 / 3.8.3 / 9.39.4                                   | `pnpm-lock.yaml`                                    |
| TypeScript / Vite / Vitest                   | 5.9.3 / 7.3.2 / 3.2.4                                    | `pnpm-lock.yaml`                                    |
| React / Mantine / TanStack Query / Zustand   | 19.2.5 / 7.17.8 / 5.100.9 / 5.0.13                       | `pnpm-lock.yaml`                                    |
| Playwright                                   | 1.59.1                                                   | `pnpm-lock.yaml`                                    |
| JDK                                          | 25 (Amazon Corretto)                                     | `gradle/libs.versions.toml`                         |
| Gradle                                       | 9.8.2, wrapper `./gradlew`                               | `gradle/wrapper/gradle-wrapper.properties`          |
| Micronaut platform / Gradle plugin           | 5.2.11 / 5.1.0                                           | `gradle/libs.versions.toml`                         |
| Spring Boot (`java-sdk` integration only)    | 3.5.16                                                   | `gradle/libs.versions.toml`                         |
| Flyway / Lettuce / Testcontainers (services) | 12.11.0 / 7.6.0 / 2.0.5 (the catalog pins Flyway 11.1.0) | Micronaut platform BOM, `gradle/libs.versions.toml` |
| Mockito / Pact                               | 5.15.2 / 4.6.16                                          | `gradle/libs.versions.toml`                         |
| Spotless                                     | 8.12.0 (google-java-format 1.35.0, ktlint 1.5.0)         | `build.gradle.kts`                                  |
| Python tooling                               | uv, pytest, ruff                                         | `python-sdk/pyproject.toml`, `Makefile`             |

- Services compile with `-parameters -Xlint:all,-processing -Werror`
  (`buildSrc/src/main/kotlin/arguslog.micronaut-service.gradle.kts`); `java-sdk` compiles without `-Werror`;
  `java-sdk/micronaut` compiles with `-Xlint:all,-processing -Werror`.
- Vite resolves workspace SDKs from their built outputs: run `make build-sdks` once in a fresh worktree.

## Commands

Run from the repository root unless a row names another directory.

| Purpose                    | Command                                                                                                         | Notes                                                                                  |
| -------------------------- | --------------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------- |
| Toolchain check            | `make doctor`                                                                                                   | Docker, kind, kubectl, helm, pnpm, Node, JDK 25, mprocs, jq, curl                      |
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

Never run `make reset`, `make fresh`, `make demo`, `make self-host-down` (they delete the kind cluster or its data), or `make stop`
(it stops every Gradle daemon and dev server) from the loop.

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
- Errors: api returns RFC 7807 problem documents (`ProblemResponses`); ingest returns `{"error":"<code>"}`.
- Tier limits go through `org.arguslog.billing.PlanTier` and `TierLookupRepository`, never a hardcoded tier name.
- Generated files are never edited by hand: `services/api/openapi.json`, `packages/mcp-server/src/generated/*`,
  `pacts/*`.
- No secrets, tokens, DSNs with secrets or customer event data in code, tests, fixtures or logs.

## Runtime and deployment

- Helm and kind are the only deployment and local infrastructure. The chart is `infra/helm/arguslog`: `values.yaml`
  holds the production defaults (external PostgreSQL, Redis, Keycloak database and object storage, existing Secrets),
  `values-dev.yaml` the kind values.
- api, ingest and worker expose Micronaut management health on `/actuator/health/readiness`. Java images build on
  `amazoncorretto:25-al2023-jdk` and run on `amazoncorretto:25-al2023-headless`; web is served by Caddy.
- Local infrastructure is the kind cluster `arguslog` (`make up`, scripts in `infra/kind/`, kubeconfig
  `infra/kind/.kubeconfig`): PostgreSQL with Timescale, Redis, object storage, MailHog and Keycloak. One service runs
  with `./gradlew :services:<name>:run`, or `make api` and `make worker` with the host environment.
- `images.yml` publishes the images on a push to `main` or a `v*` tag. `helm-deploy.yml` deploys manually
  (`workflow_dispatch`, inputs `environment`, `image-tag`, `namespace`). Deploys belong to the user, never to the loop.
- Flyway runs when api starts, so an api deploy is also a schema deploy; expand first and contract in a later release.
- Self-hosting is supported: a new environment variable needs a default and an entry in `SELF_HOSTING.md`, and chart,
  kind script and Dockerfile changes are checked by `self-host-smoke.yml`.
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

## Unknowns to preserve

- TODO(target): the production database role, and so whether row-level security is effective there.
- TODO(target): live cluster settings, GitHub environment values (`KUBECONFIG`, `HELM_VALUES`) and branch protection.
- TODO(target): how `packages/*` and `cli` reach the public SDK mirror (`pnpm-public-mirror.yaml`).

Do not invent commands, versions, environments, dates or readiness claims for these; record `TODO(target)` where a
task needs one.
