#!/usr/bin/env bash
# Produces the single-file, self-contained Windows executable.
# Usage: scripts/publish-win.sh [output-directory]
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="${1:-$ROOT/artifacts/win-x64}"

"$ROOT/scripts/fetch-core.sh"

rm -rf "$OUT"
dotnet publish "$ROOT/src/Foxify.App/Foxify.App.csproj" \
  -c Release \
  -r win-x64 \
  --self-contained true \
  -p:PublishSingleFile=true \
  -p:EnableCompressionInSingleFile=true \
  -o "$OUT"

count=$(find "$OUT" -maxdepth 1 -type f | wc -l)
echo
echo "Files in $OUT ($count):"
ls -la "$OUT"
if [ "$count" -ne 1 ] || [ ! -f "$OUT/Foxify.exe" ]; then
  echo "ERROR: expected exactly one file, Foxify.exe" >&2
  exit 1
fi
echo "OK: $OUT/Foxify.exe"
