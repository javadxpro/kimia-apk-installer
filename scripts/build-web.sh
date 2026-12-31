#!/usr/bin/env bash
# Builds the TypeScript web frontend into app/src/main/assets/web/.
# Node.js 18+ required. The compiled output is committed to the repo, so
# this is only needed after editing web-src/.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT/web-src"

if ! command -v npm >/dev/null 2>&1; then
  echo "ERROR: npm not found. Install Node.js 18+." >&2
  exit 1
fi

if [ ! -d node_modules ]; then
  echo "Installing web dependencies…"
  npm ci --no-audit --no-fund || npm install --no-audit --no-fund
fi

npm run build
echo "Web frontend built into app/src/main/assets/web/"
