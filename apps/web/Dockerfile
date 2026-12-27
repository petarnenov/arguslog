# syntax=docker/dockerfile:1.7

# Build stage — pnpm install of the entire workspace because @arguslog/sdk-browser and
# @arguslog/sdk-react are workspace deps; pnpm needs to resolve the link before vite can compile.
FROM node:22-alpine AS builder
WORKDIR /workspace

# Enable pnpm 9 via corepack (no manual npm install -g; matches the version pinned in
# package.json's "packageManager" field).
RUN corepack enable && corepack prepare pnpm@9.10.0 --activate

# Install workspace deps in a separate layer for caching. Bring in just the manifest files first
# so source-only edits don't bust the install cache.
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml turbo.json .npmrc* ./
COPY apps/web/package.json ./apps/web/
COPY apps/landing/package.json ./apps/landing/
COPY packages/eslint-config/package.json ./packages/eslint-config/
COPY packages/sdk-browser/package.json ./packages/sdk-browser/
COPY packages/sdk-core/package.json ./packages/sdk-core/
COPY packages/sdk-node/package.json ./packages/sdk-node/
COPY packages/sdk-react/package.json ./packages/sdk-react/
COPY packages/sdk-react-native/package.json ./packages/sdk-react-native/
COPY packages/tsconfig/package.json ./packages/tsconfig/
COPY cli/package.json ./cli/
COPY e2e/package.json ./e2e/
COPY scripts/package.json ./scripts/

RUN pnpm install --frozen-lockfile

# Now bring in sources and build.
COPY apps/web ./apps/web
COPY packages ./packages

# Build-time public env, passed as VITE_* build args. The values are baked into
# the static bundle; rebuilds are required to change them.
ARG VITE_API_BASE_URL
ARG VITE_KEYCLOAK_URL
ARG VITE_KEYCLOAK_REALM
ARG VITE_KEYCLOAK_CLIENT_ID
ARG VITE_DOGFOOD_DSN
ARG VITE_RELEASE
ENV VITE_API_BASE_URL=$VITE_API_BASE_URL
ENV VITE_KEYCLOAK_URL=$VITE_KEYCLOAK_URL
ENV VITE_KEYCLOAK_REALM=$VITE_KEYCLOAK_REALM
ENV VITE_KEYCLOAK_CLIENT_ID=$VITE_KEYCLOAK_CLIENT_ID
ENV VITE_DOGFOOD_DSN=$VITE_DOGFOOD_DSN
ENV VITE_RELEASE=$VITE_RELEASE

RUN pnpm --filter @arguslog/sdk-core build \
 && pnpm --filter @arguslog/sdk-browser build \
 && pnpm --filter @arguslog/sdk-react build \
 && pnpm --filter @arguslog/web build

# Runtime stage — Caddy serves the static bundle with SPA fallback so deep links like
# /orgs/acme/issues don't 404 on hard refresh. The Helm chart mounts /srv/runtime-config.js from a
# ConfigMap, so one image serves any api / Keycloak / ingest address without a rebuild; without
# the mount the empty file shipped with the bundle leaves the build-time values in effect.
FROM caddy:2.8-alpine AS runtime
COPY --from=builder /workspace/apps/web/dist /srv
COPY apps/web/Caddyfile /etc/caddy/Caddyfile
# The upstream binary carries a file capability, which makes exec fail when all capabilities are
# dropped and privilege escalation is off. Caddy writes under /config and /data.
RUN setcap -r /usr/bin/caddy && chown -R 10001:10001 /config /data
USER 10001

# The Caddyfile reads $PORT via {$PORT:8080}.
ENV PORT=8080
EXPOSE 8080
