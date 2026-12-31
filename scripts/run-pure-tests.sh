#!/usr/bin/env bash
# Compiles the pure-Kotlin modules (no Android APIs) and runs the JVM test
# suite in pure-tests/. Works anywhere a JDK + kotlinc are available.
#
# Toolchain lookup order:
#   1. kotlinc-jvm / kotlinc on PATH (or $KOTLINC)
#   2. ~/.cache/kimia-tools (sandbox mirrors) if present
#   3. downloads kotlin-compiler from GitHub releases into .kimia-tools/
# Java: $JAVA_HOME/bin/java or `java` on PATH.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"
OUT="${TMPDIR:-/tmp}/kimia-pure-tests.jar"

find_kotlinc() {
  if [ -n "${KOTLINC:-}" ] && [ -x "$KOTLINC" ]; then echo "$KOTLINC"; return; fi
  if command -v kotlinc-jvm >/dev/null 2>&1; then command -v kotlinc-jvm; return; fi
  if command -v kotlinc >/dev/null 2>&1; then command -v kotlinc; return; fi
  for cand in \
    "$HOME/.cache/kimia-tools/kotlin-full/package/bin/kotlinc-jvm" \
    "$ROOT/.kimia-tools/kotlinc/bin/kotlinc-jvm"; do
    if [ -x "$cand" ]; then echo "$cand"; return; fi
  done
  # Download from GitHub releases (CI runners have unrestricted egress).
  local dir="$ROOT/.kimia-tools"
  mkdir -p "$dir"
  echo "kotlinc not found — downloading Kotlin compiler 2.0.21…" >&2
  if command -v curl >/dev/null 2>&1 && command -v unzip >/dev/null 2>&1; then
    curl -fsSL -o "$dir/kotlin.zip" \
      "https://github.com/JetBrains/kotlin/releases/download/v2.0.21/kotlin-compiler-2.0.21.zip" || return 1
    unzip -q -o "$dir/kotlin.zip" -d "$dir"
    chmod +x "$dir/kotlinc/bin/"* 2>/dev/null || true
    echo "$dir/kotlinc/bin/kotlinc-jvm"
    return 0
  fi
  return 1
}

KOTLINC_BIN="$(find_kotlinc)" || {
  echo "ERROR: kotlinc not found and download failed." >&2
  echo "Install Kotlin: https://kotlinlang.org/docs/command-line.html" >&2
  exit 1
}

JAVA_BIN="${JAVA_HOME:+$JAVA_HOME/bin/java}"
if [ -z "$JAVA_BIN" ] || [ ! -x "$JAVA_BIN" ]; then
  if [ -x "$HOME/.cache/kimia-tools/wheel/jdk4py/java-runtime/bin/java" ]; then
    export JAVA_HOME="$HOME/.cache/kimia-tools/wheel/jdk4py/java-runtime"
    JAVA_BIN="$JAVA_HOME/bin/java"
  else
    JAVA_BIN="$(command -v java || true)"
  fi
fi
if [ -z "$JAVA_BIN" ]; then
  echo "ERROR: java not found. Install a JDK 17+ (or set JAVA_HOME)." >&2
  exit 1
fi

PURE_FILES=(
  app/src/main/java/com/kimia/apkinstaller/core/Json.kt
  app/src/main/java/com/kimia/apkinstaller/core/QueueManager.kt
  app/src/main/java/com/kimia/apkinstaller/apk/Inspection.kt
  app/src/main/java/com/kimia/apkinstaller/apk/Hashing.kt
  app/src/main/java/com/kimia/apkinstaller/apk/Certificates.kt
  app/src/main/java/com/kimia/apkinstaller/apk/VersionComparator.kt
  app/src/main/java/com/kimia/apkinstaller/apk/PermissionRisk.kt
  app/src/main/java/com/kimia/apkinstaller/apk/BundleParser.kt
  app/src/main/java/com/kimia/apkinstaller/backup/BackupManifest.kt
  app/src/main/java/com/kimia/apkinstaller/tools/RepositoryIndex.kt
  app/src/main/java/com/kimia/apkinstaller/tools/PackageComparator.kt
  app/src/main/java/com/kimia/apkinstaller/profiles/InstallProfile.kt
)

echo "Compiling pure modules + tests with: $KOTLINC_BIN"
"$KOTLINC_BIN" "${PURE_FILES[@]}" pure-tests/src/TestMain.kt -include-runtime -d "$OUT"

echo "Running pure tests…"
"$JAVA_BIN" -jar "$OUT"
