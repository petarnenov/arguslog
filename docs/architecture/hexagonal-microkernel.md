# Target architecture: hexagonal services, a microkernel and Kubernetes

This document defines where the Java services are going and in which order they get there. The microkernel described in
[Stage 2](#stage-2-microkernel) is a design; it is not implemented yet.

## Decisions

| Topic       | Decision                                                                                                                   |
| ----------- | -------------------------------------------------------------------------------------------------------------------------- |
| Services    | `ingest`, `api` and `worker` stay separate and roll out independently.                                                     |
| Layering    | Ports and adapters, packaged by feature.                                                                                   |
| Microkernel | Plugins are chosen at build time: each is a Gradle module behind a common SPI. Helm values enable them.                    |
| Framework   | Micronaut 5 on Amazon Corretto 25. `java-sdk` is compiled for Java 25 too.                                                 |
| Platform    | Kubernetes first. The Helm chart in `infra/helm/arguslog` is the only deployment path.                                     |
| Data        | Production uses external Postgres/Timescale, Redis and object storage. The chart can bundle them for kind and development. |

## Storage

Whatever storage Arguslog needs, there is one rule: it sits behind a port. The application declares the port in its own
terms and an adapter in `adapter.out.*` implements it. Product names (Postgres, TimescaleDB, Redis, SeaweedFS,
Cloudflare R2) appear only in adapters and in deployment configuration; domain, application and port types never name
one.

## Hexagonal layering

Every feature owns its layers. Dependencies point inwards only.

```text
<service>.<feature>
  domain             values and rules; no framework, transport or storage type
  application        use cases; depends on domain and on its own ports
  application.port   what the application needs from the outside
  adapter.in.*       HTTP controllers and filters, Redis Streams consumers, schedules
  adapter.out.*      Postgres, Redis, object storage, vendor HTTP APIs
```

1. `domain` imports nothing from the other layers.
2. `application` never imports `adapter`. When it needs something, it declares a port and an adapter implements it.
3. A controller maps its web types to application types, so wire names can stay fixed while the application changes.
4. Adapters translate driver and vendor failures into exceptions the application defines. SQLSTATE values, driver types
   and vendor messages stay in the adapter.
5. Features depend on each other in one direction. In the worker, `symbolication` and `alert` depend on `event`.
6. A service's base package holds only its application class.

The tenant and the caller are read through the ports `CurrentOrganization` and `CurrentActor`. The only way to change the
tenant is the scoped `runAs`, which restores the previous one. Row-level security uses a transaction-local setting on the
same connection as the query.

## Microkernel

The kernel is the part of a service that works without knowing any vendor. A plugin adds one capability to it.

| Part                                             | Content                                                          | Must not contain                             |
| ------------------------------------------------ | ---------------------------------------------------------------- | -------------------------------------------- |
| SPI module (`spi/<extension-point>`)             | the interface, its input and result types, the plugin descriptor | framework, HTTP or JDBC types                |
| Plugin module (`plugins/<extension-point>-<id>`) | one implementation, its settings and its tests                   | references to another plugin or to a service |
| Kernel (the service)                             | registry, selection, delivery rules, error isolation             | a branch on a plugin id                      |

### Extension points

| Extension point   | Today                                                                                                                                                                   | Used by                                   |
| ----------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------- |
| Alert destination | `AlertDispatcher` in the worker with five implementations: email, GitHub issue, Slack, Telegram, webhook. The api repeats the sending code in `AlertDestinationTester`. | worker (deliver), api (validate and test) |

This is the only extension point in the plan: it is the only port that already has several interchangeable
implementations.

### Alert destination SPI

A plugin supplies:

- a descriptor: stable id (the current `destination_kind` value), display name and the settings it accepts, with secret
  settings marked;
- validation of the settings, which returns fixed message keys and never vendor text;
- delivery of an alert, used by both the worker and the api test action, which removes the duplicated senders.

The kernel decrypts the settings, passes them to the plugin, isolates its failures and logs the technical detail. A
plugin never sees the encryption key, the database or the current tenant.

### Enabling a plugin

- The build decides which plugins are in the image: a service lists the plugin modules as runtime dependencies.
- Helm values decide which of them are active, in the form `plugins.alertDestinations.<id>.enabled`. The chart passes
  the same value to api and worker, so both always agree.
- A disabled plugin has no bean. The api rejects new destinations of that kind with a fixed text; the worker logs and
  skips existing ones. Stored destinations are kept.
- Two plugins with one id stop the service at start.

There is no dynamic class loading. A new plugin is a new image and a normal rollout.

## Gaps measured at 1cda0ba

| Gap                                                          | Evidence                                                                                | Closed in |
| ------------------------------------------------------------ | --------------------------------------------------------------------------------------- | --------- |
| 61 worker types in layer packages shared by all features     | `org.arguslog.worker.{application,adapter,domain}`                                      | Stage 1   |
| Application code imports adapters                            | `AlertRuleUseCase`, `AlertRuleService`, `SlackCommandDispatcher`, `CachingSymbolicator` | Stage 1   |
| api package cycles                                           | root with `security`, `email` and `releases`                                            | Stage 1   |
| Spring in 147 of 295 main files                              | import search                                                                           | Stage 1   |
| Worker has no HTTP server, so no HTTP probes                 | `services/worker/build.gradle.kts`                                                      | Stage 1   |
| Entries of a dead stream consumer are never processed        | no `XPENDING` or `XCLAIM` in the worker                                                 | Stage 1   |
| Scheduled jobs run on every replica                          | two `@Scheduled` jobs without a lock                                                    | Stage 1   |
| Images run as root; landing settings are fixed at build time | `Dockerfile` of each image, `apps/landing/src/env.ts`                                   | Stage 1   |
| Keycloak realm contains fixed hosts                          | `services/keycloak/realm.template.json`                                                 | Stage 1   |
| JSON types in 16 domain, application and port files          | import search                                                                           | Stage 2   |
| Alert senders exist twice                                    | worker dispatchers and api `AlertDestinationTester`                                     | Stage 2   |
| A new alert destination needs about ten edits                | Postgres enum, two Java enums, validation, tester, web types, page and text, MCP text   | Stage 2   |
| No automated architecture test                               | repository search                                                                       | Stage 2   |

## Migration plan

### Stage 1: Kubernetes

Done. The result has been verified in a local kind cluster; it has not been deployed to production.

1. Move the build to Corretto 25 and record today's behaviour in HTTP-level characterisation tests.
2. Move packages to the feature layout above.
3. Move ingest, worker and api to Micronaut 5 without changing REST, ingest, SDK, CLI, MCP or Pact contracts.
4. Make the worker safe to scale: probes, reclaiming of pending entries, idempotent persistence, one lock per job.
5. Make every image run as a non-root user and take its settings at run time.
6. Install everything with one Helm chart, verify it in kind, then remove Docker Compose and Railway.

### Stage 2: Microkernel

Each step can be released on its own.

1. Add architecture tests that enforce the layering rules, so the next steps cannot weaken them.
2. Create the alert destination SPI module and move the webhook destination to the first plugin module. The other four
   keep working through the present port.
3. Move the remaining destinations one at a time. Delete the matching sender in the api with each.
4. Add the `plugins.alertDestinations` values to the chart, all enabled by default, so an upgrade changes nothing.
5. Replace the `destination_kind` Postgres enum with text validated against the registry, through an additive migration
   that both the old and the new version can run on. REST values stay the same.
6. Let the dashboard and the MCP texts read the available destinations from the api instead of their own lists.
7. Remove JSON types from the domain and application layers of the features touched above.

### Order and rollback

- Stage 2 starts only when Stage 1 runs in production.
- Within a stage, api rolls out before worker when a step changes the database.
- A step is rolled back with `helm rollback`. No step removes a column, an enum value or a contract field that the
  previous version still uses.
