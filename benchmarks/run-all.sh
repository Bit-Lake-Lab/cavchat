#!/usr/bin/env bash
# Both sides, one platform at a time (Google, then ours, on macOS, the iOS simulator and
# the Android emulator), then the side-by-side report in results/REPORT.md. Each side
# runs its SDK-level harness and its app's own Benchmark screen: Gallery's on Android (it
# has none on the simulator or macOS), IA Gallery's on all three (built from this
# repository and installed by ours/app/build-app.sh; NO_APP=1 skips the apps).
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
app=()
if [ "${NO_APP:-0}" != 1 ]; then
  "$HERE/ours/app/build-app.sh" android iossim macos
  app=(--app)
fi
for p in macos iossim android; do
  extra=()
  [ "$p" = android ] && [ "${NO_APP:-0}" != 1 ] && extra=(--gallery-app)
  python3 "$HERE/google/bench_google.py" --platform "$p" ${extra[@]+"${extra[@]}"} "$@"
  python3 "$HERE/ours/bench_ours.py" --platform "$p" ${app[@]+"${app[@]}"} "$@"
done
python3 "$HERE/report.py" > "$HERE/results/REPORT.md"
echo "report: $HERE/results/REPORT.md"
