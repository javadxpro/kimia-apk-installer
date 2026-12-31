# KIMIA APK Installer

A complete, production-quality Android package manager combining a modern
**web interface** (HTML5/CSS/TypeScript in a hardened WebView) with a
**Kotlin native backend** — secure bridge, independent Root and Non-Root
install engines, split-APK bundle support, APK intelligence, backups and a
security center. Works fully offline, with or without Root.

- **Package:** `com.kimia.apkinstaller`
- **Platform:** Android 8.0+ (API 26+), target SDK 35
- **Languages:** English (LTR) / فارسی (Persian RTL), dark & light themes

---

## Features

### Installation engine
- Single APK, **split APKs**, **.xapk / .apkm bundles**, folder bundles, batch sets
- Installation **queue** (sequential, cancellable, reorderable, retryable) with live progress
- Version upgrades; **downgrades** with root (`pm install -d`) and honest guidance without
- Pre-flight checks: downgrade & signature-conflict detection before anything runs
- Standard mode uses official `PackageInstaller` sessions (system confirmation UI)
- Root mode uses `pm install` / `pm install-multiple` for silent installs

### Root engine (optional)
- Detects **Magisk, KernelSU, APatch** (manager packages, binaries, live `su` probe — never prompted implicitly)
- Silent install/uninstall, system-app enable/disable, multi-user operations (`--user`)
- Root diagnostics (su path, manager versions, `id`, SELinux, users)
- Root is never required: every feature degrades to the standard Android flow

### APK intelligence & Security Center
- Manifest metadata via `PackageManager` (version, min/target SDK, permissions, installer)
- ZIP-level bundle analysis: base/splits/config-splits, ABI inference, bundle manifests
- Signature & certificate inspection (v1/v2/v3/v4), SHA-256 of files and signer fingerprints
- Permission-risk grading (dangerous/privileged catalog) — **not** antivirus scanning,
  and the app never claims otherwise
- Compatibility analysis (minSdk, ABIs), malformed-package detection, conflict warnings

### Application Manager
- Installed apps list (user/system separation, search, sort), full detail sheets
- **APK extraction** (base + splits) to device storage with share/save-to-Downloads
- Enable/disable & uninstall — silent with root, system UI without
- Batch operations (extract / backup / enable / disable / uninstall)

### Backup & Restore
- APK-level backups (base + splits) as single ZIPs with a `kimia-backup.json`
  manifest containing per-file SHA-256 hashes
- Integrity verification, restore through the install engines, batch backup
- Private app data is **never** read (see [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md))

### Advanced tools
- **APK Repository** (SAF directory scanner + imports + Downloads browser)
- **Package Comparator** (field-by-field diff of two packages)
- **Storage Analyzer** and duplicate finder (SHA-256 based)
- **Installation Profiles**, **Diagnostic Center**, **Export Center**, **Operation History**
- File associations: open `.apk/.xapk/.apkm` from any file manager/browser via “Open with KIMIA”

### Interface
- Responsive mobile/tablet UI, drag-and-drop import (chunked transfer to native),
  real-time progress, offline-first (no network permission is even declared)
- Persian RTL with Vazirmatn font (bundled, OFL), English LTR, dark/light/system themes

---

## Architecture at a glance

```
┌──────────────────────────── WebView (assets/web) ────────────────────────────┐
│ TypeScript UI: dashboard • installer • queue • apps • backups • security    │
│                tools • root • history • settings       (FA/EN, RTL/LTR)     │
└──────────────────────────────▲──────────────────────────────────┬────────────┘
            token-guarded JSON bridge (allow-listed methods only) │
┌──────────────────────────────┴──────────────────────────────────▼────────────┐
│ Kotlin backend                                                               │
│  BridgeRouter ──► InstallCoordinator ──► PackageInstallerEngine (sessions)   │
│       │                                └─► RootInstaller (pm via su)         │
│       ├──► ApkInspector (PackageManager + pure ZIP parser)                  │
│       ├──► AppManager • BackupEngine • SecurityAnalyzer                     │
│       ├──► RootManager (Magisk/KernelSU/APatch detection, cached probes)    │
│       └──► QueueManager (sequential jobs) • History • Profiles • Storage    │
│  Pure core (no Android APIs): JSON codec, bundle parser, hashing,           │
│  version comparator, permission-risk catalog, queue, backup manifests       │
└──────────────────────────────────────────────────────────────────────────────┘
```

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for module maps and design
decisions, [docs/SECURITY.md](docs/SECURITY.md) for the bridge/security model,
and [docs/BUILD.md](docs/BUILD.md) for build instructions.

---

## Building

**Requirements:** JDK 17, Android SDK platform 35 + build-tools 35, Node 18+
(only needed when editing the web UI — compiled assets are committed).

```bash
# 1) (optional) rebuild the web frontend after editing web-src/
bash scripts/build-web.sh

# 2) build the APK
./gradlew assembleDebug        # → app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease      # signed if signing.properties / env vars exist
```

Or open the project in Android Studio and press **Run**.

**CI:** `.github/workflows/build.yml` runs the pure-logic JVM tests, the
Gradle unit tests and builds signed/unsigned artifacts on every push
(uploaded as workflow artifacts). Tagging `vX.Y.Z` (or manual dispatch)
also builds the release APK.

**Browser preview of the UI:** serve `app/src/main/assets/web/` with any
static server (e.g. `python3 -m http.server 8080 --directory app/src/main/assets/web`).
Outside the app the UI runs in a clearly-labelled preview mode with
simulated on-device data — installs there are simulations, never real.

---

## Testing

```bash
bash scripts/run-pure-tests.sh   # JVM tests for the pure core (76 checks, no SDK needed)
./gradlew testDebugUnitTest      # JUnit mirror of the same logic (CI)
```

The pure core (JSON, bundle parser, hashing, queue, backup manifest,
comparator, risk catalog, profiles) has **zero Android dependencies** and is
fully tested on the JVM.

---

## Project layout

```
app/src/main/java/com/kimia/apkinstaller/
  MainActivity.kt            WebView host, asset loader, pickers, intent intake
  KimiaApp.kt                application singleton / wiring
  bridge/                    token-guarded JS bridge + DTO mapping
  core/                      JSON codec, queue, prefs, history, notifications
  apk/                       inspector, bundle parser, hashing, certificates,
                             version comparator, permission-risk catalog
  install/                   PackageInstaller engine, root pm engine, coordinator
  root/                      su execution (only here!), Magisk/KSU/APatch detection
  apps/  backup/  security/  tools/  files/  profiles/
web-src/                     TypeScript + CSS sources (compiled → app assets)
pure-tests/                  JVM test suite for the pure core
scripts/                     build-web.sh, run-pure-tests.sh
docs/                        ARCHITECTURE / SECURITY / BUILD / ROADMAP
```

---

## Known limitations

Documented honestly (details in [docs/ROADMAP.md](docs/ROADMAP.md)):

- Standard-mode downgrades are impossible by platform design; the app
  explains this and offers the root/uninstall paths instead of failing cryptically.
- Silent operations (install/uninstall/enable) genuinely require root;
  without it Android’s own confirmation UI is used.
- Backups contain public APK files only — never private app data.
- The Downloads browser depends on MediaStore visibility rules on modern
  Android; the SAF repository picker and file picker always work.
- Security Center performs permission-risk/integrity analysis only — it is
  **not** malware detection.

---

*KIMIA APK Installer — secure, modular, lightweight, offline-capable, usable with or without Root.*
