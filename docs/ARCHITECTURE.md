# KIMIA APK Installer — Architecture

## 1. Overview

The app is a **single-Activity WebView application**: all UI is rendered from
bundled HTML/CSS/TypeScript in `app/src/main/assets/web/`, served over the
secure synthetic origin `https://appassets.androidplatform.net/assets/web/`
via `WebViewAssetLoader`. A Kotlin backend provides every capability through
one token-guarded, allow-listed bridge. There is **no network permission**
in the manifest: the app is offline by construction.

Layering (top → bottom):

```
Web UI (TypeScript)            web-src/src → compiled assets
   │  JSON bridge (single postMessage entry, per-launch token)
BridgeRouter (allow-list)      bridge/BridgeRouter.kt
   │
Services                       install/ apps/ backup/ security/ tools/ files/
   │                             root/ (su execution lives ONLY here)
Android platform APIs          PackageManager, PackageInstaller, MediaStore, SAF
Pure core (no Android deps)    core/Json, core/QueueManager, apk/* (parser…),
                               backup/BackupManifest, tools/*, profiles/*
```

## 2. Module map (Kotlin)

| Package | Responsibility |
| --- | --- |
| `bridge/` | `KimiaBridge` (single `@JavascriptInterface`), `BridgeRouter` (method allow-list + handlers), `BridgeDtos`/`JobDtos` (JSON DTO mapping) |
| `core/` | `Json` codec (own minimal, dependency-free), `QueueManager` (sequential job engine), `Prefs`, `HistoryStore` (JSONL), `JobNotifier` |
| `apk/` | `ApkInspector` (PackageManager merge), `BundleParser` (ZIP-level .apk/.xapk/.apkm analysis), `Certificates`, `Hashing`, `VersionComparator`, `PermissionRisk` |
| `install/` | `InstallEngine` interface, `PackageInstallerEngine` (sessions), `RootInstaller` (`pm`), `InstallCoordinator` (selection + pre-flight), `InstallResultReceiver` |
| `root/` | `RootShell` (the only `su` caller in the app), `RootManager` (Magisk/KernelSU/APatch detection) |
| `apps/` | `AppManager` — listing, extraction, enable/disable, uninstall, batch |
| `backup/` | `BackupEngine` + `BackupManifest` (pure model) |
| `security/` | `SecurityAnalyzer` — signature/permission/compatibility/integrity report |
| `tools/` | `StorageAnalyzer`, `ProfilesStore`, `Diagnostics`, `PackageComparator`, `RepositoryIndex` |
| `files/` | `ImportManager` (incl. chunked drag&drop intake), `DownloadsScanner` (MediaStore), `RepositoryScanner` (SAF), `ShareUtil` |

Pure files (no `android.*` imports) are exactly: `core/Json.kt`,
`core/QueueManager.kt`, all of `apk/` except `ApkInspector.kt`,
`backup/BackupManifest.kt`, `tools/RepositoryIndex.kt`,
`tools/PackageComparator.kt`, `profiles/InstallProfile.kt`. They compile
and are tested on a plain JVM (`scripts/run-pure-tests.sh`, 76 checks).

## 3. Bridge protocol

- JS → native: one JSON envelope per call through
  `window.KimiaNative.postMessage`:
  `{id, token, method, params}`.
- Native → JS: `window.KimiaNativeBridge.onNativeResult(json)` with either
  `{id, ok:true, data}` / `{id, ok:false, error:{code,message}}` (responses)
  or `{event, data}` (push events: `job`, `imports`, `navigate`, `downloads`,
  `repository`, `repositoryPicked`).
- The token is generated per Activity launch and injected into the page;
  requests without it are rejected (`AUTH`).
- Dispatch is an explicit `when` allow-list in `BridgeRouter`. There is no
  reflection-based method lookup and **no shell passthrough method**.
- Long operations run as jobs in `QueueManager` (single worker thread —
  installs are device-global, so jobs are sequential by design) or on a
  4-thread bridge pool for short calls. Job `detail` strings may carry a
  JSON payload for structured results (verify/backup/batch).

## 4. Installation engines

Both engines implement `InstallEngine.installGroup(files, packageName,
options, control)` for **one package** (base + its splits):

- **Standard** (`PackageInstallerEngine`): `PackageInstaller` session with
  `MODE_FULL_INSTALL`, streams each APK with progress, commits via
  `IntentSender` → `InstallResultReceiver`. `STATUS_PENDING_USER_ACTION`
  launches the system confirmation dialog (unknown-sources grant / risk
  prompt). Status codes map to precise user-facing errors. Multi-APK split
  sessions use one session per package.
- **Root** (`RootInstaller`): `pm install` (single) / `pm install-multiple`
  (base+splits) through `RootShell`, with `-r`, optional `-d` (downgrade),
  `-t` (test-only), `-g` (grant all), `-i installer`, `--user N` (only when
  non-current user, for older `pm` compatibility). Output is parsed for
  `Success` / `Failure [CODE]` and humanised.
- **Coordinator** selects the engine (AUTO = root if granted, else standard),
  runs pre-flight checks (downgrade detection via versionCode/name,
  signature-conflict via signer fingerprint comparison) and fails fast with
  actionable messages. Standard mode + downgrade is refused with guidance
  because the platform cannot do it silently. History is recorded for every
  outcome.

Bundle handling: `.xapk/.apkm/.zip` containers are extracted (Zip-Slip
protected) into a private work dir by the job, then the extracted APK set is
installed; the work dir is deleted afterwards. Folder bundles and
multi-selected APK files are treated as one set per package.

## 5. Root detection model

`RootManager` layers: manager packages (Magisk/KernelSU/APatch/SuperSU),
known binary paths, then — only on explicit user action — a real
`su -c id` probe (cached). Passive checks never prompt. Typical states:
`GRANTED / DENIED / NOT_ROOTED`. `RootShell` is the single place that
executes `su`; commands are argv-built `ProcessBuilder(listOf("su","-c",cmd))`
with timeouts and kill-on-cancel registration. File paths are single-quote
escaped. JS can trigger only typed operations (install/uninstall/enable/
disable/diagnostics/list-users) — never arbitrary commands.

## 6. APK intelligence model

Inspection merges two layers:

1. **ZIP layer (pure):** container kind, entry list with sizes, bundle
   `manifest.json` parsing (XAPK/APKM variants), ABI inference from
   `lib/<abi>/` and config-split names, v1 signature blocks (META-INF) via
   `CertificateFactory`, SHA-256 streaming.
2. **PackageManager layer (Android):** binary manifest facts (label,
   versions, SDK levels, permissions), signing info (v2/v3/v4 schemes +
   rotation history), `debuggable`, installer source, installed-version
   facts for conflict/downgrade detection.

The binary `AndroidManifest.xml` is never hand-parsed — PackageManager is
authoritative for it.

## 7. Backup scope (important)

Backups contain **public package files only** (`sourceDir` +
`splitSourceDirs`) plus a metadata manifest. Private app data
(`/data/data/<pkg>/…`) is never read — Android forbids it for other apps
without root, and KIMIA deliberately does not copy app data even with root:
APK-level backup/restore is the safe, permission-consistent feature set.
Restore = integrity verification → extract → install engines.

## 8. File intake & storage

- Picker/intent/drag&drop files are copied into private `imports/` (2 GiB
  cap); everything downstream works with `java.io.File` — no storage
  permissions needed after intake.
- Drag&drop in WebView yields `File` objects to JS only, so the UI streams
  them to native in base64 chunks (`importChunk*`).
- Repository scanning uses a persisted SAF tree URI (`DocumentFile` walk,
  depth/count capped). Downloads uses MediaStore queries; on modern
  Android scoped storage may hide other apps’ files — the UI explains and
  falls back to pickers.
- Exports/backups live in private dirs and are shared via `FileProvider`
  or saved to `Downloads/KIMIA` through MediaStore (API 29+).

## 9. Frontend architecture

TypeScript modules (`web-src/src`): `bridge.ts` (native client + labelled
browser-preview implementation), `i18n.ts` (full FA/EN tables),
`state.ts`, `ui.ts` (DOM toolkit, icons, toasts, modals), `main.ts`
(shell, router, theming, global events) and one module per page.
Compiled output is committed under `app/src/main/assets/web/` so the APK
build needs no Node. Persian uses bundled Vazirmatn (OFFLINE, OFL 1.1);
all CSS uses logical properties for correct RTL.

## 10. Key design decisions (ADRs, condensed)

1. **No UI toolkit dependency.** WebView-only UI ⇒ dependencies are just
   `core-ktx`, `activity-ktx`, `webkit`, `documentfile`. Keeps APK small
   and startup fast.
2. **Own JSON codec** instead of org.json/kotlinx — enables pure-JVM tests
   and zero dependency cost. Output is escaped correctly; parser handles
   `\u`/surrogate pairs.
3. **Sequential job queue.** Package installation is effectively global;
   parallelism would only create races. One worker, cooperative cancel,
   reorderable waiting jobs.
4. **Fail-fast pre-flight** for downgrade/signature conflicts with precise
   codes, instead of surfacing raw `pm`/`PackageInstaller` errors.
5. **Honest capability reporting.** The Security Center is permission-risk
   + integrity analysis, explicitly *not* malware detection. Preview mode
   in browsers is labelled and never performs real installs.
6. **Root optional & explicit.** Probes prompt only from user-triggered
   actions (Root Center button, choosing Root mode).
