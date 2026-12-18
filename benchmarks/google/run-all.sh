#!/usr/bin/env bash
# One command for the whole Google side: fetch, build, then run every platform back to
# back (macOS, iOS simulator, Android emulator with the Gallery app).
#
#   benchmarks/google/run-all.sh [--quiet-machine] [extra bench_google.py args]
#
# Pass --quiet-machine only for the final run on a machine with nothing else running.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
"$HERE/fetch-models.sh"
"$HERE/fetch-google.sh"
"$HERE/harness/build.sh"
for p in macos iossim; do
  python3 "$HERE/bench_google.py" --platform "$p" "$@"
done
python3 "$HERE/bench_google.py" --platform android --gallery-app "$@"
