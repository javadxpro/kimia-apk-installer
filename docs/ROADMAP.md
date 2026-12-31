# KIMIA APK Installer — Development roadmap & stage report

Spec: 15 stages. Status below reflects the delivered tree. “Verified” means
executed in this environment (pure JVM compile/tests, Android-source
type-check against android-35 stubs, TypeScript build, headless-browser UI
smoke tests); the full Gradle APK assembly is exercised by CI
(`.github/workflows/build.yml`) because this sandbox cannot reach Google
Maven / SDK downloads.

| # | Stage | Status | Notes |
| --- | --- | --- | --- |
| 1 | Project infrastructure | ✅ Done | Gradle (Kotlin DSL, version catalog), wrapper 8.9, CI workflow, scripts, `.gitignore` |
| 2 | Web UI foundation | ✅ Done | HTML/CSS/TS shell, router, FA/EN i18n, RTL, dark/light, splash, toasts, modals |
| 3 | Kotlin backend | ✅ Done | `KimiaApp` wiring, services, prefs, history, notifications |
| 4 | Secure Native Bridge | ✅ Done | Single entry point, per-launch token, allow-list dispatch, DTOs, events; no shell passthrough |
| 5 | Normal Installation Engine | ✅ Done | `PackageInstaller` sessions, base+splits, system confirmation flow, error mapping |
| 6 | Root Engine | ✅ Done | Magisk/KernelSU/APatch detection, `pm install(-multiple)`, uninstall/enable/disable, multi-user, diagnostics |
| 7 | Split APK Engine | ✅ Done | XAPK/APKM/folder/mutli-select sets, manifest parsing, safe extraction, ABI classification |
| 8 | APK Intelligence Engine | ✅ Done | PackageManager metadata + ZIP layer, signatures/certs, SHA-256, permissions, compatibility, version compare |
| 9 | Application Manager | ✅ Done | List/filter/search/sort, detail, extract, enable/disable, uninstall, batch ops |
| 10 | Backup and Restore | ✅ Done | ZIP backups + manifest hashes, verify, restore, batch; APK-files-only scope (documented) |
| 11 | Security Center | ✅ Done | Verdict/grade, cert inspection, permission risk, compatibility, conflicts, malformed detection. Explicitly **not** malware scanning |
| 12 | Advanced Tools | ✅ Done | Queue manager UI, Repository (SAF), Comparator, Storage Analyzer + dup finder, Profiles, Diagnostics, Export Center, History, file associations |
| 13 | Performance Optimization | ✅ Done (by design) | Zero UI-toolkit deps, 4 deps total, streaming IO/hashing, cached inspections & root probes, throttled notifications, sequential queue |
| 14 | Comprehensive Testing | ✅ Done | 76-check pure JVM suite + JUnit mirror; Android sources type-checked; web UI headless smoke-tested (all pages, FA RTL, drag&drop→install flow). Full Gradle build runs in CI |
| 15 | Final APK Release | 🟡 CI-ready | `./gradlew assembleDebug/assembleRelease` + artifacts via GitHub Actions; see limitations |

## Verification performed for this delivery

- **Pure Kotlin core:** compiled with kotlinc 2.5 and executed — **76/76 checks pass**
  (JSON incl. unicode/surrogates, version comparator, SHA-256 vectors, XAPK/APKM/folder
  parsing + extraction, malformed detection, permission grading, queue semantics,
  backup manifest round-trips, comparator, duplicates, profiles).
  Bugs found & fixed by the tests: folder-bundle reachability, underscore ABI names
  (`arm64_v8a`), numeric `version_code` in bundle manifests, `x86`/`x86_64` prefix clash.
- **Android Kotlin layer:** fully type-checked against the official android-35 stub
  jar (+ minimal androidx stubs) — **0 errors** (warnings only). Bugs found & fixed:
  `PackageInfoFlags.of(Long)`, extension-function call styles, prepare-lambda
  signature, `JObj` map typing, reflective `InstallSourceInfo` access, session
  callback retention across `PENDING_USER_ACTION`.
- **Web frontend:** `tsc` build clean; served over HTTP and driven headlessly —
  all 10 pages render, navigation works, FA switch flips RTL + Persian strings,
  light theme applies, and the drop→inspect→install-sheet→queue flow completes
  in preview mode with zero JS errors.
- **Not runnable in the dev sandbox:** `assembleDebug` (needs Google Maven +
  SDK downloads, unreachable here). The CI workflow performs the real Gradle
  build and uploads the APK; run it from the repo’s Actions tab or locally
  with Android Studio / `./gradlew`.

## Known limitations (honest list)

1. **Standard-mode downgrades** are impossible by Android design; the app
   detects them pre-flight and explains root/uninstall alternatives.
2. **Silent operations need root.** Without it: system installer/uninstall
   dialogs (by design of Android).
3. **Split sessions on older OEM builds** (< API 31) may occasionally be
   rejected by `PackageInstaller`; errors are mapped precisely, root mode is
   the reliable path for splits on such devices.
4. **`pm install-multiple --user`** is passed only for non-current users;
   very old `pm` builds may reject it — the coordinator surface this as a
   readable failure.
5. **Downloads browser** depends on MediaStore visibility (scoped storage);
   SAF picker + imports are the always-available paths.
6. **Backups are APK-level only** — private app data is never included
   (platform restriction + deliberate design).
7. **Security Center ≠ antivirus.** Permission-risk + integrity analysis only.
8. **Shizuku** is intentionally not integrated (extra dependency + external
   app requirement); the engine interface leaves room for it later.
9. **Binary manifest data** (e.g. exported components) is not hand-parsed;
   PackageManager is authoritative. `allowBackup` is read reflectively.
10. **OEM root quirks:** KernelSU/APatch `su` prompts and `pm` behaviour vary
    by build; detection is layered and degrades gracefully to DENIED/NOT_ROOTED.

## Suggested next steps (post-v1.0)

- Shizuku service as a third engine behind `InstallEngine`.
- Signature-scheme (v2/v3/v4) block parsing at the pure ZIP layer for
  offline certs of v2-only APKs without PackageManager.
- Per-user app listing via root (already supported per-op; UI user picker
  exists in install flows where relevant).
- Instrumented tests (Espresso) for bridge flows on an emulator in CI.
