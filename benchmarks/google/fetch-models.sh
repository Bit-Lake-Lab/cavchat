#!/usr/bin/env bash
# Download Google's Gemma 4 .litertlm files, pinned to the commits of Gallery 1.0.25's
# allowlist (model_allowlists/1_0_25.json), into $IAG_DATA/litertlm/.
#
# Usage: benchmarks/google/fetch-models.sh [E4B] [E2B]      (default: both)
#
# Each file is downloaded to <name>.part, checked against the LFS sha256 published by
# Hugging Face, and renamed only when complete, so a parallel reader never sees a
# truncated file. Re-running resumes a partial download and skips verified files.
set -euo pipefail

IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
DEST="$IAG_DATA/litertlm"
mkdir -p "$DEST"

# name | HF repo | commit (allowlist 1_0_25) | size | sha256 (HF LFS oid)
MODELS=(
  "E4B|litert-community/gemma-4-E4B-it-litert-lm|28299f30ee4d43294517a4ac93abd6163412f07f|gemma-4-E4B-it.litertlm|3659530240|0b2a8980ce155fd97673d8e820b4d29d9c7d99b8fa6806f425d969b145bd52e0"
  "E2B|litert-community/gemma-4-E2B-it-litert-lm|6e5c4f1e395deb959c494953478fa5cec4b8008f|gemma-4-E2B-it.litertlm|2588147712|181938105e0eefd105961417e8da75903eacda102c4fce9ce90f50b97139a63c"
)

want=("$@")
[ ${#want[@]} -eq 0 ] && want=(E4B E2B)

for entry in "${MODELS[@]}"; do
  IFS='|' read -r tag repo commit file size sha <<<"$entry"
  case " ${want[*]} " in *" $tag "*) ;; *) continue ;; esac
  out="$DEST/$file"
  if [ -f "$out" ] && [ "$(stat -f%z "$out" 2>/dev/null || stat -c%s "$out")" = "$size" ]; then
    if [ -f "$out.sha256-ok" ]; then echo "ok   $file (verified before)"; continue; fi
  fi
  if [ ! -f "$out" ]; then
    echo "get  $file from $repo@$commit"
    curl -fL --retry 10 --retry-delay 5 -C - -o "$out.part" \
      "https://huggingface.co/$repo/resolve/$commit/$file"
    mv "$out.part" "$out"
  fi
  echo "sha  $file"
  got=$(shasum -a 256 "$out" | cut -d' ' -f1)
  if [ "$got" != "$sha" ]; then
    echo "sha256 mismatch for $file: $got != $sha" >&2
    exit 1
  fi
  echo "$sha" >"$out.sha256-ok"
  echo "ok   $file"
done
