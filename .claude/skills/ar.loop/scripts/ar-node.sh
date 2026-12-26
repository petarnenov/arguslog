#!/bin/sh
# Run an ar.loop script with a node >= 18, also when PATH has none:
# falls back to homebrew, local and the highest nvm build.
set -eu

dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
script=${1:-}
[ -n "$script" ] || { echo "usage: ar-node.sh <script.mjs> [args...]" >&2; exit 2; }
shift || true
[ -f "$script" ] || script="$dir/$script"

find_node() {
    for candidate in node /opt/homebrew/bin/node /usr/local/bin/node /usr/bin/node; do
        if command -v "$candidate" >/dev/null 2>&1; then
            command -v "$candidate"
            return 0
        fi
    done
    for candidate in \
        $(ls -d "$HOME"/.nvm/versions/node/*/bin/node 2>/dev/null | sort -Vr) \
        $(ls -d /home/*/.nvm/versions/node/*/bin/node 2>/dev/null | sort -Vr) \
        $(ls -d /root/.nvm/versions/node/*/bin/node 2>/dev/null | sort -Vr); do
        if [ -x "$candidate" ]; then
            printf '%s\n' "$candidate"
            return 0
        fi
    done
    return 1
}

node=$(find_node || true)
[ -n "$node" ] || { echo "LESSONS=FAIL no node >= 18 found (install node or add it to PATH)" >&2; exit 127; }
exec "$node" "$script" "$@"
