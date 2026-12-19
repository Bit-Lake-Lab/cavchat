#!/usr/bin/env bash
# Both sides, one platform at a time (Google, then ours, on macOS, the iOS simulator and
# the Android emulator), then the side-by-side report in results/REPORT.md. Each side
# runs its SDK-level harness; Google's also drives Gallery's Benchmark screen on Android
# (NO_APP=1 skips it). CavChat no longer has a Benchmark screen: its app-level results in
# results/ are from the versions that had one.
#
#   benchmarks/run-all.sh [--quiet-machine] [--runs N] [--warmup N] [--models E4B E2B]
#                         [--backends cpu gpu] [--lengths 128 512 1024]
#
# Arguments go to both runners, so only the options they share belong here. Needs the
# CAVS DB server (models/serve.sh), the emulator and the simulator up.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
"$HERE/google/fetch-models.sh"
"$HERE/google/fetch-google.sh"
"$HERE/google/harness/build.sh"
"$HERE/ours/fetch-natives.sh"
"$HERE/ours/harness/build.sh"
"$HERE/ours/check-server.sh"
for p in macos iossim android; do
  extra=()
  [ "$p" = android ] && [ "${NO_APP:-0}" != 1 ] && extra=(--gallery-app)
  python3 "$HERE/google/bench_google.py" --platform "$p" ${extra[@]+"${extra[@]}"} "$@"
  python3 "$HERE/ours/bench_ours.py" --platform "$p" "$@"
done
python3 "$HERE/report.py" > "$HERE/results/REPORT.md"
echo "report: $HERE/results/REPORT.md"
