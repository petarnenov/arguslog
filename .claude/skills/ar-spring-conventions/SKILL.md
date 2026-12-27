---
name: ar-spring-conventions
description: 'Production rules for arguslog: Java 25 Micronaut services in a ports-and-adapters layout, tenancy and credential handling, Flyway migrations, generated contracts (OpenAPI, MCP catalog, Pact), and the React/TypeScript apps, SDKs, CLI and Python SDK. Preloaded into the writer and reviewer.'
user-invocable: false
globs: []
---

RULEBOOK: ar-spring@2026-12-27.2

# Production rules

Apply these rules to production code in `services/*`, `lib/*`, `java-sdk`, `python-sdk` and the TypeScript workspaces
(`apps/*`, `packages/*`, `cli`: §K18). Facts come from `AGENTS.md`, `CONTRIBUTING.md` and
`.github/copilot-instructions.md`; those documents win over this book. Versions and commands are in
`.claude/skills/ar.loop/references/stack.md`.

## §K1. Ports-and-adapters architecture

- **§K1.1 (P1)** Place every service type in its layer under `org.arguslog.<service>`: `domain` (core types), `application` (use cases and ports; an `application.port` subpackage where the service has one), `adapter.in.*` (`web` controllers, `redis` consumers) and `adapter.out.*` (`postgres`, `email`, `auth` and other infrastructure). In `services/api` a type of an existing feature slice (`admin`, `alerts`, `auth`, `releases`, `slack`, `tier`) stays in that slice.
- **§K1.2 (P1)** `domain` and port interfaces use no web-framework (Micronaut HTTP, Spring Web), JDBC, Redis, HTTP-client or vendor types. Keep new `application` code free of infrastructure types; dependency-injection annotations (`@Singleton`) and Micronaut `@Transactional` are allowed there.
- **§K1.3 (P1)** Controllers and consumers call use cases, never an `adapter.out` class directly. An outbound adapter implements a port that `application` owns (pattern: `services/ingest/src/main/java/org/arguslog/ingest/adapter/out/auth/PostgresProjectAuthenticator.java`).
- **§K1.4 (P1)** Add a provider (alert destination, storage, mail, Git host) as a new outbound adapter behind the existing port; do not branch on the provider inside the use case.
- **§K1.5 (P1)** No dependency cycles between top-level packages of a service.
- **§K1.6 (P2)** No automated architecture test enforces these rules, so the reviewer checks the imports of every added or moved type.
- **§K1.7 (P2)** Wiring lives in `config` packages and adapters. Settings are `@ConfigurationProperties` records (pattern: `services/worker/src/main/java/org/arguslog/worker/alert/adapter/out/email/EmailProperties.java`).

## §K2. Contracts and project boundaries

- **§K2.1 (P1)** A change to the REST surface regenerates and commits `services/api/openapi.json` and then `packages/mcp-server/src/generated/*` in the same change (commands in stack.md).
- **§K2.2 (P1)** Never edit a generated file by hand: `services/api/openapi.json`, `packages/mcp-server/src/generated/*`, or `pacts/*`.
- **§K2.3 (P1)** Removing or renaming a public REST field, SDK export, CLI flag, MCP tool or ingest wire field is a breaking change: stop for a user decision. Published SDKs in the field keep sending the old wire format.
- **§K2.4 (P1)** A change to event ingestion or an SDK payload checks every SDK (`packages/sdk-*`, `java-sdk`, `python-sdk`), the CLI upload flow and the Pact files in `pacts/`.
- **§K2.5 (P1)** A service never imports another service's code. Shared Java code goes to `lib/*`, shared TypeScript code to `packages/*`; a library holds no service policy.

## §K3. Data and persistence

- **§K3.1 (P1)** Persistence lives only in `adapter.out` behind a port. Follow the existing Micronaut Data `JdbcOperations` with SQL text blocks; do not introduce JPA entities or jOOQ for one change.
- **§K3.2 (P1)** Bind every data value as a query parameter; take sort columns and identifiers from an allowlist, never from the caller.
- **§K3.3 (P1)** Only `services/api` owns the schema: forward-only `services/api/src/main/resources/db/migration/V<N>__<description>.sql` with the next free number. Never edit an applied migration. Expand first (additive, nullable or defaulted) and contract in a later release, because ingest and worker deploy separately.
- **§K3.4 (P1)** A new tenant table gets a row-level security policy, and every tenant query in `services/api` runs in a transaction that pins `arguslog.org_id` (pattern: `JdbcIssueRepository`).
- **§K3.5 (P2)** Check index and hypertable impact of new queries on event tables; long or destructive migrations are tested on a staging clone first (`CONTRIBUTING.md`).

## §K4. Security, privacy and tenancy

- **§K4.1 (P1)** No secrets, tokens, PATs, DSN secrets, customer event data or internal URLs in code, tests, fixtures, configuration defaults or logs.
- **§K4.2 (P1)** Never log tokens, credentials, authorization headers, raw event payloads or unredacted exception text of a client.
- **§K4.3 (P1)** Organization and project access is decided by the server-side guards, never by a caller-supplied id alone. Non-members receive 404, not 403 (pattern: `OrgAccessGuard`), and `OrgContext` is always cleared.
- **§K4.4 (P1)** A new write endpoint requires a PAT scope through `PatScopeGuard`; platform-admin endpoints never accept a PAT. An endpoint opened in `micronaut.security.intercept-url-map` (`services/api/src/main/resources/application.yml`) verifies its own signature or credential.
- **§K4.5 (P1)** Event data is scrubbed in the worker before it is persisted or sent to an alert destination; a new field or destination does not bypass the scrubber.
- **§K4.6 (P1)** Stored third-party credentials are encrypted through `lib/crypto-aes-gcm`. A change to the byte layout is a data migration that api and worker must both read.
- **§K4.7 (P2)** Requests to user-supplied URLs (webhooks, Git hosts) validate scheme and target and use timeouts.

## §K5. HTTP and messaging behavior

- **§K5.1 (P1)** Handle invalid, unauthenticated, forbidden, not found, rate-limited and unavailable states distinctly. Api errors are RFC 7807 problem documents (`ProblemResponses` in `org.arguslog.api.problem`); ingest errors are `{"error":"<code>"}`. Never convert a failure into an empty success or expose raw exception text.
- **§K5.2 (P2)** Validate size, format and range of every external value at the inbound adapter. No inbound type in `services/api` uses Bean Validation today, so do not assume an annotation alone is validation.
- **§K5.3 (P1)** Redis Streams delivery is at-least-once: processing is idempotent and a message is acknowledged only after its effects are durable.
- **§K5.4 (P2)** Pollers and consumers survive a transient connection drop and stop cleanly on shutdown.
- **§K5.5 (P2)** Request and response bodies are records named `*Request` and `*Response` under `adapter.in.web.dto`; never return a domain type or a database row.

## §K6. Runtime and deployment

- **§K6.1 (P1)** A change that alters a service's runtime (port, file, native dependency, build input) updates its `Dockerfile` and the Helm chart (`infra/helm/arguslog`) in the same change.
- **§K6.2 (P1)** A new environment variable has a safe default and an entry in `SELF_HOSTING.md`; the Helm chart (`infra/helm/arguslog`) passes it on when self-hosting needs it.
- **§K6.3 (P1)** Services stay stateless and expose readiness on `/actuator/health/readiness`; readiness and liveness claim only what they check.
- **§K6.4 (P1)** Ingest, api and worker deploy independently: a change across them works in any deployment order.
- **§K6.5 (P2)** When adding a listening port, check the Helm chart, the kind scripts in `infra/kind/`, `mprocs.yaml` and `Makefile` for conflicts.

## §K7. Java and Micronaut implementation

- **§K7.1 (P1)** Use Java 25 (Amazon Corretto), also for the published `java-sdk` artifacts, keep the `java-sdk` Spring Boot integration, and use the versions in `gradle/libs.versions.toml`; add a version there, not in a build file.
- **§K7.2 (P1)** Services compile without warnings (`-Xlint:all,-processing -Werror`). Never relax the flag or suppress a warning globally.
- **§K7.3 (P1)** Java and Kotlin build files pass `./gradlew spotlessCheck`; fix with `spotlessApply`, not by hand.
- **§K7.4 (P1)** Never change a published version (SDK, CLI, MCP server) or create a release tag unless the task is that release. A `java-sdk` version bump also updates `R__platforms_catalog.sql`.
- **§K7.5 (P2)** Use constructor injection; `@Inject` (`@Autowired` in the `java-sdk` Spring integration) only to pick one of several constructors. No Lombok, no static mutable state.
- **§K7.6 (P2)** Keep `@Transactional` on the use case that owns the unit of work, not around remote calls.
- **§K7.7 (P1)** Tier limits are methods on `org.arguslog.billing.PlanTier` read through `TierLookupRepository`; never compare tier names in business logic. There is no checkout flow to extend.
- **§K7.8** (P1) Register a body writer for every returned media type that Micronaut cannot already encode; list vendor JSON types under `micronaut.codec.json.additional-types` in the `application.yml` of each service that returns them (K01).

## §K8. Secrets and repository hygiene

- **§K8.1 (P1)** Never commit `.env`, `e2e/.local-runner-pat`, `e2e/.staging-runner-pat`, `.claude/settings.local*.json`, keys or production extracts. Do not widen `.gitleaks.toml` to pass a scan.
- **§K8.2 (P2)** Comments default to none; add one only for a non-obvious constraint, invariant or bug workaround, and never mention the task or the caller (`CONTRIBUTING.md`). Repository text is English.
- **§K8.3 (P2)** Do not check in build output, coverage output, reports or local runtime state.

## §K9. Dependencies

- **§K9.1 (P1)** Add a dependency only for a criterion that needs it, justify it in the Pull Request, update the lockfile (`pnpm-lock.yaml`, `python-sdk/uv.lock`) or the version catalog, and check license and advisories.
- **§K9.2 (P1)** Published SDKs stay light: a new runtime dependency in `packages/sdk-*`, `java-sdk` or `python-sdk` (which has none) is a user decision.
- **§K9.3 (P2)** Vendor SDKs stay inside their outbound adapter (§K1.2).

## §K10. Observability

- **§K10.1 (P1)** Logs, metrics and the dogfood Arguslog appender must not carry customer event payloads or credentials.
- **§K10.2 (P2)** Log through SLF4J with parameters; log a failure once, at the boundary that handles it, with bounded-cardinality labels.
- **§K10.3 (P1)** Reporting an error to Arguslog never triggers another report of the same failure (no feedback loop between services and ingest).

## §K11. Scope and compatibility

- **§K11.1 (P2)** Implement only the accepted criteria, only in the projects they name. No opportunistic refactors, unrelated filtering changes or undocumented architecture changes. Design compliance of the code the change writes (§K13) is part of the criteria, not a refactor.
- **§K11.2 (P2)** A widened condition or newly reachable branch must be identified and reviewed as new behavior.
- **§K11.3 (P2)** Do not leave commented-out code, temporary bypasses or demo-only behavior presented as production security.
- **§K11.4 (P1)** Do not claim product, integration, performance or security qualification from compilation, health checks or fakes alone.

## §K12. Documentation

- **§K12.1 (P2)** Update the document that owns the fact: `SELF_HOSTING.md` for configuration, `docs/operations/` for runbooks, `docs/sdks.md` for SDK behavior, the package README for its public API. The user decides on `CHANGELOG.md` entries.
- **§K12.2 (P2)** Plans in `docs/` record what was decided at that time; do not rewrite them to match new code.

## §K13. Design: Clean Code, SOLID and OOP

Applies to every Java type a change adds or edits, production and test code alike. Placing and shaping new code to satisfy these rules is part of every task's scope; it is never an "opportunistic refactor" under §K11.1.

- **§K13.1 (P1)** The base package of a service holds only its application class (`ApiApplication`, `IngestApplication`, `WorkerApplication`). Inside each layer (§K1.1), group types by the feature or capability they serve (e.g. `adapter.out.slack` in the worker) together with that feature's configuration, exceptions and value types. No dumping-ground packages (`util`, `common`, `helper`, `exception`, `model`, `impl`).
- **§K13.2 (P1)** Keep packages small, cohesive and acyclic. Never add a type to a package that already holds more than 15 top-level types or mixes unrelated features. Types are package-private by default; only a feature's API is `public`.
- **§K13.3 (P1)** Single Responsibility: one reason to change per class. Split a class that combines input parsing/validation, policy and I/O. Warning signs: `And`/`Manager`/`Helper`/`Util` in the name, more than about 200 lines, more than about 7 collaborators, methods that use disjoint sets of fields.
- **§K13.4 (P1)** Open/Closed: add a provider, use case or policy by adding a type that implements an existing port and registering it through configuration (§K1.4), not by extending a `switch`/`if-else` chain or copying a sibling class. When a third near-identical class would appear, extract the shared abstraction in the same change.
- **§K13.5 (P2)** Liskov Substitution: implementations honor the port's contract. No `UnsupportedOperationException` stubs, no strengthened preconditions, no caller `instanceof` checks to pick behavior.
- **§K13.6 (P2)** Interface Segregation: ports are narrow and shaped by the use case that calls them; no interface that forces empty or throwing implementations.
- **§K13.7 (P1)** Dependency Inversion: application and domain types depend on ports they own, never on framework or vendor types (§K1.2); outbound adapters implement those ports. Collaborators are injected through constructors; no `new` of infrastructure inside application or domain code, no static singletons or service locators.
- **§K13.8 (P2)** Encapsulation and Tell, Don't Ask: fields `private final` unless mutation is the point; expose behavior rather than getters for callers to compute with; no train-wreck access (`a.b().c().d()`); never leak mutable collections.
- **§K13.9 (P2)** Model domain concepts as types: records, value objects and enums for identifiers, limits, outcomes and similar values instead of raw `String`/`int`/`Map`. Validate in the constructor so invalid instances cannot exist; prefer immutability.
- **§K13.10 (P2)** Composition over inheritance and polymorphism over type switches. Use an abstract base class only for a genuine is-a relation with a shared invariant, never for code reuse alone.
- **§K13.11 (P2)** Clean functions: small, one level of abstraction, at most three parameters (introduce a parameter object beyond that), no boolean flag or output parameters, command/query separation and no hidden side effects. Names reveal intent and use one term per concept; comments carry only rationale, constraints or external contracts.
- **§K13.12 (P2)** Errors: typed exceptions belong to the feature package whose meaning they carry; return `Optional` or a typed result instead of `null` for absence; keep error handling separate from the happy path.
- **§K13.13 (P1)** Existing violations: when a task touches a package or class that already breaks §K13.1–§K13.4, the new and changed code still complies. Moving existing untouched types is a structural change the user decides: the G1 package lists it as a design-debt decision with the affected types; it is never done silently and never left unmentioned.

## Industry baseline (§K14–§K17)

_External rules, not weighted by reviews of this project. Sources: Google Java Style Guide ("Google x.y"), OpenJDK Java Style Guidelines v6, AOSP Java code style, Alibaba P3C ("Huangshan" 2022), SEI CERT Oracle Coding Standard for Java (rule IDs) and Effective Java 3rd ed. (EJ item n); the research and source verification is in `.claude/skills/ar.loop/references/java-industry-baseline-sources.md`. Apply them to the lines a change writes (§K11.1, §K13.13); existing code is not a finding. When a rule in §K1–§K13 or an established in-repo pattern covers the same point, that rule or pattern wins. Points already covered elsewhere are not repeated: bound query parameters (§K3.2), no hard-coded secrets (§K4.1, §K8.1), what must never be logged (§K4.2), `private final` fields and no leaked mutable collections (§K13.8), `Optional` instead of `null` (§K13.12), polymorphism over type switches (§K13.4, §K13.10). No baseline rule is P1._

## §K14. Exceptions and resources

- **§K14.1 (P2)** Never `return`, `break`, `continue` or `throw` out of a `finally` block; it silently discards the pending exception or result (CERT ERR04-J; Alibaba Exception 2).
- **§K14.2 (P2)** Open every `AutoCloseable` the code owns (connections, statements, streams, readers, HTTP clients) in try-with-resources, so it is released when an exception is thrown (CERT FIO04-J; EJ 9).
- **§K14.3 (P3)** Below the top-level boundary (HTTP controller, Redis Streams consumer, scheduled job), catch the specific exceptions a call throws, not generic `Exception`/`Throwable`; a deliberate catch-all carries a comment saying why it is safe (AOSP "Don't catch generic exception").
- **§K14.4 (P3)** Do not use exceptions for ordinary control flow; test the condition instead (EJ 69).
- **§K14.5 (P3)** Never override `Object.finalize`; release resources with `close()` (Google 6.4; AOSP).

## §K15. Concurrency

Applies to executors and threads the code creates itself; Micronaut, Lettuce and client libraries keep managing their own pools.

- **§K15.1 (P2)** Create a platform-thread pool with `ThreadPoolExecutor` or `ScheduledThreadPoolExecutor` and an explicit thread count (plus a bounded queue for `ThreadPoolExecutor`), not `Executors.newFixedThreadPool`/`newCachedThreadPool`/`newSingleThreadExecutor`, whose unbounded queues or thread counts can exhaust memory; `Executors.newVirtualThreadPerTaskExecutor()` is allowed (Alibaba Concurrency 4).
- **§K15.2 (P2)** Name every platform thread and pool the code creates, for example `Thread.ofPlatform().name("symbolicate-", 0).factory()`; unnamed threads make thread dumps unreadable (Alibaba Concurrency 2).
- **§K15.3 (P2)** Call `ThreadLocal.remove()` in a `finally` block when the work finishes; pooled threads otherwise leak values into the next task (Alibaba Concurrency 1).
- **§K15.4 (P2)** Format and parse dates with `java.time` and `DateTimeFormatter`; never hold a `SimpleDateFormat`/`DateFormat` in a `static` or shared field, because it is not thread-safe (Alibaba Concurrency 5).
- **§K15.5 (P2)** Start a thread with `start()`, never by calling `Thread.run()`, which runs the work on the caller's thread (CERT THI00-J).

## §K16. Security (SEI CERT)

- **§K16.1 (P2)** Before logging externally supplied text (headers, request fields, document metadata), strip CR/LF or log it as a quoted parameter so it cannot forge log lines; what must never be logged stays with §K4.2 (CERT IDS03-J).
- **§K16.2 (P2)** Never deserialize data from outside the service (HTTP bodies, uploaded documents, store or queue payloads) with Java serialization (`ObjectInputStream`); parse it into a typed object with schema-checked JSON or the contract's format (CERT SER12-J).
- **§K16.3 (P3)** A new value class or record copies mutable constructor inputs (collections, arrays, `Date`), for example with `List.copyOf`; returning them unmodified is §K13.8 (CERT OBJ06-J; EJ 50).

## §K17. API design and idioms

- **§K17.1 (P2)** Never add or remove collection elements inside a for-each over that collection; use `removeIf` or `Iterator.remove()`, otherwise it throws `ConcurrentModificationException` or skips elements (Alibaba Collection 5).
- **§K17.2 (P2)** Every `switch` is exhaustive: over an enum or sealed type, prefer a `switch` expression without `default` so the compiler reports a missing case; any other `switch` has a `default`, even an empty one (Google 4.8.4.3; Alibaba Flow Control 1).
- **§K17.3 (P2)** A class that overrides `equals` also overrides `hashCode` over the same fields; prefer a record when the type is a plain value (EJ 11).
- **§K17.4 (P3)** Annotate with `@Override` wherever it is legal (Google 6.1; OpenJDK).
- **§K17.5 (P3)** `long` literals use an uppercase `L` (`3000000000L`) (Google 4.8.8).
- **§K17.6 (P3)** New names treat acronyms as words: `DsnParser`, `userId`, `HttpClient`, not `DSNParser` or `userID`; existing names are not renamed (Google 5.3).
- **§K17.7 (P3)** No raw generic types (`List` instead of `List<T>`) in new code (EJ 26).
- **§K17.8 (P3)** Give a collection an initial capacity when its size is known (`new ArrayList<>(ids.size())`) (Alibaba Collection 6).

## §K18. TypeScript apps, SDKs, CLI and Python SDK

- **§K18.1 (P1)** Dashboard requests go through `apiFetch` (`apps/web/src/api/client.ts`) in wrappers under `apps/web/src/api/*.ts`; no ad-hoc `fetch` in components.
- **§K18.2 (P1)** Reuse and invalidate the query keys of `apps/web/src/api/queries.ts`; no page-local keys for server state.
- **§K18.3 (P2)** Filters and pagination stay in URL search parameters where a page already keeps them there.
- **§K18.4 (P2)** Mantine and TanStack Query are the UI and server-state stack. Zustand holds only the auth session (`apps/web/src/auth/useAuthStore.ts`); do not add another global-state pattern.
- **§K18.5 (P2)** TypeScript is strict (`packages/tsconfig/base.json`: `noUncheckedIndexedAccess`, `verbatimModuleSyntax`). No `any`, `@ts-` or ESLint suppression in production code without a commented reason.
- **§K18.6 (P2)** Use labelled native or Mantine controls with keyboard support; `jsx-a11y` rules must pass. Keep existing `data-testid` values, because the E2E page objects use them.
- **§K18.7 (P2)** User-visible text in `apps/web` and the extension goes through the existing i18n catalog where the surrounding code uses it.
- **§K18.8 (P1)** An SDK never breaks its host application: it does not throw into host code, blocks nothing at startup, bounds its queues and drops events when the backend is unreachable. No `console` output from SDK production code outside debug mode.
- **§K18.9 (P1)** SDK behavior that exists in several languages stays in parity; shared logic belongs in `packages/sdk-core`, and a deliberate difference is documented in `docs/sdks.md`.
- **§K18.10 (P1)** Python SDK code runs on Python 3.9 without runtime dependencies and passes ruff.
- **§K18.11 (P2)** The browser extension requests no new permission or host without a user decision.
