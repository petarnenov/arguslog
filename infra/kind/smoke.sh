#!/usr/bin/env bash
# End-to-end check of an installation made by self-host.sh: seeds a user, project and events, uploads
# a source map through the CLI, sends an event through ingest and reads the resolved frame from api.
#
# Requires: curl, jq, uuidgen, and `pnpm install` run in the repository.
# Usage: bash infra/kind/smoke.sh

set -euo pipefail
# shellcheck source=infra/kind/common.sh
source "$(dirname -- "${BASH_SOURCE[0]}")/common.sh"

API_URL=http://localhost:8081
INGEST_URL=http://localhost:8080
BUNDLE_PATH=assets/smoke.min.js
ORIGINAL_SOURCE=src/smoke.ts

api() {
  curl -fsS "${API_URL}$1" -H "Authorization: Bearer ${TOKEN}" "${@:2}"
}

# Succeeds once the sent event is stored with its first frame mapped to the original source.
resolved_frame_is_stored() {
  local issue_id
  for issue_id in $(api "/api/v1/projects/${PROJECT_ID}/issues?limit=100" | jq -r '.data[].id'); do
    if api "/api/v1/projects/${PROJECT_ID}/issues/${issue_id}/events" |
      jq -e --arg event "$EVENT_ID" --arg source "$ORIGINAL_SOURCE" '
        .data[].payload | select(.eventId == $event) |
        .exception.values[0].stacktrace.frames[0] |
        select(.originalFilename == $source and .originalLineno == 1)' >/dev/null; then
      return 0
    fi
  done
  return 1
}

trap stop_forwards_and_report EXIT
cd "$REPO_ROOT"
require_cluster
forward api 8081 8081
forward ingest 8080 8080
wait_for_url "${API_URL}/actuator/health/readiness"
wait_for_url "${INGEST_URL}/actuator/health"

bash scripts/seed-demo.sh
pnpm --filter "@arguslog/cli..." build

TOKEN="$(cat e2e/.local-runner-pat)"
ORG_ID="$(api /api/v1/orgs | jq -er 'map(select(.name == "Demo Org"))[0].id')"
PROJECT_ID="$(api "/api/v1/orgs/${ORG_ID}/projects" | jq -er 'map(select(.name == "Demo App"))[0].id')"
DSN_PUBLIC="$(api "/api/v1/projects/${PROJECT_ID}/keys" | jq -er '.[0].dsnPublic')"
RELEASE_VERSION="smoke-$(date +%s)"
RELEASE_ID="$(api "/api/v1/projects/${PROJECT_ID}/releases" -X POST \
  -H 'Content-Type: application/json' \
  -d "$(jq -n --arg version "$RELEASE_VERSION" '{version: $version}')" | jq -er '.id')"

SOURCE_MAP="$(mktemp)"
# One mapping: line 1, column 0 of the bundle is line 1, column 0 of the original source.
jq -n --arg source "$ORIGINAL_SOURCE" \
  '{version: 3, sources: [$source], names: [], mappings: "AAAA"}' >"$SOURCE_MAP"
ARGUSLOG_TOKEN="$TOKEN" ARGUSLOG_API_URL="$API_URL" node cli/dist/bin.js sourcemaps upload \
  "$SOURCE_MAP" --project "$PROJECT_ID" --release "$RELEASE_ID" --name "$BUNDLE_PATH"
rm -f "$SOURCE_MAP"

EVENT_ID="$(uuidgen | tr '[:upper:]' '[:lower:]')"
curl -fsS -o /dev/null -X POST "${INGEST_URL}/api/${PROJECT_ID}/events" \
  -H "X-Arguslog-Auth: Arguslog DSN ${DSN_PUBLIC}" \
  -H 'Content-Type: application/json' \
  -d "$(jq -n --arg event "$EVENT_ID" --arg release "$RELEASE_VERSION" \
    --arg frame "http://localhost:5173/${BUNDLE_PATH}" --argjson now "$(date +%s)" '{
      eventId: $event,
      timestamp: $now,
      platform: "javascript",
      sdk: { name: "@arguslog/smoke", version: "1.0.0" },
      level: "error",
      release: $release,
      exception: { values: [ {
        type: "SmokeError",
        value: "source map smoke check",
        stacktrace: { frames: [ { filename: $frame, lineno: 1, colno: 0 } ] }
      } ] }
    }')"

for attempt in $(seq 1 30); do
  if resolved_frame_is_stored; then
    echo "✓ The event is stored with its frame resolved to ${ORIGINAL_SOURCE}."
    exit 0
  fi
  sleep 2
done
fail "The event did not appear with a resolved frame."
