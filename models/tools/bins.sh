#!/usr/bin/env bash
# The two tools the scripts run, built once into $IAG_DATA/bin:
#   cavsdb     CAVS DB's CLI at the release cavs-mesh pins (v0.18.0)
#   cavs-mesh  CAVS Mesh's CLI at a pinned commit of main: the converter (`cavs-mesh import`,
#              with --tensor-type and Parakeet containers) and `cavs-mesh run`
# Sources: $CAVS_DB_SRC and $CAVS_MESH_SRC, git checkouts of terragov/cavs-db and
# Bit-Lake-Lab/cavs-mesh; each is exported at the ref asked ($CAVS_DB_REF, $CAVS_MESH_REF),
# never built in place, and rebuilt only when the ref changes. Prints the two paths.
set -euo pipefail
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
CAVS_DB_SRC="${CAVS_DB_SRC:-/Volumes/Data/repository/bitlakelab/cavs/cavs-db}"
CAVS_DB_REF="${CAVS_DB_REF:-v0.18.0}"
CAVS_MESH_SRC="${CAVS_MESH_SRC:-/Volumes/Data/repository/bitlakelab/cavs/cavs-mesh}"
# main after #203 (import --tensor-type), #205 (containers), #206 and #210 (Gemma 4's
# towers), #211-#213 (EmbeddingGemma 2's towers, Kokoro, EmbeddingGemma 300M), #216 (Gemma
# 3n's language model) and #217 (Pocket TTS, Phonon)
CAVS_MESH_REF="${CAVS_MESH_REF:-c77005e1cdc9c8aae59027fa3d688b33642b993b}"
bin="$IAG_DATA/bin"
build="$IAG_DATA/build"
mkdir -p "$bin" "$build"
export PATH="$HOME/.cargo/bin:$PATH"
export RUSTUP_TOOLCHAIN="${RUSTUP_TOOLCHAIN:-stable}"

export_tree() { # repo ref dir
  rm -rf "$3" && mkdir -p "$3"
  git -C "$1" fetch -q origin --tags 2>/dev/null || true
  git -C "$1" archive "$2" | tar -x -C "$3"
}

if ! "$bin/cavsdb" --version 2>/dev/null | grep -q "^cavsdb ${CAVS_DB_REF#v}$"; then
  echo "building cavsdb ${CAVS_DB_REF} from $CAVS_DB_SRC" >&2
  export_tree "$CAVS_DB_SRC" "$CAVS_DB_REF" "$build/cavs-db"
  (cd "$build/cavs-db" && cargo build --release -p cavsdb-cli --target-dir "$build/target-cavsdb") \
    > "$build/cavsdb.log" 2>&1 || { tail -30 "$build/cavsdb.log" >&2; exit 1; }
  cp "$build/target-cavsdb/release/cavsdb" "$bin/cavsdb"
fi

if [ "$(cat "$bin/cavs-mesh.ref" 2>/dev/null)" != "$CAVS_MESH_REF" ] || [ ! -x "$bin/cavs-mesh" ]; then
  echo "building cavs-mesh ($CAVS_MESH_REF) from $CAVS_MESH_SRC" >&2
  export_tree "$CAVS_MESH_SRC" "$CAVS_MESH_REF" "$build/cavs-mesh"
  (cd "$build/cavs-mesh" && cargo build --release -p cavs-mesh --target-dir "$build/target-mesh") \
    > "$build/cavs-mesh.log" 2>&1 || { tail -30 "$build/cavs-mesh.log" >&2; exit 1; }
  cp "$build/target-mesh/release/cavs-mesh" "$bin/cavs-mesh"
  "$bin/cavs-mesh" import --help | grep -q -- "--tensor-type" \
    || { echo "cavs-mesh at $CAVS_MESH_REF has no 'import --tensor-type'" >&2; exit 1; }
  echo "$CAVS_MESH_REF" > "$bin/cavs-mesh.ref"
fi
echo "$bin/cavsdb"
echo "$bin/cavs-mesh"
