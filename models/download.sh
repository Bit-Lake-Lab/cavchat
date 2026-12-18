#!/usr/bin/env bash
# Download every model sources.json lists, at its pinned revision, and check every byte.
#
#   models/download.sh                    # everything: the originals and Google's files
#   models/download.sh originals          # only the originals we import
#   models/download.sh google             # only Google's .litertlm/.task (for the comparison)
#   models/download.sh all gemma-4-e4b-it # only these ids (comma-separated)
#
# Idempotent: a file already checked is kept; one with the same bytes elsewhere in
# $IAG_DATA (or in $IAG_SEED_DIRS, colon-separated) is cloned instead of downloaded.
# Gated repositories need HF_TOKEN (an account that accepted their licence); without it
# they are skipped and said so.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
what="${1:-all}"
only="${2:-}"
seeds=()
IFS=: read -r -a seed_dirs <<< "${IAG_SEED_DIRS:-}"
for s in "${seed_dirs[@]:-}"; do [ -n "$s" ] && seeds+=(--seed "$s"); done
mkdir -p "$IAG_DATA"
exec python3 -I "$here/tools/fetch.py" --sources "$here/sources.json" --data "$IAG_DATA" \
  --what "$what" --only "$only" --jobs "${IAG_JOBS:-3}" "${seeds[@]+"${seeds[@]}"}"
