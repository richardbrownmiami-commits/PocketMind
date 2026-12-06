#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
REF="ecfdd5d6f9be971852003c2049600dc7b3e2a838"
MPY="${MICROPYTHON_SOURCE_DIR:-$ROOT/.build/micropython}"
OUT="$ROOT/app/src/main/cpp/micropython_embed"
USERMODS="$MPY/examples/embedding/pocketmind_usermods"
MOD="$USERMODS/pocketmind_json_re"
mkdir -p "$(dirname "$MPY")"
if [[ ! -d "$MPY/.git" ]]; then git clone --filter=blob:none https://github.com/micropython/micropython.git "$MPY"; fi
git -C "$MPY" fetch --depth 1 origin "$REF"
git -C "$MPY" checkout --detach "$REF"
make -C "$MPY/mpy-cross" -j2
"$MPY/mpy-cross/build/mpy-cross" -o "$ROOT/.build/pocketmind_engine.mpy" "$ROOT/app/src/main/python/pocketmind_engine.py"

# The embed port intentionally ships only core sources. Add the two small
# built-in modules used by PocketMind through MicroPython's supported user-C-module hook.
mkdir -p "$MOD"
cp "$ROOT/app/src/main/cpp/mpconfigport.h" "$MPY/examples/embedding/mpconfigport.h"
cp "$MPY/extmod/modjson.c" "$MPY/extmod/modre.c" "$MOD/"
cp "$MPY/lib/re1.5/"*.c "$MOD/"
sed -i '1i #include "py/mpconfig.h"' "$MOD/compilecode.c"
sed -i '1i #include <stdbool.h>' "$MOD/compilecode.c"
sed -i '1i #include "py/mpconfig.h"' "$MOD/recursiveloop.c"
cat > "$MOD/micropython.mk" <<'EOF'
SRC_USERMOD_C += $(USERMOD_DIR)/modjson.c $(USERMOD_DIR)/modre.c
EOF

make -C "$MPY/examples/embedding" -f micropython_embed.mk MICROPYTHON_TOP="$MPY" PACKAGE_DIR="$OUT" USER_C_MODULES="$USERMODS"
mkdir -p "$OUT/extmod" "$OUT/lib/re1.5"
cp "$MOD/modjson.c" "$MOD/modre.c" "$OUT/extmod/"
cp "$MPY/lib/re1.5/re1.5.h" "$OUT/lib/re1.5/"
cp "$MOD/"*.c "$OUT/lib/re1.5/"
test -s "$OUT/port/micropython_embed.h"
test -s "$OUT/extmod/modjson.c"
test -s "$OUT/extmod/modre.c"
test -s "$OUT/lib/re1.5/re1.5.h"
echo "Prepared MicroPython $REF with JSON and regex modules"
