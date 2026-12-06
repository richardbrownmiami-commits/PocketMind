#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REF="ecfdd5d6f9be971852003c2049600dc7b3e2a838"
MPY="${MICROPYTHON_SOURCE_DIR:-$ROOT/.build/micropython}"
OUT="$ROOT/app/src/main/cpp/micropython_embed"
mkdir -p "$(dirname "$MPY")"
if [[ ! -d "$MPY/.git" ]]; then git clone --filter=blob:none https://github.com/micropython/micropython.git "$MPY"; fi
git -C "$MPY" fetch --depth 1 origin "$REF"
git -C "$MPY" checkout --detach "$REF"
cp "$ROOT/app/src/main/cpp/mpconfigport.h" "$MPY/examples/embedding/mpconfigport.h"
make -C "$MPY/examples/embedding" -f micropython_embed.mk MICROPYTHON_TOP="$MPY" PACKAGE_DIR="$OUT"
test -s "$OUT/port/micropython_embed.h"
test -s "$OUT/port/embed_util.c"
echo "Prepared MicroPython $REF"
