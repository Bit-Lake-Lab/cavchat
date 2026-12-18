#!/usr/bin/env bash
# Fails unless the CAVS DB server is up and serves the benchmark's models.
set -euo pipefail
SOURCE="${IAG_SOURCE:-http://127.0.0.1:${IAG_PORT:-8787}}"
cat="$(curl -sf "$SOURCE/v1/objects/data?ns=files&key=catalog.json")" || {
  echo "no CAVS DB server at $SOURCE: start it with models/serve.sh" >&2; exit 1; }
for m in gemma-4-e4b-it gemma-4-e2b-it functiongemma-270m-mobile-actions; do
  grep -q "\"model\": *\"$m\"" <<< "$cat" || { echo "$SOURCE does not list $m" >&2; exit 1; }
done
echo "ok   CAVS DB server at $SOURCE"
