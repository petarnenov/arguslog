#!/usr/bin/env bash
# Builds every image, installs the whole chart with values-dev.yaml in the local kind cluster and
# checks the health endpoints. Shared by the Makefile and the self-host smoke workflow.
#
# Usage: bash infra/kind/self-host.sh test|down

set -euo pipefail
# shellcheck source=infra/kind/common.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

# image name, Dockerfile, deployment component
IMAGES=(
  "api services/api/Dockerfile api"
  "ingest services/ingest/Dockerfile ingest"
  "worker services/worker/Dockerfile worker"
  "web apps/web/Dockerfile web"
  "landing apps/landing/Dockerfile landing"
  "mcp-server packages/mcp-server/Dockerfile mcp"
  "keycloak services/keycloak/Dockerfile keycloak"
)
# Host ports of the publicUrls in values-dev.yaml.
PUBLIC_PORTS=(8081 8080 5173 5175 8090)

build_and_install() {
  local had_release=false entry image dockerfile component
  ensure_cluster
  if release_exists; then had_release=true; fi
  for entry in "${IMAGES[@]}"; do
    read -r image dockerfile component <<<"$entry"
    load_image "$image" "$dockerfile"
  done
  install_release
  if [ "$had_release" = true ]; then
    for entry in "${IMAGES[@]}"; do
      read -r image dockerfile component <<<"$entry"
      restart_deployment "$component"
    done
  fi
}

check_health() {
  local runtime_config
  # The worker has no service; its readiness probe decides the rollout.
  kc rollout status "deployment/${RELEASE}-worker" --timeout=10m
  forward api 8081 8081
  forward ingest 8080 8080
  forward web 5173 8080
  forward landing 5175 8080
  forward mcp 8090 8090
  wait_for_url http://localhost:8081/actuator/health/readiness
  wait_for_url http://localhost:8080/actuator/health
  wait_for_url http://localhost:5173/healthz
  wait_for_url http://localhost:5175/healthz
  wait_for_url http://localhost:8090/healthz
  # Keycloak is published through a node port; its health endpoints are not.
  wait_for_url http://localhost:8180/realms/arguslog
  runtime_config="$(curl -fsS http://localhost:5173/runtime-config.js)"
  [[ "$runtime_config" == *__ARGUSLOG_CONFIG__* ]] ||
    fail "runtime-config.js of web does not assign __ARGUSLOG_CONFIG__"
}

run_test() {
  local port
  for port in "${PUBLIC_PORTS[@]}"; do require_free_port "$port"; done
  trap stop_forwards_and_report EXIT
  build_and_install
  check_health
  echo "✓ The self-hosted installation is healthy."
}

# Uninstalling removes the volume claims of the chart, so the data goes with it.
down() {
  if ! cluster_exists; then
    echo "No kind cluster '${CLUSTER_NAME}': nothing to remove."
    return 0
  fi
  export_kubeconfig
  hm uninstall "$RELEASE" --ignore-not-found --wait
}

case "${1:-}" in
  test) run_test ;;
  down) down ;;
  *) fail "Usage: bash infra/kind/self-host.sh test|down" ;;
esac
