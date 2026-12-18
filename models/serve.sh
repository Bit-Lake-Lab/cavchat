#!/usr/bin/env bash
# Serve the model repository in the foreground (Ctrl-C stops it).
#
#   models/serve.sh                                          # 127.0.0.1:8787, no token
#   IAG_ADDR=0.0.0.0:8787 IAG_TOKEN=secret models/serve.sh   # the whole network, with a token
#
# Reach it from:
#   the Android emulator            http://10.0.2.2:8787   (the emulator's alias of this Mac's 127.0.0.1)
#   the iOS simulator, desktop app  http://127.0.0.1:8787
#   a phone on the same network     http://<this Mac's LAN address>:8787 (needs IAG_ADDR=0.0.0.0:8787)
# A CAVS Mesh client (cavs-mesh run, mesh-embedded, the cavs-kmp SDK) takes that URL as its
# `source`, as it is: `cavsdb serve` serves one repository at the root, no `/r/<name>`.
# The catalog is a file object: <source>/v1/objects/data?ns=files&key=catalog.json
# The repository is locked while it is served: stop this before models/import.sh.
#
# `cavsdb serve` without a token answers every route, writes and admin ones included (push,
# gc, prune): that is why it listens only on this machine unless a token is set. With
# IAG_TOKEN, clients send "Authorization: Bearer <token>" (the SDK's MeshConfig.token,
# `cavs-mesh run --cavs-token`).
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
IAG_DATA="${IAG_DATA:-/Volumes/Data/iagallery}"
HUB="${IAG_HUB:-$IAG_DATA/hub}"
ADDR="${IAG_ADDR:-127.0.0.1:8787}"
[ -d "$HUB" ] || { echo "no repository at $HUB: run models/import.sh first" >&2; exit 1; }
case "$ADDR" in
  127.0.0.1:*|localhost:*|\[::1\]:*) ;;
  *)
    if [ -z "${IAG_TOKEN:-}" ] && [ "${IAG_OPEN:-}" != 1 ]; then
      echo "refusing to serve $ADDR without a token: anyone who reaches it could write to and" >&2
      echo "prune the repository. Set IAG_TOKEN (or IAG_OPEN=1 to serve it open anyway)." >&2
      exit 1
    fi
    ;;
esac
{ read -r CAVSDB; read -r _; } < <("$here/tools/bins.sh")
if [ -n "${IAG_TOKEN:-}" ]; then
  export CAVSDB_TOKEN="$IAG_TOKEN"
  auth="a token is required"
else
  unset CAVSDB_TOKEN
  auth="no token"
fi
echo "serving $HUB on http://$ADDR ($auth)" >&2
exec "$CAVSDB" serve "$HUB" --addr "$ADDR"
