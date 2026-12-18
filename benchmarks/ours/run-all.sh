#!/usr/bin/env bash
# One command for our side: build CAVS Mesh's library and the harness, then run every
# platform back to back (macOS, iOS simulator, Android emulator). The models come from
# the CAVS DB server `models/serve.sh` runs (http://127.0.0.1:8787; IAG_SOURCE to change).
#
#   benchmarks/ours/run-all.sh [--quiet-machine] [extra bench_ours.py args]
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
"$HERE/fetch-natives.sh"
"$HERE/harness/build.sh"
"$HERE/check-server.sh"
for p in macos iossim android; do
  python3 "$HERE/bench_ours.py" --platform "$p" "$@"
done
