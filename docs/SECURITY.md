# KIMIA APK Installer — Security model

## Scope in one paragraph

KIMIA is a package manager: by design it can install/uninstall apps and
(optionally, with root) manage system packages. This document describes how
that power is fenced: the WebView bridge cannot turn into a shell, file
access is confined to app-owned directories and user-picked locations,
destructive actions require confirmation, and nothing about the app claims
capabilities it does not have (e.g. malware scanning).

## Threat model (brief)

Assets: the device’s package state, user files selected for inspection,
root privileges (when granted), and the integrity of install operations.
Adversaries considered: (a) malicious web content reaching the WebView,
(b) malicious APK/XAPK files being inspected/installed, (c) confused-deputy
use of the bridge by injected scripts, (d) path-traversal/Zip-Slip in
bundle handling.

## Controls

### WebView & bridge
- The WebView loads **only** bundled assets via `WebViewAssetLoader`
  (`https://appassets.androidplatform.net/assets/…`). Navigation to any
  other host is diverted to the system browser; there is no remote content.
- `allowFileAccess=false`, `allowContentAccess=false`, mixed content is
  never enabled, `android:usesCleartextTraffic=false`.
- Exactly **one** `@JavascriptInterface` method (`postMessage`) is exposed.
  Dispatch is a hard-coded allow-list (`BridgeRouter`); unknown methods are
  rejected. The interface name is added only to our own page.
- Every request must carry a **per-launch random token** injected by
  `MainActivity`; missing/wrong tokens are rejected (`AUTH`).
- **No generic shell/command execution is reachable from JavaScript.**
  Root commands are built in Kotlin from typed operations only, with
  single-quote escaping of file paths, executed via
  `ProcessBuilder("su","-c",…)` (no local shell interpolation).

### File handling
- Imports are copied into the app-private `imports/` directory (2 GiB cap).
  Bridge file operations address imports by id; ids are sanitised
  (`File(id).name` + canonical-parent check) — no arbitrary path access.
- Bundle extraction is Zip-Slip protected (canonical path must stay inside
  the destination directory) and entry names come from our own manifests.
- Repository scanning reads only the user-picked SAF tree (persisted URI
  permission, read-only intent); Downloads listing uses MediaStore.
- Sharing uses `FileProvider` (per-file grants); exports never leave the
  device except through the user-driven Android share sheet.
- `android:allowBackup="false"` for KIMIA itself.

### Permissions (manifest rationale)
- `QUERY_ALL_PACKAGES` — required to list/inspect installed apps on
  Android 11+; this is the app’s core purpose.
- `REQUEST_INSTALL_PACKAGES` — declaration required for `PackageInstaller`
  sessions; the user still confirms via system UI in standard mode.
- `DELETE_PACKAGES` — declared so silent uninstall works where the
  platform grants it (privileged installs); normally not granted and the
  standard confirmation UI is used.
- `POST_NOTIFICATIONS` — job progress/completion notifications (runtime
  requested on Android 13+).
- `READ_EXTERNAL_STORAGE` (≤ API 32, legacy) — only for the MediaStore
  Downloads browser on old Android versions; SAF pickers are the modern path.
- **No INTERNET permission at all.** The app is offline by construction.

### Destructive-action hygiene
- UI confirmations for uninstall/disable/delete/clear-history, with
  explicit risk text (downgrades, signature conflicts, data loss).
- Pre-flight checks refuse silent downgrades/signature-conflict updates
  with actionable errors instead of partial/corrupt outcomes.
- Root probes (`su -c id`) run only from explicit user actions (Root
  Center, choosing Root install mode) — app start performs passive
  detection only, so no surprise manager prompts.
- Every mutating operation is written to the local operation history
  (JSONL in private storage) unless the user disabled it in Settings.

### APK analysis honesty
- The Security Center reports signature/certificate facts, permission
  risk, compatibility and integrity. It performs **no** malware detection
  (no signature database, no heuristics, no cloud verdicts) and the UI and
  docs say so wherever results are shown.
- Certificate fingerprints are SHA-256 over the DER encoding; file hashes
  are streamed (bounded memory) — used for backup verification and
  duplicate detection, not for trust decisions.

### Preview mode (browser)
- When the web UI is opened outside the Android app, a clearly badged
  preview implementation serves synthetic data; its “installs” are
  simulations and are labelled as such in job messages. It never touches
  the host system.

## Residual risks / notes for reviewers

- `PackageInstaller` split sessions on some OEM builds < API 31 can be
  flaky; failures surface as mapped error codes (no silent fallback).
- `pm install-multiple --user` support varies by Android version; KIMIA
  passes `--user` only for non-current users to maximise compatibility.
- The bridge token guards against other scripts in the page; the page
  itself is our bundled code, so the primary boundary is the origin
  confinement + allow-list. Treat any future remote-content feature as a
  re-review trigger.
- RootShell timeouts and cancel-kill are best-effort cooperative
  cancellation for `pm` processes.

## Reporting

Please report security issues privately to the project owner rather than
opening public issues with exploit details.
