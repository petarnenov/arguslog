# Self-hosting Arguslog

Run the full Arguslog stack on your own machine, in a local kind cluster, with
the Helm chart in [`infra/helm/arguslog`](infra/helm/arguslog). The chart runs
seven workloads:

| Workload   | What it is                                                  | Port |
| ---------- | ----------------------------------------------------------- | ---- |
| `ingest`   | Event intake (Micronaut 5 on Amazon Corretto 25)            | 8080 |
| `api`      | Dashboard REST API, runs the database migrations            | 8081 |
| `worker`   | Background processing (no Service, not reachable from HTTP) | 8082 |
| `web`      | Dashboard (static site served by Caddy)                     | 8080 |
| `landing`  | Landing page (static site served by Caddy)                  | 8080 |
| `mcp`      | MCP server over HTTP                                        | 8090 |
| `keycloak` | Sign-in (Keycloak 26.1)                                     | 8080 |

It needs PostgreSQL with TimescaleDB, Redis, a second database for Keycloak,
S3-compatible object storage for source maps and an SMTP relay.

**Status:** the chart has been verified in a local kind cluster only. No hosted
instance is maintained.

## Quick start (local kind cluster)

You need Docker, [kind](https://kind.sigs.k8s.io/), `kubectl`, Helm 4, `curl`
and `jq`.

```bash
git clone https://github.com/petarnenov/arguslog.git
cd arguslog
make k8s
```

`make k8s` creates the kind cluster `arguslog` if it is missing, builds every
image, installs the chart with
[`values-dev.yaml`](infra/helm/arguslog/values-dev.yaml) as release `arguslog`
in the `default` namespace, checks the health endpoints and seeds the demo
account. The cluster has its own kubeconfig, `infra/kind/.kubeconfig`;
`~/.kube/config` is not touched.

The command then keeps the dashboard, API, ingest, landing page and MCP server
reachable until you press Ctrl-C, also when a pod is replaced. Ctrl-C leaves the
cluster running, so Keycloak, MailHog and object storage stay reachable;
`make down` stops the installation and keeps its data. Each run of `make k8s`
rebuilds the images and adds 12 demo events. A later `make up` or `make` removes
the application workloads from the cluster again, because it uses the same
release.

`make self-host-test` installs the same chart, runs the same checks and ends
without seeding data or keeping the addresses open.

| What                   | URL                         | Development credentials        |
| ---------------------- | --------------------------- | ------------------------------ |
| Dashboard              | `http://localhost:5173`     | `demo@arguslog.local` / `demo` |
| API                    | `http://localhost:8081`     |                                |
| Ingest                 | `http://localhost:8080`     |                                |
| Landing page           | `http://localhost:5175`     |                                |
| MCP server             | `http://localhost:8090/mcp` |                                |
| Keycloak admin console | `http://localhost:8180`     | `admin` / `admin`              |
| MailHog (caught mail)  | `http://localhost:8025`     |                                |
| Object storage (S3)    | `http://localhost:9000`     |                                |

These credentials exist only in the development mode. Never expose such an
installation.

`make self-host-down` uninstalls the release **and deletes its data**, including
the data of the development dependencies that `make up` started (it is the same
release).

## Changing chart values

Put the values you change in a file of your own, for example `my-values.yaml`,
and run from the repository root:

```bash
export KUBECONFIG="$PWD/infra/kind/.kubeconfig"
helm upgrade arguslog infra/helm/arguslog \
  --values infra/helm/arguslog/values-dev.yaml \
  --values my-values.yaml
```

`make k8s` and `make up` load `infra/helm/arguslog/values-local.yaml` on top of
`values-dev.yaml` when that file exists. It is gitignored, so it can hold a real
DSN. This one makes the local installation report its own errors to one of its
projects:

```yaml
web:
  dogfoodDsn: arguslog://<key>@localhost:8080/api/<projectId>
landing:
  dogfoodDsn: arguslog://<key>@localhost:8080/api/<projectId>
ingest:
  clusterIP: 10.96.141.92 # any free address of the cluster's Service range
bundled:
  secrets:
    # api, ingest and worker: the same key, with the address above as the host.
    dogfoodDsn: arguslog://<key>@10.96.141.92:8080/api/<projectId>
```

After a plain `helm upgrade` that changes `bundled.secrets.dogfoodDsn`, restart
the three services; `make k8s` does it itself.

Every `helm upgrade` below means this command. The `kubectl` commands below need
the same `KUBECONFIG`.

## Development dependencies

`values-dev.yaml` turns on the `bundled.*` section of the chart. The defaults in
[`values.yaml`](infra/helm/arguslog/values.yaml) leave it off.

| Topic          | Bundled development mode                                           |
| -------------- | ------------------------------------------------------------------ |
| PostgreSQL     | One pod, `timescale/timescaledb:latest-pg16`, 2 GiB volume         |
| Redis          | One pod, `redis:7-alpine`, 1 GiB volume                            |
| Object storage | SeaweedFS, 2 GiB volume                                            |
| Mail           | MailHog catches everything                                         |
| Secrets        | `bundled.secrets.create` writes fixed development credentials      |
| Ingress        | Disabled; port forwards                                            |
| Realm          | Includes the password-grant client `arguslog-seed` for `make seed` |

## First sign-in

1. Open the Keycloak admin console on your Keycloak host and sign in with the
   bootstrap administrator from `keycloak.admin.existingSecret`. Change that
   password, and keep the Secret in step: the identity-provider setup at every
   Keycloak start signs in with it and is skipped when it no longer matches.
2. Put your e-mail address into `ARGUSLOG_PLATFORM_ADMINS` (`api.env`).
3. Register on the dashboard with that address. The realm requires e-mail
   verification, so SMTP has to work.

The realm ([`files/realm.json`](infra/helm/arguslog/files/realm.json)) is
imported **only on the first start** of Keycloak. Later changes of
`keycloak.realm` or `keycloak.smtp` values do not reach an existing realm; make
them in the admin console.

The `arguslog-seed` client (public, Direct Access Grants enabled) is left out
unless `keycloak.realm.seedClient.enabled` is true. Keep it false outside local development.
The browser client `arguslog-web` keeps Direct Access Grants **off**.

## Social login (GitHub / Google / GitLab)

GitHub, Google and GitLab sign-in are optional. At every start of Keycloak,
[`configure-idps.sh`](services/keycloak/configure-idps.sh) creates or updates the
identity provider for each pair of client ID and secret it finds, and **removes**
the providers without one.

### Register the OAuth apps

| Provider | Where                                                                                                            | Notes                                                                                                                                                                                                  |
| -------- | ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------ |
| GitHub   | <https://github.com/settings/developers> → **New OAuth App**                                                     | One callback URL per app — register a **separate OAuth App per environment** if you run multiple. Set Homepage URL = your dashboard origin; Authorization callback URL = the row from the table below. |
| Google   | <https://console.cloud.google.com/apis/credentials> → **Create Credentials → OAuth client ID** (Web application) | Supports multiple Authorized redirect URIs — **one app covers every environment**.                                                                                                                     |
| GitLab   | <https://gitlab.com/-/user_settings/applications> → **Add new application**                                      | Confidential = yes; scopes = `openid`, `email`, `profile`, `read_user`. Supports multiple Redirect URIs — **one app covers every environment**.                                                        |

### Callback URLs

Substitute your Keycloak host; the path is identical across providers:

| Installation   | URL                                                                                |
| -------------- | ---------------------------------------------------------------------------------- |
| Local kind     | `http://localhost:8180/realms/arguslog/broker/{github\|google\|gitlab}/endpoint`   |
| Your own hosts | `https://<keycloak-host>/realms/arguslog/broker/{github\|google\|gitlab}/endpoint` |

### Configure the providers

Create a Secret with the client ID and secret of each provider you use
(`GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`, `GOOGLE_CLIENT_ID`,
`GOOGLE_CLIENT_SECRET`, `GITLAB_CLIENT_ID`, `GITLAB_CLIENT_SECRET`), name it in
`keycloak.identityProviders.existingSecret`, run [`helm upgrade`](#changing-chart-values),
and after every later change of the Secret run
`kubectl rollout restart deployment/arguslog-keycloak`.
`make up` does not configure any provider in the local cluster.

### Auto-link by email

All three providers are configured with `trustEmail: true` and a custom
`auto-link` first-broker-login flow (`idp-create-user-if-unique`
ALTERNATIVE `idp-auto-link`). When a GitHub/Google/GitLab user logs in
for the first time with an email that already has a password account,
Keycloak silently links the two — no consent screen, no duplicate user.
The api side (`UserSyncFilter`) is email-first, so it converges
on the same dashboard user regardless of which IdP minted the JWT.

> **Security note**: `trustEmail` accepts the IdP's `email_verified`
> claim at face value. GitHub, Google, and GitLab all verify ownership
> before setting that flag, so this is safe for these three providers.
> Be careful adding generic OIDC / SAML providers with the same
> `trustEmail: true` setting — an IdP that lies could take over an
> existing email-keyed account.

## SMTP

Keycloak sends the verification and password-reset mail. The chart writes
`keycloak.smtp` into the realm at the first import; the credentials stay
placeholders that Keycloak resolves from the Secret. For a relay with implicit
TLS (for example Resend: `smtp.resend.com`, port 465) set `ssl: true` and
`starttls: false`.

To change the relay of an existing realm, use **Realm settings → Email** in the
admin console, or the admin API:

```bash
# KEYCLOAK_URL is the base URL, without /realms/...
TOKEN=$(curl -s -X POST "$KEYCLOAK_URL/realms/master/protocol/openid-connect/token" \
  -d "grant_type=password" -d "client_id=admin-cli" \
  -d "username=$ADMIN_USER" -d "password=$ADMIN_PASSWORD" \
  | jq -r .access_token)

curl -X PUT "$KEYCLOAK_URL/admin/realms/arguslog" \
  -H "Authorization: Bearer $TOKEN" \
  -H "Content-Type: application/json" \
  -d '{"smtpServer":{"host":"smtp.example.com","port":"587",
       "from":"noreply@yourdomain.com","auth":"true",
       "user":"...","password":"...","starttls":"true"}}'
```

Such changes live in the Keycloak database and survive restarts and upgrades.

Invitation and alert e-mails are separate: `api` and `worker` send them through
the Resend HTTP API when `RESEND_API_KEY` is set.

## Slack workspace integration

Inbound Slack — slash commands (`/arguslog …`) + a Connect-Slack button in
the dashboard — is optional. Leave the variables unset and the install endpoint
fail-closes to 503 ("Slack OAuth is not configured"); the rest of the app is
unaffected.

To enable it:

1. **Create a Slack app** at https://api.slack.com/apps → "From scratch" →
   pick a workspace. Under **OAuth & Permissions**:
   - Add bot scopes: `commands`, `chat:write`, `incoming-webhook`.
   - Add a redirect URL matching `SLACK_OAUTH_REDIRECT_URI` (e.g.
     `https://api.yourdomain.com/api/v1/slack/oauth/callback`).
2. Under **Slash Commands**, add `/arguslog` pointing at
   `https://api.yourdomain.com/api/v1/slack/commands`.
3. Under **Basic Information** copy the **Signing Secret** → set as
   `SLACK_SIGNING_SECRET` in the
   application Secret (`secrets.existingSecret`).
4. Under **OAuth & Permissions** copy the **Client ID** and **Client
   Secret**. `SLACK_CLIENT_SECRET` goes into the application Secret;
   `SLACK_CLIENT_ID` is not read from that Secret, so set it under `api.env`.
5. Generate a separate `SLACK_OAUTH_STATE_SECRET` (`openssl rand -hex 32`) —
   never reuse the signing secret; leaking one must not let an attacker
   forge the other. It goes into the application Secret.
6. Run [`helm upgrade`](#changing-chart-values) for the changed values, then restart
   the api: `kubectl rollout restart deployment/arguslog-api`.

The chart sets `SLACK_OAUTH_REDIRECT_URI` to
`<public api URL>/api/v1/slack/oauth/callback`.

Users then go to **Dashboard → Settings → Integrations → Slack →
Connect Slack** and pick a default project. Slash commands work the moment
the OAuth flow completes.

## Configuration reference

The chart computes the connection settings and public URLs. You supply the rest
in the application Secret or under `<workload>.env`. A `<workload>.env` entry
overrides a plain value the chart sets; it cannot replace a value that comes from
a Secret (the rendering fails).

### Set by the chart

| Variable                                                                         | Workload            | Source                                                                  |
| -------------------------------------------------------------------------------- | ------------------- | ----------------------------------------------------------------------- |
| `PORT`                                                                           | all Java, mcp       | fixed ports                                                             |
| `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD`                             | api, ingest, worker | `database.url` and the database Secrets                                 |
| `REDIS_URL`                                                                      | api, ingest, worker | `redis.existingSecret`                                                  |
| `KEYCLOAK_ISSUER`                                                                | api                 | `oidc.issuerUrl`                                                        |
| `KEYCLOAK_JWKS_URL`                                                              | api                 | `oidc.jwkSetUrl`, or the in-cluster Keycloak                            |
| `CORS_ORIGINS`                                                                   | api                 | public web and landing URLs                                             |
| `INGEST_PUBLIC_HOST`                                                             | api                 | public ingest URL (used in DSNs)                                        |
| `DASHBOARD_BASE_URL`, `ARGUSLOG_DASHBOARD_BASE_URL`, `ALERTS_DASHBOARD_BASE_URL` | api, worker         | public web URL                                                          |
| `SLACK_OAUTH_REDIRECT_URI`, `NOWPAYMENTS_IPN_CALLBACK_URL`                       | api                 | public api URL                                                          |
| `R2_ENDPOINT`, `R2_BUCKET`, `R2_UPLOAD_ENDPOINT`                                 | api, worker         | `objectStorage.*` (`R2_UPLOAD_ENDPOINT` only for api and only when set) |
| `R2_ACCESS_KEY`, `R2_SECRET_KEY`                                                 | api, worker         | `objectStorage.existingSecret`                                          |
| `ARGUSLOG_RELEASE`                                                               | api, ingest, worker | `image.tag`                                                             |
| `ARGUSLOG_API_URL`, `ARGUSLOG_INGEST_URL`                                        | mcp                 | in-cluster api, ingest URL                                              |

The `R2_*` names work with any S3-compatible store.

### Application Secret

Keys of `secrets.existingSecret`. Only the first is mandatory.

| Key                                                                                                                  | Used by             | Notes                                                                  |
| -------------------------------------------------------------------------------------------------------------------- | ------------------- | ---------------------------------------------------------------------- |
| `ARGUSLOG_ALERTS_SECRET_KEY`                                                                                         | api, worker         | Base64 of 32 random bytes (`openssl rand -base64 32`). See below       |
| `ARGUSLOG_DSN`                                                                                                       | api, ingest, worker | DSN the services report their own errors to; invalid: off, one warning |
| `RESEND_API_KEY`                                                                                                     | api, worker         | Invitation and alert e-mails. Empty: logged and dropped                |
| `TELEGRAM_BOT_TOKEN`                                                                                                 | worker              | Telegram alerts. Empty: logged and dropped                             |
| `SLACK_SIGNING_SECRET`                                                                                               | api                 | Empty: `/api/v1/slack/commands` rejects everything                     |
| `SLACK_CLIENT_SECRET`, `SLACK_OAUTH_STATE_SECRET`                                                                    | api                 | See [Slack](#slack-workspace-integration)                              |
| `STRIPE_API_KEY`, `STRIPE_WEBHOOK_SECRET`, `NOWPAYMENTS_API_KEY`, `NOWPAYMENTS_IPN_SECRET`, `NOWPAYMENTS_PUBLIC_KEY` | api                 | Declared for the removed payment features; leave unset                 |

### Optional variables (`api.env`, `ingest.env`, `worker.env`, `mcp.env`)

| Variable                                                                                                                                      | Workload    | Default and meaning                                                                                            |
| --------------------------------------------------------------------------------------------------------------------------------------------- | ----------- | -------------------------------------------------------------------------------------------------------------- |
| `ARGUSLOG_ENVIRONMENT`                                                                                                                        | Java        | `production` in the chart                                                                                      |
| `ARGUSLOG_PLATFORM_ADMINS`                                                                                                                    | api         | comma-separated e-mails of platform administrators; empty means none                                           |
| `RESEND_FROM`                                                                                                                                 | api, worker | `noreply@arguslog.local` (api), `alerts@arguslog.local` (worker): set your own                                 |
| `INVITE_EMAIL_API_URL`                                                                                                                        | api         | `https://api.resend.com`                                                                                       |
| `SLACK_CLIENT_ID`                                                                                                                             | api         | Slack OAuth client ID                                                                                          |
| `SLACK_OAUTH_SCOPES`, `SLACK_AUTHORIZE_URL`, `SLACK_API_BASE_URL`                                                                             | api         | `commands,chat:write,incoming-webhook` and the public Slack endpoints                                          |
| `RATELIMIT_ENABLED`                                                                                                                           | api         | `true`; the limit is kept in memory per pod                                                                    |
| `RATELIMIT_DEFAULT_TOKENS` / `_WINDOW`                                                                                                        | api         | `600` per `PT1M`                                                                                               |
| `RATELIMIT_STRICT_TOKENS` / `_WINDOW`                                                                                                         | api         | `30` per `PT1M`                                                                                                |
| `ARGUSLOG_GIT_PUBLIC_GITHUBAPIBASEURL`, `ARGUSLOG_GIT_PUBLIC_GITLABAPIBASEURL`, `ARGUSLOG_GIT_PUBLIC_TIMEOUT`, `ARGUSLOG_GIT_PUBLIC_CACHETTL` | api         | public provider APIs of the branch list; `5s`, `60s`                                                           |
| `GIT_SHA`                                                                                                                                     | api         | commit shown in the service information                                                                        |
| `RETENTION_DRY_RUN`                                                                                                                           | worker      | `true`: the purge only logs. See [Data retention](#data-retention)                                             |
| `RETENTION_BATCH_SIZE`, `RETENTION_CRON`                                                                                                      | worker      | `10000`, `0 0 3 * * *` (UTC)                                                                                   |
| `ARGUSLOG_TIER_EXPIRY_CRON`                                                                                                                   | worker      | `0 0 4 * * *` (UTC)                                                                                            |
| `ARGUSLOG_WORKER_RECLAIM_MIN_IDLE`                                                                                                            | worker      | `5m`: how long an unacknowledged message waits before another consumer takes it; must exceed the longest batch |
| `ARGUSLOG_WORKER_RECLAIM_INTERVAL`                                                                                                            | worker      | `30s`                                                                                                          |
| `ARGUSLOG_WORKER_RECLAIM_PAGE_SIZE`                                                                                                           | worker      | `100`                                                                                                          |
| `MCP_RATE_LIMIT_PER_MINUTE`                                                                                                                   | mcp         | `120`                                                                                                          |
| `JAVA_TOOL_OPTIONS`                                                                                                                           | Java        | JVM tuning, for example `-XX:MaxRAMPercentage=75`                                                              |
| `LOGGER_LEVELS_*`                                                                                                                             | Java        | log levels, for example `LOGGER_LEVELS_ORG_ARGUSLOG: DEBUG`                                                    |

Log levels are set with Micronaut's `LOGGER_LEVELS_*`. `LOGGING_LEVEL_*` is no
longer read.

### Web and landing runtime configuration

The dashboard and the landing page read `/runtime-config.js`
(`window.__ARGUSLOG_CONFIG__`) when the page loads. The chart renders it from
`publicUrls`, the ingress hosts and `web.dogfoodDsn` / `landing.dogfoodDsn`, so
a changed URL needs a [`helm upgrade`](#changing-chart-values), not a new image.

| Site      | Keys                                                                                                                                                                                     |
| --------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `web`     | `apiBaseUrl`, `ingestBaseUrl`, `keycloakUrl`, `keycloakRealm`, `keycloakClientId`, `release`, `dogfoodDsn`                                                                               |
| `landing` | `apiBaseUrl`, `appBaseUrl`, `release`, `dogfoodDsn`, `statusApiUrl`, `statusIngestUrl`, `statusMcpUrl`, `statusWebUrl`, `statusLandingUrl` (they replace the build-time `VITE_STATUS_*`) |

`web.env` and `landing.env` reach only Caddy, not the browser code.

## Secrets and rotation

Kubernetes does not restart pods when an external Secret changes. After a change,
restart the workloads that read it, for example:

```bash
kubectl rollout restart deployment/arguslog-api deployment/arguslog-worker
```

`ARGUSLOG_ALERTS_SECRET_KEY` encrypts `alert_destinations.config_encrypted` and
`slack_workspaces.install_token_encrypted`. `api` writes and `worker` reads, so
both use the same value. An empty value falls back to a development key that is
public in this repository; the boot log then warns `DO NOT run prod like this`.
The chart makes the key mandatory.

**Rotating the key makes every stored ciphertext unreadable**, and there is no
re-encryption tool. Count the affected rows first
(`SELECT count(*) FROM alert_destinations;` and
`SELECT count(*) FROM slack_workspaces WHERE install_token_encrypted IS NOT NULL;`);
their owners have to create the destinations and connect the workspaces again.
Keep a copy of the key with your backups.

## Dogfooding (Arguslog reports its own errors)

1. Create an organization and a project for Arguslog itself in the dashboard and
   copy its DSN.
2. For the services, add it as `ARGUSLOG_DSN` to the application Secret and
   restart them. They report startup, uncaught-thread and framework-logged
   errors too. An invalid DSN leaves self-monitoring off with one warning.
3. For the browser applications, set `web.dogfoodDsn` and `landing.dogfoodDsn`
   and run [`helm upgrade`](#changing-chart-values). The browser DSN is visible to every visitor.

## Data retention

The worker purges events beyond the retention of the owner's tier.
`RETENTION_DRY_RUN` is `true` by default: read the log of one run, then set it to
`false` under `worker.env`. Independently of that, a TimescaleDB retention policy
drops `events` chunks older than 365 days.

## Tier model

There's no payment surface in the code. Every new user signup is on the
`regular` tier. To elevate a user:

- Sign in as a platform admin (your email must be in
  `ARGUSLOG_PLATFORM_ADMINS`).
- Open `/admin` in the dashboard.
- Find the user → click Grant → choose tier (silver / gold / platinum) and
  duration (0 = permanent, or 1 / 3 / 6 / 12 months).
- A daily 04:00 UTC cron downgrades expired grants back to `regular`. The
  schedule is configurable via `ARGUSLOG_TIER_EXPIRY_CRON` on the worker.

For a single-tenant instance the simplest setup is a permanent `platinum`
grant for each user.

## CI

`.github/workflows/self-host-smoke.yml` builds the images, installs the chart in
kind, sends an event through it (`infra/kind/smoke.sh`) and removes it. It runs
on pushes to `main` and on pull requests that touch the chart, the cluster
scripts, a Dockerfile or Keycloak.

## Troubleshooting

- **`helm` stops with `<key> is required`** — set that value.
- **Pods stay in `ImagePullBackOff`** — check `image.registry`, `image.tag` and
  `image.pullSecrets`.
- **`column "plan" does not exist`** — you upgraded directly from a v1.x
  install to v2.x without running the V29 backfill. Run `flyway migrate`
  manually before starting the new api.
- **Web shows a blank page** — open `https://<web-host>/runtime-config.js` and
  check the URLs; correct `publicUrls` or `ingress.hosts` and run
  [`helm upgrade`](#changing-chart-values).
- **Admin grants don't take effect** — the daily cron downgrades expired
  grants; if a user complains their tier dropped, check `users.tier_expires_at`
  vs `NOW()` in Postgres. A grant with `months=0` has
  `tier_expires_at IS NULL` and never expires.
- **CORS errors on the dashboard** — the api allows the public web and landing
  URLs. Check `publicUrls`, or set `CORS_ORIGINS` under `api.env` to your exact
  origins (scheme + host + port, no trailing slash).
