#!/usr/bin/env bash
set -euo pipefail

# Converts all 23 existing Kotlin files from com.example.* / RadioApp -> com.movime.hub.* / MovimeApp
TARGET_DIR="app/src/main/java/com/movime/hub"

if [ ! -d "$TARGET_DIR" ]; then
  echo "Directory $TARGET_DIR not found."
  exit 1
fi

find "$TARGET_DIR" -type f -name "*.kt" | while read -r file; do
  sed -i \
    -e 's/^package com\.example/package com.movime.hub/g' \
    -e 's/import com\.example\./import com.movime.hub./g' \
    -e 's/com\.example\.model\./com.movime.hub.model./g' \
    -e 's/com\.example\.data\./com.movime.hub.data./g' \
    -e 's/com\.example\.ui\./com.movime.hub.ui./g' \
    -e 's/RadioApp\.appContext/MovimeApp.appContext/g' \
    -e 's/import com\.movime\.hub\.RadioApp/import com.movime.hub.MovimeApp/g' \
    "$file"
done

echo "Successfully migrated all Kotlin files under $TARGET_DIR to package com.movime.hub!"
