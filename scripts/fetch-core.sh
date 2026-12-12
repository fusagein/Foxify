#!/usr/bin/env bash
# Downloads the bundled VPN core (sing-box.exe + wintun.dll) from the repository's
# "core" release into src/Foxify.App/Assets/Core. The binaries are not committed:
# they are third-party artefacts and would bloat every clone.
set -euo pipefail

OWNER="${FOXIFY_REPO_OWNER:-fusagein}"
REPO="${FOXIFY_REPO_NAME:-Foxify}"
TAG="${FOXIFY_CORE_TAG:-core-v1}"
DEST="$(cd "$(dirname "$0")/.." && pwd)/src/Foxify.App/Assets/Core"

mkdir -p "$DEST"

fetch() {
  local name="$1"
  if [ -s "$DEST/$name" ]; then
    echo "  $name already present"
    return
  fi
  local url="https://github.com/$OWNER/$REPO/releases/download/$TAG/$name"
  echo "  fetching $url"
  curl -fsSL --retry 3 -o "$DEST/$name" "$url"
}

echo "Foxify core ($TAG)"
fetch sing-box.exe
fetch wintun.dll
echo "Done. Files in $DEST:"
ls -la "$DEST"
