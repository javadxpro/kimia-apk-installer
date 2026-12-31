// DTO types mirroring the Kotlin bridge protocol (BridgeDtos.kt). Keep in sync.

export interface Settings {
  theme: string; // system | dark | light
  language: string; // system | fa | en
  engineMode: string; // auto | root | standard
  confirmBeforeInstall: boolean;
  allowDowngradeDefault: boolean;
  grantAllDefault: boolean;
  keepHistory: boolean;
  repositoryTreeUri?: string | null;
  lastUserId?: number | null;
}

export interface Bootstrap {
  app: { packageName: string; versionName: string | null; versionCode: number; minSdk: number; targetSdk: number };
  device: {
    manufacturer: string; brand: string; model: string; device: string;
    androidRelease: string | null; sdkInt: number; supportedAbis: string[]; currentUserId: number;
  };
  webViewVersion: string | null;
  root: RootStatus;
  settings: Settings;
  features: Record<string, boolean>;
}

export interface RootManagerInfo {
  type: string; // magisk | kernelsu | apatch | supersu_superuser | unknown
  packageName: string | null;
  versionName: string | null;
  present: boolean;
}

export interface RootUser { id: number; name: string }

export interface RootStatus {
  state: string; // granted | denied | not_rooted
  suPath: string | null;
  idOutput?: string | null;
  checkedAtMs: number;
  managers: RootManagerInfo[];
  users?: RootUser[];
}

export interface CertInfo {
  subject: string; issuer: string; serialNumberHex: string;
  sha256Fingerprint: string; notBeforeMs: number; notAfterMs: number; signatureAlgorithm: string;
}

export interface SignatureInfo {
  certificates: CertInfo[];
  hasV1Scheme: boolean;
  hasV2OrLaterScheme: boolean | null;
}

export interface SplitInfo {
  fileName: string; sizeBytes: number; kind: string; splitName: string | null; abi: string | null;
}

export interface Inspection {
  kind: string; // SINGLE_APK | XAPK | APKM | MULTI_APK | UNKNOWN
  packageName: string | null;
  label: string | null;
  versionName: string | null;
  versionCode: number | null;
  minSdk: number | null;
  targetSdk: number | null;
  permissions: string[];
  signature: SignatureInfo;
  sha256: string | null;
  fileSizeBytes: number;
  abis: string[];
  splits: SplitInfo[];
  debuggable: boolean | null;
  allowBackup: boolean | null;
  testOnly: boolean | null;
  installerPackage: string | null;
  isSystemApp: boolean | null;
  isInstalled: boolean | null;
  installedVersionCode: number | null;
  installedVersionName: string | null;
  warnings: string[];
  importId?: string;
  importName?: string;
}

export interface ImportItem {
  id: string; name: string; sizeBytes: number; modifiedAtMs: number;
}

export interface DownloadEntry {
  id: string; name: string; sizeBytes: number; dateModifiedSec: number;
}

export interface RepoEntry {
  id: string; name: string; sizeBytes: number; kind: string; source: string;
  modifiedAtMs: number; packageName: string | null; versionName: string | null;
  versionCode: number | null; sha256: string | null;
}

export interface Job {
  id: string; type: string; title: string; state: string; // queued|running|succeeded|failed|cancelled
  progress: number; message: string | null; errorCode: string | null; detail?: string | null;
  createdAtMs: number; startedAtMs: number | null; finishedAtMs: number | null;
}

export interface AppSummary {
  packageName: string; label: string; versionName: string | null; versionCode: number;
  minSdk: number | null; targetSdk: number | null; isSystem: boolean; enabled: boolean;
  installerPackage: string | null; sizeBytes: number;
  firstInstallTimeMs: number; lastUpdateTimeMs: number; splitCount: number;
}

export interface AppDetail extends AppSummary {
  debuggable: boolean; allowBackup: boolean | null;
  permissions: string[]; signature: SignatureInfo;
  splits: { fileName: string; sizeBytes: number }[];
  totalSizeBytes: number;
}

export interface BackupSummary {
  id: string; fileName: string; packageName: string; label: string | null;
  versionName: string | null; versionCode: number | null; createdAtMs: number;
  sizeBytes: number; fileCount: number; totalApkBytes: number; manifestValid: boolean;
}

export interface PermissionHit { permission: string; group: string | null; weight: number }

export interface SecurityReport {
  inspection: Inspection;
  grade: string; score: number;
  dangerousPermissions: PermissionHit[];
  privilegedPermissions: PermissionHit[];
  permissionReasons: string[];
  compatibility: {
    minSdkOk: boolean | null; targetSdk: number | null; abiOk: boolean | null;
    deviceAbis: string[]; packageAbis: string[]; note: string | null;
  };
  signatureCheck: {
    signerFingerprint: string | null; installedFingerprint: string | null;
    matchesInstalled: boolean | null; certificateCount: number; certExpired: boolean;
  };
  versionDelta: string; // upgrade | same | downgrade | unknown
  signatureConflictRisk: boolean;
  downgradeRisk: boolean;
  malformed: boolean;
  notes: string[];
}

export interface Comparison {
  aLabel: string | null; bLabel: string | null;
  rows: { field: string; a: string; b: string; same: boolean }[];
  samePackage: boolean; versionDelta: string; signerSame: boolean | null;
  permissionsAdded: string[]; permissionsRemoved: string[]; abisAdded: string[]; abisRemoved: string[];
}

export interface StorageStats {
  internalTotalBytes: number; internalFreeBytes: number; internalAvailableBytes: number;
  appOwnBytes: Record<string, number>;
  topApps: { packageName: string; label: string; sizeBytes: number; isSystem: boolean }[];
}

export interface InstallProfile {
  id: string; name: string; mode: string;
  allowDowngrade: boolean; grantAllRuntimePermissions: boolean; allowTestOnly: boolean;
  userId: number | null; createdAtMs: number;
}

export interface HistoryEntry {
  id: string; timestampMs: number; type: string; title: string;
  target: string | null; status: string; detail: string | null; engine: string | null;
}

export interface InstallOptions {
  mode?: string; allowDowngrade?: boolean; grantAll?: boolean;
  allowTestOnly?: boolean; userId?: number | null;
}
