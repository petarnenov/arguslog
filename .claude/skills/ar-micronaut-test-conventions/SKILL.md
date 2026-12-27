---
name: ar-micronaut-test-conventions
description: 'Test rules for arguslog: JUnit 5, Mockito, Micronaut test contexts and Testcontainers for the Java services and SDK, Vitest with Testing Library for the TypeScript workspaces, pytest for the Python SDK, Pact and OpenAPI contract tests, and Playwright E2E. Preloaded into the test writer and with production rules into writer/reviewer.'
user-invocable: false
globs: []
---

RULEBOOK: ar-micronaut-tests@2026-12-27.1

# Test rules

These rules cover tests in `services/*`, `lib/*`, `java-sdk`, `python-sdk`, `apps/*`, `packages/*`, `cli` and `e2e`. Production
rules are in `ar-micronaut-conventions` (§K1–§K18). Coverage thresholds live in each package's `vitest.config.ts`; Java
has no coverage tool.

## §T1. Test layers and locations

- **§T1.1 (P2)** Java tests use JUnit 5, AssertJ and Mockito under `src/test/java`, in the package of the type under test, and are named `*Test`. There is no separate integration source set or task; everything runs in `test`.
- **§T1.2 (P1)** Choose the cheapest layer that proves the behavior: use cases and domain rules as plain unit tests with mocked or fake ports, HTTP behavior through a Micronaut test server, SQL, migrations and Redis through Testcontainers.
- **§T1.3 (P2)** Controller tests in `services/api` start one server per test class through `ApiWebServer` (`services/api/src/test/java/org/arguslog/api/testsupport/ApiWebServer.java`) and take mocks from `api.mock(Type.class)`; wiring tests start a Micronaut `ApplicationContext`. A port every test needs mocked is added to `ApiWebServer`, once, not in each test.
- **§T1.4 (P2)** Container tests use the images already in the repository (`timescale/timescaledb:latest-pg16`, `redis:7-alpine`) on Testcontainers 2 and need Docker. Outbound HTTP is stubbed with WireMock; asynchronous results are awaited with Awaitility.
- **§T1.5 (P1)** Row-level security is proved only as a `NOBYPASSRLS` role (pattern: `services/api/src/test/java/org/arguslog/api/security/rls/RowLevelSecurityIsolationTest.java`). A new tenant table or policy extends that proof; a test that connects as superuser proves nothing about isolation.
- **§T1.6 (P2)** TypeScript tests use Vitest under `src/__tests__/`, mirroring the source tree; React code uses Testing Library with jsdom and queries by role or label before `data-testid`.
- **§T1.7 (P2)** Python SDK tests use pytest in `python-sdk/tests/`.
- **§T1.8 (P2)** End-to-end specs live in `e2e/tests/{dashboard,landing,auth}`, use the page objects in `e2e/pages` and the fixtures in `e2e/fixtures`, and create and clean up their own data.
- **§T1.9 (P1)** Do not disable or skip a test (`@Disabled`, `it.skip`, `test.todo`, `pytest.skip`) to pass a gate.
- **§T1.10 (P2)** Tests follow §K13: one behavior per test, intention-revealing names, shared setup through named builders or fixtures instead of copied blocks, no test-only branches in production code.

## §T2. Assertions and security cases

- **§T2.1 (P1)** Security tests assert negative outcomes: a missing or invalid credential, a non-member, a PAT without the scope and a PAT on a platform-admin endpoint must not reach the use case, change state or return data.
- **§T2.2 (P1)** Verify sensitive values do not appear in client errors, logs, events or alert payloads.
- **§T2.3 (P2)** Verify failure status mapping separately for unauthenticated, forbidden, not found, rate-limited, unavailable and invalid input. Never accept an empty success as a valid failure result.
- **§T2.4 (P2)** A REST change is checked by `OpenApiContractTest` and the regenerated MCP catalog. An ingest wire change is checked by the consumer Pact tests (`java-sdk`, `sdk-browser`, `sdk-node`) and `IngestProviderPactTest`.
- **§T2.5 (P1)** Event pipeline tests cover redelivery of the same message and a failure before persistence: no duplicate effect and no acknowledgement of an unpersisted event.
- **§T2.6 (P2)** One behavior per test, explicit expected values and names that describe the behavior. Use parameterized tests for input matrices and near-misses for multi-condition authorization or filtering.
- **§T2.7 (P3)** Tests without meaningful assertions and tests depending on real external infrastructure do not count toward coverage.
- **§T2.8 (P2)** When a check counts or reads evidence (logs, rows, records), fail the check if the read itself fails, and synchronise on a marker before counting; never let a masked error or an empty read pass as a zero count.

## §T3. Determinism and isolation

- **§T3.1 (P1)** Unit tests use no network services, real credentials, real user data or shared external stores; use in-process fakes behind ports.
- **§T3.2 (P2)** Inject `Clock`, randomness and configuration seams when behavior depends on time, generated values or process configuration.
- **§T3.3 (P2)** Bind to a free port (`new ServerSocket(0)`), wait with bounded deadlines instead of fixed sleeps, and release processes, ports and DOM state after each test (`afterEach` cleanup, closed containers).
- **§T3.4 (P2)** Avoid shared mutable test state; restore process-wide properties, `OrgContext`, timers and patched globals after each test.
- **§T3.5 (P2)** Capture and assert the exact request that crosses a port or adapter boundary, and its absence on rejected paths.

## §T4. Fixtures and secrets

- **§T4.1 (P1)** No real credentials, private keys, customer data, internal URLs or production-like identifiers in fixtures. Generate ephemeral keys in tests if cryptographic behavior requires them.
- **§T4.2 (P2)** Before deleting or renaming a fixture, search all tests and configuration for references.
- **§T4.3 (P2)** Keep test-only configuration in test resources; never put test credentials or permissive security defaults into production configuration.

## §T5. Coverage

- **§T5.1 (P1)** Every TypeScript package meets the thresholds of its own `vitest.config.ts` (75 %, with 70 % branches where the file says so). Never lower a threshold or widen an `exclude` list to pass.
- **§T5.2 (P1)** Java has no coverage tool: report Java coverage as `unavailable` and give a map from every changed branch and criterion to the test that covers it. An uncovered changed branch is a finding.
- **§T5.3 (P2)** Report measured TypeScript coverage per touched file from `test:coverage`, not only the package total. Python and `browser-extension` coverage is measured without a threshold. Never describe an estimate or hand count as measured coverage.
- **§T5.4 (P2)** Code excluded from coverage (`apps/web` pages, layouts, router, providers, auth wiring) needs a component or E2E test when a criterion depends on it.
- **§T5.5 (P2)** Configuration, image and workflow changes need named validation evidence; do not label them coverage.

## §T6. Regression discipline

- **§T6.1 (P2)** For a reported bug, write a regression test that fails on the base revision for the stated reason and passes on the fix, using a detached worktree when needed.
- **§T6.2 (P2)** Pin existing behavior that a changed method or branch must preserve, unless an existing test already proves it.
- **§T6.3 (P3)** Add a comment only when the test name cannot preserve the reason for a regression guard; it follows §K8.2.

## §T7. Production testability

- **§T7.1 (P2)** Keep decisions in use cases and domain types; reach every external system through a port so tests can substitute a fake.
- **§T7.2 (P2)** Inject time and nondeterministic collaborators; no direct wall-clock calls inside rules tests must pin.
- **§T7.3 (P2)** Dashboard code reaches the network only through `apps/web/src/api`, so tests replace that boundary instead of patching `fetch` in every component test.
- **§T7.4 (P3)** Production code must not detect test execution or weaken security when tests run.

## §T8. Commands and evidence

- **§T8.1 (P2)** Focused runs from the repository root: `./gradlew :services:<name>:test --tests <FQCN>`, `pnpm --filter @arguslog/<pkg> test -- <file>`, and from `python-sdk/` `uv run pytest <file>`.
- **§T8.2 (P2)** Full module runs: `./gradlew :services:<name>:check`, `pnpm --filter @arguslog/<pkg> test:coverage` (`landing`, `mcp-server` and `scripts` have only `test`), `make python-test`.
- **§T8.3 (P2)** The final gates and their order are in `.claude/skills/ar.loop/references/stack.md`; the loop runs them once on the settled change. Do not claim a gate passed unless it ran against the settled tree.
- **§T8.4 (P2)** Do not run Gradle in a project another agent is building; record each command, its result and the tested revision.
