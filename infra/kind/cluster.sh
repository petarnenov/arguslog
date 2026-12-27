#!/usr/bin/env bash
# Development dependencies in the local kind cluster: PostgreSQL, Redis, object storage, MailHog and
# Keycloak. The application services run on the host.
#
# Usage: bash infra/kind/cluster.sh up|down|delete|restart|logs|ps

set -euo pipefail
# shellcheck source=infra/kind/common.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

up() {
  local had_release=false
  ensure_cluster
  if release_exists; then had_release=true; fi
  load_image keycloak services/keycloak/Dockerfile
  install_release \
    --set api.enabled=false --set ingest.enabled=false --set worker.enabled=false \
    --set web.enabled=false --set landing.enabled=false --set mcp.enabled=false
  if [ "$had_release" = true ]; then restart_deployment keycloak; fi
}

# Removes what runs and keeps the volume claims and secrets, so the next `up` finds the data.
down() {
  if ! cluster_exists; then
    echo "No kind cluster '${CLUSTER_NAME}': nothing to stop."
    return 0
  fi
  export_kubeconfig
  # Foreground: the pods are gone before a later `up` mounts the same volumes again.
  kc delete deployments,services,ingresses --selector "$SELECTOR" --cascade=foreground \
    --ignore-not-found
}

restart() {
  require_cluster
  kc rollout restart deployment --selector "$SELECTOR"
  kc rollout status deployment --selector "$SELECTOR" --timeout=10m
}

logs() {
  require_cluster
  kc logs --follow --selector "$SELECTOR" --all-containers --prefix --tail=100 \
    --max-log-requests=20
}

status() {
  require_cluster
  kc get pods,services,persistentvolumeclaims --selector "$SELECTOR"
}

case "${1:-}" in
  up) up ;;
  down) down ;;
  delete) delete_cluster ;;
  restart) restart ;;
  logs) logs ;;
  ps) status ;;
  *) fail "Usage: bash infra/kind/cluster.sh up|down|delete|restart|logs|ps" ;;
esac
