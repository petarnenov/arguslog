# Self-hosting Arguslog

Run the full Arguslog stack on your own infrastructure. Arguslog is deployed to
Kubernetes with the Helm chart in [`infra/helm/arguslog`](infra/helm/arguslog).
The chart runs seven workloads:

| Workload   | What it is                                                  | Port |
| ---------- | ----------------------------------------------------------- | ---- |
| `ingest`   | Event intake (Micronaut 5 on Amazon Corretto 25)            | 8080 |
| `api`      | Dashboard REST API, runs the database migrations            | 8081 |
| `worker`   | Background processing (no Service, not reachable from HTTP) | 8082 |
| `web`      | Dashboard (static site served by Caddy)                     | 8080 |
| `landing`  | Marketing site (static site served by Caddy)                | 8080 |
| `mcp`      | Hosted MCP server                                           | 8090 |
| `keycloak` | Sign-in (Keycloak 26.1)                                     | 8080 |

It needs PostgreSQL with TimescaleDB, Redis, a second database for Keycloak,
S3-compatible object storage for source maps and an SMTP relay.

**Status:** the chart has been verified in a local kind cluster only. A
production deployment has not been run.

## Quick start (local kind cluster)

You need Docker, [kind](https://kind.sigs.k8s.io/), `kubectl`, Helm 4 and `curl`.

```bash
git clone https://github.com/petarnenov/arguslog.git
cd arguslog
make self-host-test
```

`make self-host-test` creates the kind cluster `arguslog` if it is missing,
builds every image, installs the chart with
[`values-dev.yaml`](infra/helm/arguslog/values-dev.yaml) as release `arguslog`
in the `default` namespace and checks the health endpoints. The cluster has its
own kubeconfig, `infra/kind/.kubeconfig`; `~/.kube/config` is not touched.

The port forwards of the check stop when the command ends. To use the
installation, start the ones you need, each in its own terminal:

```bash
export KUBECONFIG="$PWD/infra/kind/.kubeconfig"
kubectl port-forward service/arguslog-web 5173:8080
kubectl port-forward service/arguslog-api 8081:8081
kubectl port-forward service/arguslog-ingest 8080:8080
kubectl port-forward service/arguslog-landing 5175:8080
kubectl port-forward service/arguslog-mcp 8090:8090
```

| What                   | URL                     | Development credentials                          |
| ---------------------- | ----------------------- | ------------------------------------------------ |
| Dashboard              | `http://localhost:5173` | `demo@arguslog.local` / `demo` after `make seed` |
| API                    | `http://localhost:8081` |                                                  |
| Ingest                 | `http://localhost:8080` |                                                  |
| Keycloak admin console | `http://localhost:8180` | `admin` / `admin`                                |
| MailHog (caught mail)  | `http://localhost:8025` |                                                  |
| Object storage (S3)    | `http://localhost:9000` |                                                  |

These credentials exist only in the development mode. Never expose such an
installation.

`make self-host-down` uninstalls the release **and deletes its data**, including
the data of the development dependencies that `make up` started (it is the same
release).

## Development dependencies vs production

`values-dev.yaml` turns on the `bundled.*` section of the chart. The production
defaults in [`values.yaml`](infra/helm/arguslog/values.yaml) leave it off.

| Topic          | Bundled development mode                                           | Production                                 |
| -------------- | ------------------------------------------------------------------ | ------------------------------------------ |
| PostgreSQL     | One pod, `timescale/timescaledb:latest-pg16`, 2 GiB volume         | External, managed or self-run              |
| Redis          | One pod, `redis:7-alpine`, 1 GiB volume                            | External                                   |
| Object storage | SeaweedFS, 2 GiB volume                                            | External S3-compatible store               |
| Mail           | MailHog catches everything                                         | A real SMTP relay                          |
| Secrets        | `bundled.secrets.create` writes fixed development credentials      | Existing Secrets that you create           |
| Ingress        | Disabled; port forwards                                            | Ingress with TLS                           |
| Realm          | Includes the password-grant client `arguslog-seed` for `make seed` | `keycloak.realm.seedClient.enabled: false` |

## Production installation

### 1. Prerequisites

- A Kubernetes cluster with an ingress controller. The chart does not install one.
- DNS records and TLS certificates for the hosts of api, ingest, web, landing,
  mcp and keycloak.
- PostgreSQL 16 with TimescaleDB, Redis, an S3-compatible bucket and an SMTP relay.
- Container images. The `Images` workflow publishes all seven to
  `ghcr.io/<owner>/arguslog/<name>` on pushes to `main` (tag: commit SHA) and on
  version tags.

### 2. Prepare the databases

`ingest` and `worker` use a role with `BYPASSRLS`; `api` uses the owner role and
runs the migrations. Keycloak has a database of its own and never shares the
application database. The pipeline role and its default privileges must exist
**before** the first migration. Run as a database superuser, with your own
passwords:

```sql
CREATE ROLE arguslog LOGIN PASSWORD '<owner-password>';
CREATE ROLE arguslog_pipeline LOGIN BYPASSRLS PASSWORD '<pipeline-password>';
CREATE DATABASE arguslog OWNER arguslog;
\c arguslog
CREATE EXTENSION IF NOT EXISTS timescaledb;
CREATE EXTENSION IF NOT EXISTS pgcrypto;
CREATE EXTENSION IF NOT EXISTS citext;
GRANT USAGE ON SCHEMA public TO arguslog_pipeline;
ALTER DEFAULT PRIVILEGES FOR ROLE arguslog IN SCHEMA public
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO arguslog_pipeline;
ALTER DEFAULT PRIVILEGES FOR ROLE arguslog IN SCHEMA public
  GRANT USAGE, SELECT, UPDATE ON SEQUENCES TO arguslog_pipeline;
CREATE ROLE keycloak LOGIN PASSWORD '<keycloak-password>';
CREATE DATABASE keycloak OWNER keycloak;
```

The bundled development database makes the owner a superuser; an owner without
superuser rights has not been verified.

Create the object storage bucket as well, with credentials scoped to that bucket
only. Use a separate bucket and separate credentials for every environment.

### 3. Create the Secrets

The chart only reads existing Secrets. You choose their names; the key names are
fixed.

| Values key                                  | Keys in the Secret                                                                                                                                  |
| ------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------- |
| `database.existingSecret`                   | `username`, `password` (owner role)                                                                                                                 |
| `database.pipeline.existingSecret`          | `username`, `password` (`BYPASSRLS` role)                                                                                                           |
| `redis.existingSecret`                      | `url` (`redis://[user:password@]host:port`)                                                                                                         |
| `objectStorage.existingSecret`              | `accessKey`, `secretKey`                                                                                                                            |
| `secrets.existingSecret`                    | environment variable names, see [Application Secret](#application-secret). `ARGUSLOG_ALERTS_SECRET_KEY` is mandatory                                |
| `keycloak.database.existingSecret`          | `username`, `password`                                                                                                                              |
| `keycloak.admin.existingSecret`             | `username`, `password` (bootstrap administrator)                                                                                                    |
| `keycloak.smtp.existingSecret`              | `username`, `password` (required when `keycloak.smtp.auth` is true; the pod gets them as `KEYCLOAK_SMTP_USER` and `KEYCLOAK_SMTP_PASSWORD`)         |
| `keycloak.identityProviders.existingSecret` | optional: any of `GITHUB_CLIENT_ID`, `GITHUB_CLIENT_SECRET`, `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `GITLAB_CLIENT_ID`, `GITLAB_CLIENT_SECRET` |

For example, keeping the values out of the repository:

```bash
kubectl create namespace arguslog
kubectl create secret generic arguslog-database --namespace arguslog \
  --from-literal=username="$DB_USER" --from-literal=password="$DB_PASSWORD"
kubectl create secret generic arguslog-app --namespace arguslog \
  --from-env-file=/path/outside/the/repository/arguslog-app.env
```

While the GHCR packages are private, also create a registry pull Secret
(`kubectl create secret docker-registry`) and name it in `image.pullSecrets`.

### 4. Write the values file

Every empty value that an enabled workload needs stops the rendering with a
message that names it. A starting point:

```yaml
image:
  registry: ghcr.io/<owner>/arguslog
  tag: <commit-sha-or-version-tag>
  pullSecrets:
    - name: ghcr-pull

ingress:
  className: nginx
  hosts:
    api: api.example.com
    ingest: ingest.example.com
    web: app.example.com
    landing: example.com
    mcp: mcp.example.com
    keycloak: auth.example.com
  tls:
    - secretName: arguslog-tls
      hosts:
        - api.example.com
        - ingest.example.com
        - app.example.com
        - example.com
        - mcp.example.com
        - auth.example.com

database:
  url: jdbc:postgresql://db.example.internal:5432/arguslog
  existingSecret: arguslog-database
  pipeline:
    existingSecret: arguslog-pipeline-database
redis:
  existingSecret: arguslog-redis
objectStorage:
  endpoint: https://s3.example.com
  bucket: arguslog-sourcemaps
  existingSecret: arguslog-object-storage
secrets:
  existingSecret: arguslog-app
oidc:
  issuerUrl: https://auth.example.com/realms/arguslog

api:
  env:
    ARGUSLOG_ENVIRONMENT: production
    ARGUSLOG_PLATFORM_ADMINS: you@example.com

keycloak:
  database:
    url: jdbc:postgresql://db.example.internal:5432/keycloak
    existingSecret: arguslog-keycloak-database
  admin:
    existingSecret: arguslog-keycloak-admin
  smtp:
    host: smtp.example.com
    port: 587
    from: noreply@example.com
    existingSecret: arguslog-smtp
```

Set `objectStorage.uploadEndpoint` only when the CLI and browsers reach the
storage under another address than the pods do; presigned upload URLs are then
signed for it.

### 5. Install

```bash
helm upgrade --install arguslog infra/helm/arguslog \
  --namespace arguslog \
  --values my-values.yaml \
  --rollback-on-failure --timeout 10m
kubectl get pods --namespace arguslog
```

Point the DNS records of the `ingress.hosts` entries at the ingress controller.
The `Helm deploy` workflow (`.github/workflows/helm-deploy.yml`, started by
hand) runs the same command. It needs the secret `KUBECONFIG` and the variable
`HELM_VALUES` in the GitHub environment, and an existing namespace and Secrets.

## TLS and ingress

With `ingress.enabled: true` (the default) the chart creates one Ingress with a
host per enabled component. TLS comes from the standard `ingress.tls` entries;
create the certificate Secret yourself (for example with `kubectl create secret
tls`) or with your certificate manager. An empty `publicUrls.<name>` means
`https://<ingress.hosts.name>`. The issuer in `oidc.issuerUrl` must be exactly
the URL browsers use.

The chart sets `CORS_ORIGINS` of the api to the public web and landing URLs.

### Cloudflare in front of the ingress

- Proxy the dashboard, api and Keycloak hosts; leave the ingest host unproxied
  (DNS only), so that events do not take a second hop.
- Use SSL/TLS mode **Full** or stricter; "Flexible" breaks the connection to the
  origin.
- Keep the DKIM, SPF, DMARC and MX records of your mail provider when you edit
  the zone.
- To keep clients from reaching the MCP server around Cloudflare, put
  `CF_ORIGIN_TOKEN` into the application Secret and add a Cloudflare Transform
  Rule that sends the same value in the `x-origin-token` header.
- After a change of the Keycloak theme, purge the Cloudflare cache of the
  Keycloak host. `make purge-keycloak-cache` does that for `auth.arguslog.org`.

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
unless `keycloak.realm.seedClient.enabled` is true. Keep it false in production.
The browser client `arguslog-web` keeps Direct Access Grants **off**.

## Social login (GitHub / Google / GitLab)

GitHub, Google and GitLab sign-in are optional. At every start of Keycloak,
[`configure-idps.sh`](services/keycloak/configure-idps.sh) creates or updates the
identity provider for each pair of client ID and secret it finds, and **removes**
the providers without one.

### Register the OAuth apps

| Provider | Where                                                                                                            | Notes                                                                                                                                                                                                                           |
| -------- | ---------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| GitHub   | <https://github.com/settings/developers> → **New OAuth App**                                                     | One callback URL per app — register a **separate OAuth App per environment** if you run multiple (local + staging + prod). Set Homepage URL = your dashboard origin; Authorization callback URL = the row from the table below. |
| Google   | <https://console.cloud.google.com/apis/credentials> → **Create Credentials → OAuth client ID** (Web application) | Supports multiple Authorized redirect URIs — **one app covers every environment**.                                                                                                                                              |
| GitLab   | <https://gitlab.com/-/user_settings/applications> → **Add new application**                                      | Confidential = yes; scopes = `openid`, `email`, `profile`, `read_user`. Supports multiple Redirect URIs — **one app covers every environment**.                                                                                 |

### Callback URLs

Substitute your Keycloak host; the path is identical across providers:

| Installation   | URL                                                                                |
| -------------- | ---------------------------------------------------------------------------------- |
| Local kind     | `http://localhost:8180/realms/arguslog/broker/{github\|google\|gitlab}/endpoint`   |
| Your own hosts | `https://<keycloak-host>/realms/arguslog/broker/{github\|google\|gitlab}/endpoint` |

### Configure the providers

Create a Secret with the keys listed above, name it in
`keycloak.identityProviders.existingSecret`, run `helm upgrade`, and after every
later change of the Secret run
`kubectl rollout restart deployment/arguslog-keycloak --namespace arguslog`.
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
6. Run `helm upgrade` for the changed values, then restart the api:
   `kubectl rollout restart deployment/arguslog-api --namespace arguslog`.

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

| Key                                                                                                                  | Used by             | Notes                                                            |
| -------------------------------------------------------------------------------------------------------------------- | ------------------- | ---------------------------------------------------------------- |
| `ARGUSLOG_ALERTS_SECRET_KEY`                                                                                         | api, worker         | Base64 of 32 random bytes (`openssl rand -base64 32`). See below |
| `ARGUSLOG_DSN`                                                                                                       | api, ingest, worker | DSN the services report their own errors to                      |
| `RESEND_API_KEY`                                                                                                     | api, worker         | Invitation and alert e-mails. Empty: logged and dropped          |
| `TELEGRAM_BOT_TOKEN`                                                                                                 | worker              | Telegram alerts. Empty: logged and dropped                       |
| `SLACK_SIGNING_SECRET`                                                                                               | api                 | Empty: `/api/v1/slack/commands` rejects everything               |
| `SLACK_CLIENT_SECRET`, `SLACK_OAUTH_STATE_SECRET`                                                                    | api                 | See [Slack](#slack-workspace-integration)                        |
| `CF_ORIGIN_TOKEN`                                                                                                    | mcp                 | See [Cloudflare](#cloudflare-in-front-of-the-ingress)            |
| `STRIPE_API_KEY`, `STRIPE_WEBHOOK_SECRET`, `NOWPAYMENTS_API_KEY`, `NOWPAYMENTS_IPN_SECRET`, `NOWPAYMENTS_PUBLIC_KEY` | api                 | Declared for the removed payment features; leave unset           |

### Optional variables (`api.env`, `ingest.env`, `worker.env`, `mcp.env`)

| Variable                                                                                                                                      | Workload    | Default and meaning                                                                                            |
| --------------------------------------------------------------------------------------------------------------------------------------------- | ----------- | -------------------------------------------------------------------------------------------------------------- |
| `ARGUSLOG_ENVIRONMENT`                                                                                                                        | Java        | `production` in the chart                                                                                      |
| `ARGUSLOG_PLATFORM_ADMINS`                                                                                                                    | api         | comma-separated e-mails of platform administrators; empty means none                                           |
| `RESEND_FROM`                                                                                                                                 | api, worker | `noreply@arguslog.local` (api), `alerts@arguslog.org` (worker): set your own                                   |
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
a changed URL needs a `helm upgrade`, not a new image.

| Site      | Keys                                                                                                                                                                                     |
| --------- | ---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `web`     | `apiBaseUrl`, `ingestBaseUrl`, `keycloakUrl`, `keycloakRealm`, `keycloakClientId`, `release`, `dogfoodDsn`                                                                               |
| `landing` | `apiBaseUrl`, `appBaseUrl`, `release`, `dogfoodDsn`, `statusApiUrl`, `statusIngestUrl`, `statusMcpUrl`, `statusWebUrl`, `statusLandingUrl` (they replace the build-time `VITE_STATUS_*`) |

`web.env` and `landing.env` reach only Caddy, not the browser code.

## Secrets and rotation

Kubernetes does not restart pods when an external Secret changes. After a change,
restart the workloads that read it, for example:

```bash
kubectl rollout restart deployment/arguslog-api deployment/arguslog-worker \
  --namespace arguslog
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
   restart them.
3. For the browser applications, set `web.dogfoodDsn` and `landing.dogfoodDsn`
   and run `helm upgrade`. The browser DSN is visible to every visitor.

## Data retention

The worker purges events beyond the retention of the owner's tier.
`RETENTION_DRY_RUN` is `true` by default: read the log of one run, then set it to
`false` under `worker.env`. Independently of that, a TimescaleDB retention policy
drops `events` chunks older than 365 days.

## Backups

Back up:

1. **The application database**, with
   [`scripts/backup-postgres.sh`](scripts/backup-postgres.sh). See
   [Postgres backups and restore](docs/operations/backup-restore.md).
2. **The Keycloak database** — accounts, rotated passwords and SMTP settings live
   there, and the realm import cannot recreate them. The script does not cover
   it by default; use `pg_dump` / `pg_restore` with a client of the server's
   major version.
3. **The object storage bucket** — losing source maps leaves issues with minified
   frames, but loses no events.
4. **The application Secret**, above all `ARGUSLOG_ALERTS_SECRET_KEY`.

## Upgrades and rollback

`api` runs the Flyway migrations when it starts. Take a backup first, then run
the install command with the new `image.tag`:

```bash
helm upgrade arguslog infra/helm/arguslog --namespace arguslog \
  --values my-values.yaml --rollback-on-failure --timeout 10m
```

The chart takes one `image.tag` for every workload. Check the schema version with
`SELECT version FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 3;`.

To go back to an earlier release:

```bash
helm history arguslog --namespace arguslog
helm rollback arguslog <revision> --namespace arguslog --wait
```

A rollback does not undo database migrations. If the older version cannot work
with the newer schema, restore the backup taken before the upgrade.

## Moving from the earlier single-host container installation

The volumes of that installation are **not** migrated automatically. The
application database can be moved with the backup scripts; they need
`pg_dump`, `pg_restore`, `psql`, `gzip`, the `aws` CLI and an S3-compatible
bucket to pass the dump through.

1. With the old PostgreSQL still running and the old services stopped, run
   `scripts/backup-postgres.sh` against it.
2. [Prepare the new databases](#2-prepare-the-databases).
3. Before installing the chart, run `scripts/restore-postgres.sh` with a
   `TARGET_DATABASE_URL` that connects as the owner role, so that the pipeline
   role gets its privileges on the restored tables.
4. Install the chart.
5. Compare the row counts with the `row-counts-*.txt` file of the backup.

The variables of both scripts are described in
[Postgres backups and restore](docs/operations/backup-restore.md). The weekly
restore check covers an ordinary table only; a restore of the TimescaleDB
`events` hypertable has not been verified, so keep the old volumes until you have
checked the result.

Not automated at all:

- Keycloak users and settings. Users who register again with the same e-mail
  address get their existing dashboard account.
- Source maps: copy the bucket contents with an S3 tool.
- Encrypted alert destinations and Slack connections, if the old installation
  ran without `ARGUSLOG_ALERTS_SECRET_KEY`: create them again.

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
on pushes to `dev` and on pull requests that touch the chart, the cluster
scripts, a Dockerfile or Keycloak.

For your own deployment pipelines, the only contract is "Flyway must succeed
before the API reports ready". Waiting for `/actuator/health/readiness` to return
`UP` is sufficient.

## Troubleshooting

- **`helm` stops with `<key> is required`** — set that value.
- **Pods stay in `ImagePullBackOff`** — check `image.registry`, `image.tag` and
  `image.pullSecrets`.
- **`column "plan" does not exist`** — you upgraded directly from a v1.x
  install to v2.x without running the V29 backfill. Run `flyway migrate`
  manually before starting the new api.
- **Web shows a blank page** — open `https://<web-host>/runtime-config.js` and
  check the URLs; correct `publicUrls` or `ingress.hosts` and run `helm upgrade`.
- **Admin grants don't take effect** — the daily cron downgrades expired
  grants; if a user complains their tier dropped, check `users.tier_expires_at`
  vs `NOW()` in Postgres. A grant with `months=0` has
  `tier_expires_at IS NULL` and never expires.
- **CORS errors on the dashboard** — the api allows the public web and landing
  URLs. Check `publicUrls`, or set `CORS_ORIGINS` under `api.env` to your exact
  origins (scheme + host + port, no trailing slash).
