#!/usr/bin/env bash
# The two tools the scripts run, built once into $IAG_DATA/bin:
#   cavsdb     CAVS DB's CLI at the release cavs-mesh pins (v0.18.0)
#   cavs-mesh  CAVS Mesh's CLI (the converter: `cavs-mesh import`, with --tensor-type)
# Sources: $CAVS_DB_SRC and $CAVS_MESH_SRC, git checkouts of terragov/cavs-db and
# orelvis15/cavs-mesh; each is exported at the ref asked ($CAVS_DB_REF, $CAVS_MESH_REF),
# never built in place. Prints the two paths.
set -euo pipefail
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
CAVS_DB_SRC="${CAVS_DB_SRC:-/Volumes/Data/repository/bitlakelab/cavs/cavs-db}"
CAVS_DB_REF="${CAVS_DB_REF:-v0.18.0}"
CAVS_MESH_SRC="${CAVS_MESH_SRC:-/Volumes/Data/repository/bitlakelab/cavs/cavs-mesh}"
CAVS_MESH_REF="${CAVS_MESH_REF:-origin/main}"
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
  (cd "$build/cavs-db" && cargo build --release -q -p cavsdb-cli --target-dir "$build/target-cavsdb")
  cp "$build/target-cavsdb/release/cavsdb" "$bin/cavsdb"
fi

if ! "$bin/cavs-mesh" import --help 2>/dev/null | grep -q -- "--tensor-type"; then
  echo "building cavs-mesh ($CAVS_MESH_REF) from $CAVS_MESH_SRC" >&2
  export_tree "$CAVS_MESH_SRC" "$CAVS_MESH_REF" "$build/cavs-mesh"
  (cd "$build/cavs-mesh" && cargo build --release -q -p cavs-mesh --target-dir "$build/target-mesh")
  cp "$build/target-mesh/release/cavs-mesh" "$bin/cavs-mesh"
  "$bin/cavs-mesh" import --help | grep -q -- "--tensor-type" \
    || { echo "cavs-mesh at $CAVS_MESH_REF has no 'import --tensor-type'" >&2; exit 1; }
fi
echo "$bin/cavsdb"
echo "$bin/cavs-mesh"
