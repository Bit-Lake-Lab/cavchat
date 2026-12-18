#!/usr/bin/env bash
# Every model download.sh fetched, into the CAVS DB repository $IAG_DATA/hub: converted where
# the runtime needs it, signed, and the catalog (models/catalog.json) written from what the
# repository then holds.
#
#   models/import.sh                       # everything
#   models/import.sh gemma-4-e4b-it ...    # only these (catalog.json is rewritten anyway)
#
# Idempotent: an import whose recipe and source have not changed since it last ran is skipped
# (state in $IAG_DATA/state); importing the same bytes again would leave the model unchanged
# in any case. Signing twice is a no-op.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
HUB="${IAG_HUB:-$IAG_DATA/hub}"
HF="$IAG_DATA/hf"
GOOGLE="$IAG_DATA/litertlm"
WORK="$IAG_DATA/work"
STATE="$IAG_DATA/state"
KEY="${IAG_SIGNING_KEY:-$IAG_DATA/keys/iagallery.key}"
mkdir -p "$WORK" "$STATE" "$(dirname "$KEY")"

{ read -r CAVSDB; read -r CAVS_MESH; } < <("$here/tools/bins.sh")
echo "cavsdb:    $("$CAVSDB" --version)"
echo "cavs-mesh: $("$CAVS_MESH" --version)"

[ -d "$HUB" ] || "$CAVSDB" init "$HUB"
# A repository being served is locked by the server: stop serve.sh first.
if ! err=$("$CAVSDB" model list "$HUB" --json 2>&1 >/dev/null); then
  echo "$err" >&2
  case "$err" in *locked*) echo "stop models/serve.sh, then run models/import.sh again" >&2 ;; esac
  exit 1
fi
if [ ! -f "$KEY" ]; then
  "$CAVSDB" model keygen --out "$KEY"
fi
chmod 600 "$KEY"

want=("$@")
wanted() { [ ${#want[@]} -eq 0 ] && return 0; local w; for w in "${want[@]}"; do [ "$w" = "$1" ] && return 0; done; return 1; }

# A recipe's identity: the command and the checked state of every source directory (what
# download.sh checked in it, or for a directory built here, the identity of its build).
stamp_of() { # recipe dirs...
  local recipe="$1"; shift
  { echo "$recipe"
    for d in "$@"; do cat "$d/.verified.json" 2>/dev/null || cat "$d/.built" 2>/dev/null || echo "missing $d"; done
  } | shasum -a 256 | cut -d' ' -f1
}
need() { # id stamp -> 0 when the import must run
  [ "$(cat "$STATE/$1.stamp" 2>/dev/null)" != "$2" ]
}
done_() { echo "$2" > "$STATE/$1.stamp"; }
present() { # dir: download.sh fetched it
  [ -f "$1/.verified.json" ] || { echo "  skipped: $1 is not downloaded (models/download.sh)" >&2; return 1; }
}
# The directory a source was checked or built in: the source itself, or the one above it that
# download.sh checked (a file of a download, or a part such as a Pocket TTS language).
checked_dir() { # src
  local d="$1"; [ -d "$d" ] || d="$(dirname "$d")"
  while [ ! -f "$d/.verified.json" ] && [ ! -f "$d/.built" ] && [ "$d" != "$IAG_DATA" ] && [ "$d" != / ]; do
    d="$(dirname "$d")"
  done
  [ -f "$d/.verified.json" ] || [ -f "$d/.built" ] || return 1
  echo "$d"
}

# A model the native engine runs: the original (a directory, or a file in one), made a GGUF by
# the converter. The converter's commit is part of the recipe: a new converter imports again,
# and a model it writes the same is left unchanged in the repository.
CONVERTER="$(cat "$(dirname "$CAVS_MESH")/cavs-mesh.ref" 2>/dev/null || echo unknown)"
gguf() { # id src type [tensor-type...]
  local id="$1" src="$2" type="$3"; shift 3
  wanted "$id" || return 0
  echo "== $id: $src -> GGUF $type ${*:+(--tensor-type $*)}"
  local dir
  dir=$(checked_dir "$src") || { echo "  skipped: $src is not downloaded (models/download.sh)" >&2; return 0; }
  local tt=() t
  for t in "$@"; do tt+=(--tensor-type "$t"); done
  local s; s=$(stamp_of "gguf $type $* $(basename "$src") converter $CONVERTER" "$dir")
  need "$id" "$s" || { echo "  unchanged since the last import"; return 0; }
  "$CAVS_MESH" import "$src" --type "$type" "${tt[@]+"${tt[@]}"}" --into "$HUB" --name "$id" \
    --message "$id: $(basename "$src") as $type${*:+ ($*)}"
  done_ "$id" "$s"
}

# Another representation of a model already imported: its directory as published.
representation() { # id rep dir
  local id="$1" rep="$2" dir="$3"
  wanted "$id" || return 0
  echo "== $id#$rep: $dir (as published)"
  present "$dir" || return 0
  local s; s=$(stamp_of "representation $rep $(basename "$dir")" "$dir")
  need "$id#$rep" "$s" || { echo "  unchanged since the last import"; return 0; }
  "$CAVSDB" model import "$HUB" "$dir" --name "$id" --representation "$rep" \
    --message "$id#$rep: $(basename "$dir")"
  done_ "$id#$rep" "$s"
}

# Kokoro: hexgrad's checkpoint and voices, and misaki's English lexicons (the `misaki`
# package's data/, read from its wheel), in one directory, as cavs-mesh's importer takes it.
build_kokoro() {
  local src="$HF/hexgrad__Kokoro-82M" misaki="$IAG_DATA/pypi/misaki-0.9.4" out="$WORK/built/kokoro-82m"
  present "$src" || return 1
  present "$misaki" || return 1
  local s; s=$(stamp_of "build kokoro with misaki's lexicons" "$src" "$misaki")
  [ "$(cat "$out/.built" 2>/dev/null)" = "$s" ] && return 0
  # (run in a condition, where `set -e` does not stop it: each step says when it failed)
  rm -rf "$out" && mkdir -p "$out" || return 1
  ln -s "$src/config.json" "$src/kokoro-v1_0.pth" "$src/voices" "$out/" || return 1
  python3 -I -c '
import sys, zipfile
wheel, out = sys.argv[1], sys.argv[2]
with zipfile.ZipFile(wheel) as z:
    for name in ("us_gold", "us_silver", "gb_gold", "gb_silver"):
        with open(f"{out}/{name}.json", "wb") as f:
            f.write(z.read(f"misaki/data/{name}.json"))
' "$misaki/misaki-0.9.4-py3-none-any.whl" "$out" || return 1
  echo "$s" > "$out/.built"
}

# --- the LLMs the native engine runs -------------------------------------------------------
# Gemma 4: Q4_K_M, with the per-layer embedding table in Q2_K and the token embedding in
# Q4_K: about the size of Google's .litertlm, at a lower perplexity than plain Q4_0 (README,
# "Choosing the quantization"). The converter keeps the vision and audio towers (their
# matrices in Q8_0), the chat template and the processor's settings (cavs-mesh #206).
GEMMA_PLE_TYPES=(per_layer_token_embd=Q2_K token_embd=Q4_K)
gguf gemma-4-e2b-it "$HF/google__gemma-4-E2B-it" Q4_K_M "${GEMMA_PLE_TYPES[@]}"
gguf gemma-4-e4b-it "$HF/google__gemma-4-E4B-it" Q4_K_M "${GEMMA_PLE_TYPES[@]}"
# Gemma 3n: its language model (cavs-mesh #216; the runtime reads no towers of it yet), in the
# same recipe as Gemma 4 (README, "Choosing the quantization"); the directory as published,
# towers included, as `#hf`.
gguf gemma-3n-e2b-it "$HF/unsloth__gemma-3n-E2B-it" Q4_K_M "${GEMMA_PLE_TYPES[@]}"
representation gemma-3n-e2b-it hf "$HF/unsloth__gemma-3n-E2B-it"
gguf gemma-3n-e4b-it "$HF/unsloth__gemma-3n-E4B-it" Q4_K_M "${GEMMA_PLE_TYPES[@]}"
representation gemma-3n-e4b-it hf "$HF/unsloth__gemma-3n-E4B-it"
gguf gemma-3-1b-it "$HF/unsloth__gemma-3-1b-it" Q4_0 token_embd=Q4_0
gguf functiongemma-270m-it "$HF/unsloth__functiongemma-270m-it" Q8_0
gguf functiongemma-270m-mobile-actions "$HF/litert-community__FunctionGemma_270M_Mobile_Actions" Q8_0

# --- embeddings ------------------------------------------------------------------------------
# EmbeddingGemma 2: Q8_0 (the precision cavs-mesh checked it in), its vision and audio towers
# kept (cavs-mesh #211); the whole directory as published as `#hf`.
gguf embeddinggemma-2 "$HF/google__embeddinggemma-2" Q8_0
representation embeddinggemma-2 hf "$HF/google__embeddinggemma-2"
# EmbeddingGemma 300M, text only, with its two Dense projections (cavs-mesh #213), in Q8_0.
gguf embeddinggemma-300m "$HF/unsloth__embeddinggemma-300m@bfa3c84" Q8_0

# --- speech ----------------------------------------------------------------------------------
# Container GGUFs of the speech engines' own tensors and files (cavs-mesh #212, #217), in
# Q8_0, the precision cavs-mesh's tests check them in.
if wanted kokoro-82m && build_kokoro; then gguf kokoro-82m "$WORK/built/kokoro-82m" Q8_0; fi
# Pocket TTS: a model for each language (languages/<language>, its voices with it).
for pair in english:en french:fr german:de spanish:es italian:it portuguese:pt dutch:nl; do
  gguf "pocket-tts-${pair#*:}" "$HF/kyutai__pocket-tts-without-voice-cloning/languages/${pair%%:*}" Q8_0
done
gguf phonon-31m-en "$HF/gradium__phonon-31m-en" Q8_0
# Parakeet: the container GGUF cavs-mesh's speech engine reads (cavs-mesh #205: the model's
# own tensors, config and tokenizer in one GGUF), in Q8_0; the directory as published as `#hf`.
gguf parakeet-tdt-0.6b-v3 "$HF/nvidia__parakeet-tdt-0.6b-v3" Q8_0
representation parakeet-tdt-0.6b-v3 hf "$HF/nvidia__parakeet-tdt-0.6b-v3"

# Magic touch: Google's MediaPipe .task (the only form it is published in), made the container
# GGUF the segment engine runs (cavs-mesh #207: both TFLite graphs described in its metadata,
# int8 convolutions as Q8_0 blocks). The .task itself is kept too, as the file object
# files/magic-touch/interactive_segmentation.task.
TASK="$GOOGLE/magic-touch@20260810/interactive_segmentation.task"
gguf magic-touch "$TASK" keep
if wanted magic-touch && [ -f "$TASK" ]; then
  echo "== files/magic-touch/interactive_segmentation.task: $TASK (a file)"
  s=$(stamp_of "file magic-touch" "$(dirname "$TASK")")
  if need magic-touch.task "$s"; then
    "$CAVSDB" put-file "$HUB" "$TASK" --ns files --key magic-touch/interactive_segmentation.task \
      --content-type application/x-mediapipe-task
    done_ magic-touch.task "$s"
  else
    echo "  unchanged since the last import"
  fi
fi

# --- sign every model and representation, collect the sizes, write the catalog --------------
echo "== signing with $KEY.pub ($(cut -c1-16 "$KEY.pub" 2>/dev/null || true)…)"
"$CAVSDB" model list "$HUB" --json > "$STATE/models.json"
refs=$(python3 -I -c '
import json, sys
for m in json.load(open(sys.argv[1])):
    print(m["name"])
' "$STATE/models.json")
stats="{"
sep=""
for ref in $refs; do
  "$CAVSDB" model sign "$HUB" "$ref" --key "$KEY" --signer iagallery | head -1
  stats+="$sep\"$ref\": $("$CAVSDB" model stats "$HUB" "$ref" --json)"
  sep=","
done
if [ -f "$TASK" ]; then
  stats+="$sep\"files:magic-touch/interactive_segmentation.task\": {\"stored_object_bytes\": $(stat -f %z "$TASK")}"
fi
stats+="}"
echo "$stats" > "$STATE/stats.json"
python3 -I "$here/tools/catalog.py" "$STATE/stats.json" "$here/catalog.json"
# The catalog is served too, as the file object files/catalog.json:
#   <source>/v1/objects/data?ns=files&key=catalog.json
s=$(shasum -a 256 < "$here/catalog.json" | cut -d' ' -f1)
if [ "$(cat "$STATE/catalog.stamp" 2>/dev/null)" != "$s" ]; then
  "$CAVSDB" put-file "$HUB" "$here/catalog.json" --ns files --key catalog.json \
    --content-type application/json
  echo "$s" > "$STATE/catalog.stamp"
fi
"$CAVSDB" model list "$HUB"
