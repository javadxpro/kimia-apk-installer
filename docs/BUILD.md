# Building KIMIA APK Installer

## Prerequisites

| Tool | Version | Needed for |
| --- | --- | --- |
| JDK | 17 | Android/Kotlin build, pure tests |
| Android SDK | platform `android-35`, build-tools `35.0.0` | APK build |
| Node.js | 18+ | rebuilding the web frontend after editing `web-src/` (optional otherwise) |
| kotlinc | any recent | `scripts/run-pure-tests.sh` *or* let the script download it |

The compiled web frontend is committed under `app/src/main/assets/web/`, so
plain `./gradlew assembleDebug` works without Node.

## Build the APK

```bash
# from a clean checkout:
./gradlew assembleDebug
# → app/build/outputs/apk/debug/app-debug.apk   (package …​.debug suffix)

./gradlew assembleRelease
# → app/build/outputs/apk/release/app-release.apk
```

Release signing is wired but secret-free by default: create
`signing.properties` in the repo root (git-ignored), set env vars
`KIMIA_KEYSTORE_PATH`, `KIMIA_KEYSTORE_PASSWORD`, `KIMIA_KEY_ALIAS`,
`KIMIA_KEY_PASSWORD`, or configure the `release` signing config — see
`app/build.gradle.kts`. Without signing material the release APK is
unsigned (Gradle still produces it; Android will refuse to install it
until signed).

Android Studio: open the folder, let it sync (AGP 8.7.3 / Gradle 8.9 /
Kotlin 2.0.21), press Run. No web build step is required.

## Rebuild the web frontend (after editing `web-src/`)

```bash
bash scripts/build-web.sh
# or manually:
cd web-src && npm ci && npm run build
```

This compiles TypeScript to `app/src/main/assets/web/js/` and copies
`index.html` + `styles.css` into the assets. Commit the regenerated
assets together with the TS change.

## Tests

```bash
bash scripts/run-pure-tests.sh     # pure core on a plain JVM (76 checks; no SDK needed)
./gradlew testDebugUnitTest        # JUnit mirror (runs in CI)
./gradlew assembleDebug            # smoke-compiles Android layer + resources
```

`run-pure-tests.sh` looks for `kotlinc` on PATH/`$KOTLINC`, then downloads
the Kotlin compiler from GitHub releases into `.kimia-tools/` if needed.

## CI (GitHub Actions)

`.github/workflows/build.yml` on every push/PR:

1. builds the web frontend (`npm ci && npm run build`),
2. runs the pure-logic JVM tests,
3. installs Android SDK 35 components,
4. runs `./gradlew testDebugUnitTest assembleDebug` and uploads the debug APK artifact.

Tag pushes (`v*`) or manual dispatch also build the release APK.

## Browser preview (UI only)

```bash
python3 -m http.server 8080 --directory app/src/main/assets/web
# open http://localhost:8080 — labelled preview mode with simulated data
```

## Troubleshooting

- **`SDK location not found`** — set `ANDROID_HOME`/`ANDROID_SDK_ROOT` or
  create `local.properties` with `sdk.dir=…` (git-ignored).
- **Wrapper download blocked** — the wrapper jar is committed; the first
  run downloads Gradle 8.9 from `services.gradle.org`. Behind a proxy,
  configure `systemProp.https.proxyHost` in `~/.gradle/gradle.properties`.
- **WebView shows blank page on device** — ensure you built after the
  latest `web-src` change (`bash scripts/build-web.sh`) and that
  `app/src/main/assets/web/index.html` exists.
- **Root features unavailable** — expected without Magisk/KernelSU/APatch;
  use the Root Center page to check detection state.
