# Local development

`make` brings up the whole stack on a fresh clone: PostgreSQL with TimescaleDB,
Redis, Keycloak, object storage (SeaweedFS) and MailHog run in a local
[kind](https://kind.sigs.k8s.io/) cluster; the services, the two web
applications and the MCP server run on your machine. To run everything inside the cluster instead,
see [SELF_HOSTING.md](SELF_HOSTING.md#quick-start-local-kind-cluster).

## Prerequisites

Docker, kind, `kubectl`, Helm, Java 25 (Amazon Corretto), Node 22 or newer, pnpm,
mprocs, `jq` and `curl`. `make doctor` checks them and prints an install command
for each one that is missing.

## Start

```bash
git clone https://github.com/petarnenov/arguslog.git
cd arguslog
make doctor
make                      # doctor, install, build-sdks, up, mprocs
```

| mprocs panel | What runs                                    | URL                         |
| ------------ | -------------------------------------------- | --------------------------- |
| `ingest`     | `./gradlew :services:ingest:run`             | `http://localhost:8080`     |
| `api`        | `./gradlew :services:api:run`                | `http://localhost:8081`     |
| `worker`     | `./gradlew :services:worker:run`             | `http://localhost:8082`     |
| `web`        | dashboard (Vite)                             | `http://localhost:5173`     |
| `landing`    | landing page (Vite)                          | `http://localhost:5174`     |
| `mcp`        | MCP server over HTTP (`packages/mcp-server`) | `http://localhost:8090/mcp` |
| `infra-logs` | logs of the cluster (start by hand)          |                             |

Quitting mprocs (`q`) stops the services, web applications and MCP server. The cluster keeps
running until `make down`.

| In the cluster      | Address                                   | Development credentials |
| ------------------- | ----------------------------------------- | ----------------------- |
| PostgreSQL          | `localhost:5432`                          |                         |
| Redis               | `localhost:6379`                          |                         |
| Keycloak            | `http://localhost:8180`                   | `admin` / `admin`       |
| Object storage (S3) | `http://localhost:9000`                   |                         |
| MailHog             | `localhost:1025`, `http://localhost:8025` |                         |

The cluster has its own kubeconfig, `infra/kind/.kubeconfig`; `~/.kube/config`
is not touched.

## First sign-in and demo data

Register on the dashboard (the verification mail appears in MailHog), or seed
the demo data while the stack runs:

```bash
make seed                 # demo@arguslog.local / demo, Demo Org, Demo App, sample events
```

`make demo` does it all from an empty state: it deletes the cluster **with its
data**, starts the stack and seeds it.

## Settings

The defaults match the development cluster. To override one, put it into
`.env.local` at the repository root; [`.env.example`](.env.example) lists the
candidates. `make dev` loads the file before it starts mprocs. For example,
`ARGUSLOG_PLATFORM_ADMINS` makes you a platform administrator.

## Stop and reset

| Command      | Effect                                                              |
| ------------ | ------------------------------------------------------------------- |
| `make down`  | stops the infra workloads, data preserved                           |
| `make stop`  | also stops dev servers, Gradle daemons and mprocs                   |
| `make fresh` | deletes the kind cluster **with its data** and brings the infra up  |
| `make reset` | deletes the cluster with its data, build artifacts and node_modules |
