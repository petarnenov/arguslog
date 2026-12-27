#!/usr/bin/env bash
# Shared by the scripts that drive the local kind cluster. Sourced, never executed: the caller sets
# its own shell options.
#
# Every kubectl and helm call goes through a kubeconfig file of this repository and names its
# context, so ~/.kube/config and the current context of the developer stay untouched.

REPO_ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)"
CLUSTER_NAME=arguslog
CLUSTER_CONTEXT="kind-${CLUSTER_NAME}"
RELEASE=arguslog
NAMESPACE=default
CHART="${REPO_ROOT}/infra/helm/arguslog"
LOCAL_VALUES_FILE="${CHART}/values-local.yaml"
KUBECONFIG_FILE="${REPO_ROOT}/infra/kind/.kubeconfig"
SELECTOR="app.kubernetes.io/instance=${RELEASE}"
KUBECTL_ARGS=(--kubeconfig "$KUBECONFIG_FILE" --context "$CLUSTER_CONTEXT" --namespace "$NAMESPACE")
HELM_ARGS=(--kubeconfig "$KUBECONFIG_FILE" --kube-context "$CLUSTER_CONTEXT" --namespace "$NAMESPACE")
# Parallel arrays: the arguments of each port forward and the process that serves it.
FORWARDS=()
FORWARD_PIDS=()

kc() { kubectl "${KUBECTL_ARGS[@]}" "$@"; }
hm() { helm "${HELM_ARGS[@]}" "$@"; }

fail() {
  echo "✗ $1" >&2
  exit 1
}

cluster_exists() {
  local clusters
  clusters="$(kind get clusters)" || fail "kind cannot list clusters. Is Docker running?"
  grep -qx "$CLUSTER_NAME" <<<"$clusters"
}

export_kubeconfig() {
  kind export kubeconfig --name "$CLUSTER_NAME" --kubeconfig "$KUBECONFIG_FILE"
}

ensure_cluster() {
  if cluster_exists; then
    export_kubeconfig
  else
    kind create cluster --name "$CLUSTER_NAME" --config "${REPO_ROOT}/infra/kind/cluster.yaml" \
      --kubeconfig "$KUBECONFIG_FILE" --wait 120s
  fi
}

require_cluster() {
  cluster_exists || fail "There is no kind cluster '${CLUSTER_NAME}'. Run: make up"
  export_kubeconfig
}

delete_cluster() {
  if cluster_exists; then
    kind delete cluster --name "$CLUSTER_NAME" --kubeconfig "$KUBECONFIG_FILE"
  fi
  rm -f "$KUBECONFIG_FILE"
}

release_exists() {
  hm status "$RELEASE" >/dev/null 2>&1
}

# Arguments: image name, Dockerfile path from the repository root.
load_image() {
  local image="arguslog/$1:dev"
  docker build -t "$image" -f "${REPO_ROOT}/$2" "$REPO_ROOT"
  kind load docker-image "$image" --name "$CLUSTER_NAME"
}

# The uncommitted values-local.yaml, when the developer has one, overrides values-dev.yaml.
install_release() {
  local values=(--values "${CHART}/values-dev.yaml")
  if [ -f "$LOCAL_VALUES_FILE" ]; then values+=(--values "$LOCAL_VALUES_FILE"); fi
  hm upgrade --install "$RELEASE" "$CHART" "${values[@]}" \
    --wait --timeout 15m "$@"
}

# A rebuilt image keeps its tag, so only a restart makes a running deployment use it.
restart_deployment() {
  kc rollout restart "deployment/${RELEASE}-$1"
  kc rollout status "deployment/${RELEASE}-$1" --timeout=10m
}

require_free_port() {
  local status=0
  curl -s -o /dev/null --max-time 2 "http://localhost:$1" || status=$?
  # 7: connection refused, so nothing listens. Anything else would answer instead of the cluster.
  [ "$status" -eq 7 ] || fail "Port $1 is in use. Stop the process that listens on it and run again."
}

# Arguments: component, host port, service port.
forward() {
  require_free_port "$2"
  FORWARDS+=("$1 $2 $3")
  open_forward "$((${#FORWARDS[@]} - 1))"
}

# Argument: index in FORWARDS.
open_forward() {
  local component host_port service_port
  read -r component host_port service_port <<<"${FORWARDS[$1]}"
  # kubectl itself, not kc: the recorded process id has to be the one to stop.
  kubectl "${KUBECTL_ARGS[@]}" port-forward "service/${RELEASE}-${component}" \
    "${host_port}:${service_port}" >/dev/null &
  FORWARD_PIDS[$1]=$!
}

# A port forward ends at the first connection after its pod is gone.
reopen_ended_forwards() {
  local index
  for index in "${!FORWARD_PIDS[@]}"; do
    if ! kill -0 "${FORWARD_PIDS[$index]}" 2>/dev/null; then open_forward "$index"; fi
  done
}

list_forwarded_services() {
  local spec services=()
  for spec in "${FORWARDS[@]}"; do services+=("${RELEASE}-${spec%% *}"); done
  kc get services "${services[@]}" --ignore-not-found --output name --request-timeout=5s
}

# Returns once a forwarded service is gone. The services are looked up in every round because an idle
# port forward outlives the service it was opened to.
keep_forwards_open() {
  local services failed_lookups=0
  while [ "$failed_lookups" -lt 15 ]; do
    if services="$(list_forwarded_services 2>/dev/null)"; then
      failed_lookups=0
      [ "$(grep -c . <<<"$services")" -eq "${#FORWARDS[@]}" ] || return 0
      reopen_ended_forwards
    else
      failed_lookups=$((failed_lookups + 1))
    fi
    sleep 2
  done
  fail "The cluster '${CLUSTER_NAME}' does not answer. Is Docker running?"
}

wait_for_url() {
  local attempt
  for attempt in $(seq 1 30); do
    if curl -fs -o /dev/null --max-time 5 "$1"; then
      echo "✓ $1"
      return 0
    fi
    sleep 2
  done
  fail "$1 did not answer"
}

print_diagnostics() {
  local component
  kc get pods || true
  for component in api ingest worker web keycloak; do
    echo "── ${component} ──"
    kc logs "deployment/${RELEASE}-${component}" --tail=150 || true
  done
}

# Trap target of the check scripts.
stop_forwards_and_report() {
  local status=$?
  if [ "${#FORWARD_PIDS[@]}" -gt 0 ]; then
    kill "${FORWARD_PIDS[@]}" 2>/dev/null || true
  fi
  if [ "$status" -ne 0 ]; then
    print_diagnostics
  fi
}
