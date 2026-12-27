# Arguslog — dev orchestration
#
# Single entry point: `make dev` brings up infra in a local kind cluster, then opens an mprocs TUI
# with api, ingest, worker, and web panels. Quit mprocs with `q` to stop the
# JVM services and web; infra keeps running until `make down`.

SHELL          := /bin/bash
.SHELLFLAGS    := -eu -o pipefail -c
MAKEFLAGS      += --no-print-directory

CLUSTER        := bash infra/kind/cluster.sh
SELF_HOST      := bash infra/kind/self-host.sh
HOST_ENV       := . infra/kind/host-env.sh
GRADLE         := ./gradlew --console=plain
PNPM           := pnpm

.DEFAULT_GOAL  := dev

.PHONY: help dev up down stop restart fresh logs ps \
        api ingest worker web build-sdks \
        install e2e-install e2e \
        build lint typecheck test python-test python-lint \
        purge-keycloak-cache \
        self-host-test self-host-down \
        clean reset doctor seed demo

## ─── Top-level ─────────────────────────────────────────────────────────────

help: ## Show this help
	@awk 'BEGIN{FS=":.*##"; printf "\nArguslog dev targets:\n"} /^[a-zA-Z0-9_-]+:.*##/ {printf "  \033[36m%-16s\033[0m %s\n", $$1, $$2}' $(MAKEFILE_LIST)
	@echo ""

dev: doctor install build-sdks up ## Start the full stack: doctor → install → build-sdks → up → mprocs
	@command -v mprocs >/dev/null || { echo "mprocs not installed. Run: brew install mprocs"; exit 1; }
	@echo "▶ Starting api / ingest / worker / web (quit mprocs with 'q')"
	@# Source .env.local if present so each developer can keep personal env (e.g.
	@# ARGUSLOG_PLATFORM_ADMINS) out of the committed mprocs.yaml. Gitignored.
	@if [ -f .env.local ]; then \
		echo "▶ Loading .env.local"; \
		set -a; . ./.env.local; set +a; \
		mprocs --config mprocs.yaml; \
	else \
		mprocs --config mprocs.yaml; \
	fi

## ─── Infra (kind cluster) ──────────────────────────────────────────────────

up: ## Start Postgres/Redis/Keycloak/object storage/MailHog in kind and wait until ready
	@$(CLUSTER) up

down: ## Stop the infra workloads in kind (data preserved)
	@$(CLUSTER) down

stop: down ## Stop EVERYTHING: infra + dev servers (5173/8080/8081/8082) + Gradle daemons + mprocs
	@echo "▶ Killing dev servers on ports 5173/8080/8081/8082..."
	@for port in 5173 8080 8081 8082; do \
		pid=$$(lsof -ti tcp:$$port 2>/dev/null || true); \
		if [ -n "$$pid" ]; then echo "  :$$port → pid $$pid"; kill $$pid 2>/dev/null || true; fi; \
	done
	@echo "▶ Stopping Gradle daemons..."
	@$(GRADLE) --stop >/dev/null 2>&1 || true
	@echo "▶ Stopping mprocs..."
	@pkill -x mprocs 2>/dev/null || true
	@echo "✓ All stopped"

restart: ## Restart the infra workloads
	@$(CLUSTER) restart

fresh: ## Recreate infra from scratch — deletes the kind cluster with its data, brings up
	@$(CLUSTER) delete
	@$(CLUSTER) up

logs: ## Tail infra logs
	@$(CLUSTER) logs

ps: ## Show infra pods, services and volume claims
	@$(CLUSTER) ps

## ─── Individual services (run in foreground) ───────────────────────────────

api: ## Run arguslog-api in foreground (port 8081)
	@$(HOST_ENV) && $(GRADLE) :services:api:run

ingest: ## Run arguslog-ingest in foreground (port 8080)
	@$(GRADLE) :services:ingest:run

worker: ## Run arguslog-worker in foreground (port 8082)
	@$(HOST_ENV) && $(GRADLE) :services:worker:run

web: build-sdks ## Run web app in foreground (Vite, port 5173)
	@$(PNPM) --filter @arguslog/web dev

build-sdks: ## Build workspace SDKs so Vite can resolve them (tsc-incremental, fast on reruns)
	@# Drop stale tsbuildinfo when dist/ went missing externally — tsc's
	@# incremental cache keys off source mtimes only, so it'd otherwise say
	@# "Done" without emitting and leave Vite without sdk-browser types.
	@for p in packages/sdk-core packages/sdk-browser packages/sdk-node packages/sdk-react packages/sdk-react-native; do \
		if [ ! -f "$$p/dist/index.d.ts" ]; then rm -f "$$p/tsconfig.build.tsbuildinfo"; fi; \
	done
	@# `...sdk-react` means "sdk-react AND its workspace deps" — pnpm builds
	@# them in topological order so sdk-browser finishes before sdk-react needs it.
	@$(PNPM) --filter "@arguslog/sdk-react..." build

## ─── Setup / dependencies ──────────────────────────────────────────────────

install: ## Install pnpm workspaces
	@$(PNPM) install

e2e-install: ## Install Playwright browsers
	@$(PNPM) e2e:install

## ─── Quality gates ─────────────────────────────────────────────────────────

build: ## Full build (Gradle + Turbo)
	@$(GRADLE) build
	@$(PNPM) build

lint: ## Lint all workspaces (TS only; Gradle has its own)
	@$(PNPM) lint

typecheck: ## Type-check all TS workspaces
	@$(PNPM) typecheck

test: ## Run all tests (Gradle + Vitest + pytest)
	@$(GRADLE) test
	@$(PNPM) test
	@$(MAKE) python-test

python-test: ## Run python-sdk tests (uv + pytest)
	@cd python-sdk && uv run pytest

python-lint: ## Run ruff over python-sdk
	@cd python-sdk && uv run ruff check . && uv run ruff format --check .

preflight: ## Mirror CI's must-pass gates: prettier + eslint + tsc (read-only; non-zero on drift)
	@# Runs the exact three checks the `PR` workflow's `JS — lint, typecheck, test`
	@# job runs first. Read-only by design: if `format:check` fails, run the printed
	@# `make preflight-fix` to auto-rewrite, then re-run `make preflight` to confirm.
	@echo "▶ Prettier (format:check)…"
	@$(PNPM) format:check || { echo "✗ Prettier drift. Run: make preflight-fix"; exit 1; }
	@echo "▶ ESLint…"
	@$(PNPM) lint
	@echo "▶ TypeScript (typecheck)…"
	@$(PNPM) typecheck
	@echo "✓ Preflight green — CI's JS job should pass."

preflight-fix: ## Auto-fix what `preflight` would flag: prettier --write, then re-run preflight
	@# Prettier is the only auto-fixable gate. ESLint warnings are typically intentional
	@# (e.g. `no-console` in SDKs that legitimately need it); we don't auto-`--fix` them
	@# here so the dev sees what the rule wants before silently mutating their code.
	@echo "▶ Prettier --write…"
	@$(PNPM) format
	@$(MAKE) preflight

e2e: ## Run Playwright e2e suite
	@$(PNPM) e2e

## ─── CDN cache ─────────────────────────────────────────────────────────────

purge-keycloak-cache: ## Purge Cloudflare cache for auth.arguslog.org (theme/CSS updates)
	@# KC's resource URL hash is build-time-stable for a given KC version, so CF serves the
	@# same URL for 30 days across multiple deploys (default Cache-Control: max-age=2592000).
	@# `KC_SPI_THEME_STATIC_MAX_AGE=3600` in the Dockerfile drops that to 1h as a safety net,
	@# but explicit purge here is the instant-feedback path so a deployer sees their changes
	@# immediately. Purge-by-hostname is free-tier-supported (unlike purge-by-URL-prefix).
	@command -v curl >/dev/null || { echo "✗ curl required"; exit 1; }
	@command -v jq >/dev/null   || { echo "✗ jq required"; exit 1; }
	@# Load CLOUDFLARE_API_TOKEN + CLOUDFLARE_ZONE_ID from .env if not already in env.
	@if [ -f .env ]; then set -a; . ./.env; set +a; fi; \
	if [ -z "$$CLOUDFLARE_API_TOKEN" ]; then \
	  echo "✗ CLOUDFLARE_API_TOKEN unset (add to .env — see .env.example for setup)"; exit 1; \
	fi; \
	if [ -z "$$CLOUDFLARE_ZONE_ID" ]; then \
	  echo "✗ CLOUDFLARE_ZONE_ID unset (add to .env — see .env.example for setup)"; exit 1; \
	fi; \
	echo "▶ Purging auth.arguslog.org from Cloudflare cache..."; \
	response=$$(curl -sS -X POST \
	  "https://api.cloudflare.com/client/v4/zones/$$CLOUDFLARE_ZONE_ID/purge_cache" \
	  -H "Authorization: Bearer $$CLOUDFLARE_API_TOKEN" \
	  -H "Content-Type: application/json" \
	  --data '{"hosts": ["auth.arguslog.org"]}'); \
	success=$$(printf '%s' "$$response" | jq -r '.success // false'); \
	if [ "$$success" = "true" ]; then \
	  echo "✓ Cache purged for auth.arguslog.org"; \
	else \
	  echo "✗ Purge failed:"; printf '%s\n' "$$response" | jq .; exit 1; \
	fi

## ─── Self-host ─────────────────────────────────────────────────────────────

self-host-test: ## Install the whole chart in kind from local images + check every health endpoint
	@$(SELF_HOST) test

self-host-down: ## Uninstall the chart and drop its data (same release as `make up`)
	@$(SELF_HOST) down

## ─── Cleanup ───────────────────────────────────────────────────────────────

clean: ## Remove build artifacts (keep node_modules, keep infra data)
	@$(PNPM) clean || true
	@$(GRADLE) clean || true

reset: ## Nuke everything: kind cluster with its data, build artifacts, node_modules
	@$(CLUSTER) delete
	@rm -rf node_modules .turbo
	@$(GRADLE) clean || true
	@find . -type d \( -name "node_modules" -o -name ".turbo" -o -name "build" -o -name "dist" \) -prune -exec rm -rf {} + 2>/dev/null || true

doctor: ## Verify required tools are installed; exit non-zero on misses with OS-specific install commands
	@bash scripts/doctor.sh

seed: ## Seed a demo Keycloak user + org + project + 8-12 synthetic events. Run after `make` is up.
	@bash scripts/seed-demo.sh

e2e-local: ## Run e2e suite against local stack (reads PAT from e2e/.local-runner-pat; auto-set by `make seed`).
	@pnpm --filter @arguslog/e2e test:dev

e2e-staging: ## Run e2e suite against staging (reads PAT from e2e/.staging-runner-pat; --workers=1 for regular-tier org cap).
	@pnpm --filter @arguslog/e2e test:staging-headless

demo: ## Full reset → fresh infra → start dev stack → auto-seed demo data
	@$(MAKE) reset
	@$(MAKE) fresh
	@echo ""
	@echo "▶ Demo seed will auto-run as soon as api becomes healthy."
	@echo "  Seed output → /tmp/arguslog-seed.log (tail it from another terminal)."
	@echo ""
	@# Background watcher: polls api readiness up to ~4 minutes, runs seed once it
	@# answers, exits. Inherits the parent shell's process group so a clean mprocs
	@# 'q' lets it finish; Ctrl-C in the foreground kills the whole subtree.
	@( \
	  for i in $$(seq 1 120); do \
	    if curl -fsS http://localhost:8081/actuator/health/readiness >/dev/null 2>&1; then \
	      printf '[demo] api ready after %ds; running seed…\n' $$((i * 2)) > /tmp/arguslog-seed.log; \
	      bash scripts/seed-demo.sh >> /tmp/arguslog-seed.log 2>&1 \
	        || echo "[demo] seed failed — inspect /tmp/arguslog-seed.log" >> /tmp/arguslog-seed.log; \
	      break; \
	    fi; \
	    sleep 2; \
	  done; \
	) &
	@# Pre-seed the platform-admin allowlist with the demo email so the auto-seeded
	@# `demo@arguslog.local` lands on a stack that surfaces the Admin sidebar item
	@# out of the box. Demo-only by design: plain `make` / `make dev` don't go
	@# through this recipe and stay admin-less. Override-friendly (developer's
	@# shell or `.env.local` wins because `dev` sources it after this var is set).
	@ARGUSLOG_PLATFORM_ADMINS="$${ARGUSLOG_PLATFORM_ADMINS:-demo@arguslog.local}" $(MAKE)
