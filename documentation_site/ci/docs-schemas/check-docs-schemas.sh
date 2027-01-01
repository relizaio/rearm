#!/bin/sh
# FDAW-158 (docs-schemas): each documentation_site/docs/public/schemas/declarative/*.schema.json must equal,
# byte for byte, catalog/schema/<same name> in relizaio/rearm-client-go at the commit that
# documentation_site/docs/public/schemas/declarative/SOURCE names (one line, a full commit id).
# Fails on any difference, on a file missing at that commit, on a SOURCE that is not one commit id,
# and when the directory holds no schema. Run from the repository root (CI) or with DECLARATIVE_DIR set.
# CLIENT_GO_URL may point at another clone (a local path) for a scratch run.
set -eu
DIR="${DECLARATIVE_DIR:-documentation_site/docs/public/schemas/declarative}"
URL="${CLIENT_GO_URL:-https://github.com/relizaio/rearm-client-go.git}"
[ -f "$DIR/SOURCE" ] || { echo "docs-schemas: $DIR/SOURCE is missing"; exit 1; }
COMMIT=$(cat "$DIR/SOURCE")
if [ "$(wc -l < "$DIR/SOURCE")" -ne 1 ] || ! printf '%s' "$COMMIT" | grep -Eq '^[0-9a-f]{40}$'; then
  echo "docs-schemas: $DIR/SOURCE must hold one full commit id on one line"; exit 1
fi
WORK=$(mktemp -d)
trap 'rm -rf "$WORK"' EXIT
git init -q "$WORK"
if ! git -C "$WORK" fetch -q --depth 1 "$URL" "$COMMIT"; then
  echo "docs-schemas: cannot fetch rearm-client-go commit $COMMIT named in $DIR/SOURCE"; exit 1
fi
found=0
fail=0
for f in "$DIR"/*.schema.json; do
  [ -e "$f" ] || continue
  found=$((found + 1))
  name=$(basename "$f")
  if ! git -C "$WORK" cat-file -e "FETCH_HEAD:catalog/schema/$name" 2>/dev/null; then
    echo "docs-schemas: FAIL $name: catalog/schema/$name does not exist in rearm-client-go at $COMMIT"
    fail=1
    continue
  fi
  git -C "$WORK" show "FETCH_HEAD:catalog/schema/$name" > "$WORK/$name"
  if cmp "$f" "$WORK/$name"; then
    echo "docs-schemas: ok $name = rearm-client-go $COMMIT catalog/schema/$name"
  else
    echo "docs-schemas: FAIL $name differs from rearm-client-go $COMMIT catalog/schema/$name: copy it again and update SOURCE"
    fail=1
  fi
done
[ "$found" -gt 0 ] || { echo "docs-schemas: no *.schema.json in $DIR"; exit 1; }
exit "$fail"
