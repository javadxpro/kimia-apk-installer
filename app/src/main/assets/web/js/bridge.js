// Bridge client: talks to Kotlin via window.KimiaNative (in the Android
// WebView) or to a clearly-labelled in-browser preview implementation when
// the page is opened outside the app. The preview NEVER pretends to install:
// jobs it runs are marked as simulations.
export class BridgeError extends Error {
    constructor(code, message) {
        super(message);
        this.code = code;
    }
}
export const isNativeAvailable = typeof window !== 'undefined' && !!window.KimiaNative && !!window.KimiaNativeBridge;
class NativeBridge {
    constructor() {
        this.isPreview = false;
        this.pending = new Map();
        this.handlers = new Set();
        this.seq = 0;
        window.KimiaNativeBridge = {
            onNativeResult: (json) => {
                let msg;
                try {
                    msg = JSON.parse(json);
                }
                catch {
                    return;
                }
                if (typeof msg['event'] === 'string') {
                    const event = msg['event'];
                    const data = msg['data'];
                    this.handlers.forEach((h) => { try {
                        h(event, data);
                    }
                    catch { /* ignore */ } });
                    return;
                }
                const id = msg['id'];
                if (!id)
                    return;
                const entry = this.pending.get(id);
                if (!entry)
                    return;
                this.pending.delete(id);
                if (msg['ok'] === true) {
                    entry.resolve(msg['data']);
                }
                else {
                    const err = (msg['error'] ?? {});
                    entry.reject(new BridgeError(err.code ?? 'INTERNAL', err.message ?? 'Native error'));
                }
            },
        };
    }
    async waitToken() {
        const start = Date.now();
        while (!window.__KIMIA_TOKEN__) {
            if (Date.now() - start > 10000)
                throw new BridgeError('TIMEOUT', 'Bridge token timed out');
            await new Promise((r) => setTimeout(r, 25));
        }
        return window.__KIMIA_TOKEN__;
    }
    async call(method, params = {}) {
        const token = await this.waitToken();
        const id = `req-${++this.seq}-${Date.now().toString(36)}`;
        return new Promise((resolve, reject) => {
            this.pending.set(id, { resolve: (v) => resolve(v), reject });
            try {
                window.KimiaNative.postMessage(JSON.stringify({ id, token, method, params }));
            }
            catch (e) {
                this.pending.delete(id);
                reject(e instanceof BridgeError ? e : new BridgeError('POST_FAILED', String(e)));
            }
        });
    }
    onEvent(handler) {
        this.handlers.add(handler);
        return () => { this.handlers.delete(handler); };
    }
}
const PV_SETTINGS_KEY = 'kimia.preview.settings.v1';
const defaultSettings = () => ({
    theme: 'dark', language: 'system', engineMode: 'auto',
    confirmBeforeInstall: true, allowDowngradeDefault: false,
    grantAllDefault: false, keepHistory: true,
    repositoryTreeUri: null, lastUserId: null,
});
const SEED_APPS = [
    { packageName: 'com.example.chat', label: 'Chat', versionName: '4.2.0', versionCode: 40200, minSdk: 26, targetSdk: 34, isSystem: false, enabled: true, installerPackage: 'com.android.vending', sizeBytes: 48000000, firstInstallTimeMs: Date.now() - 1000 * 86400 * 90, lastUpdateTimeMs: Date.now() - 1000 * 86400 * 3, splitCount: 2 },
    { packageName: 'com.example.maps', label: 'Maps', versionName: '12.0.1', versionCode: 12001, minSdk: 24, targetSdk: 34, isSystem: false, enabled: true, installerPackage: 'com.android.vending', sizeBytes: 112000000, firstInstallTimeMs: Date.now() - 1000 * 86400 * 200, lastUpdateTimeMs: Date.now() - 1000 * 86400 * 1, splitCount: 3 },
    { packageName: 'android', label: 'Android System', versionName: '14', versionCode: 34, minSdk: 34, targetSdk: 34, isSystem: true, enabled: true, installerPackage: null, sizeBytes: 28000000, firstInstallTimeMs: 0, lastUpdateTimeMs: 0, splitCount: 0 },
    { packageName: 'com.example.gallery', label: 'Gallery', versionName: '2.8.4', versionCode: 284, minSdk: 26, targetSdk: 33, isSystem: false, enabled: true, installerPackage: 'com.apkpure.aegon', sizeBytes: 19500000, firstInstallTimeMs: Date.now() - 1000 * 86400 * 40, lastUpdateTimeMs: Date.now() - 1000 * 86400 * 9, splitCount: 0 },
];
async function sha256Of(blob) {
    const buf = await blob.arrayBuffer();
    const digest = await crypto.subtle.digest('SHA-256', buf);
    return Array.from(new Uint8Array(digest)).map((b) => b.toString(16).padStart(2, '0')).join('');
}
class PreviewBridge {
    constructor() {
        this.isPreview = true;
        this.handlers = new Set();
        this.seq = 0;
        this.imports = [];
        this.jobs = [];
        this.backups = [
            {
                id: 'com.example.chat_4.2.0_1700000000000', fileName: 'com.example.chat_4.2.0_1700000000000.kimia-backup.zip',
                packageName: 'com.example.chat', label: 'Chat', versionName: '4.2.0', versionCode: 40200,
                createdAtMs: 1700000000000, sizeBytes: 49200000, fileCount: 3, totalApkBytes: 48000000, manifestValid: true,
            },
        ];
        this.profiles = InstallProfileDefaults();
        this.history = [
            { id: 'h1', timestampMs: Date.now() - 3600000, type: 'install', title: 'Install Gallery', target: 'com.example.gallery', status: 'success', detail: 'Installed', engine: 'standard' },
            { id: 'h2', timestampMs: Date.now() - 7200000, type: 'backup', title: 'Backup created', target: 'com.example.chat', status: 'success', detail: 'com.example.chat_4.2.0_1700000000000.kimia-backup.zip', engine: null },
        ];
        this.chunkSessions = new Map();
        try {
            const raw = localStorage.getItem(PV_SETTINGS_KEY);
            this.settings = raw ? { ...defaultSettings(), ...JSON.parse(raw) } : defaultSettings();
        }
        catch {
            this.settings = defaultSettings();
        }
    }
    emit(event, data) {
        this.handlers.forEach((h) => { try {
            h(event, data);
        }
        catch { /* ignore */ } });
    }
    nextId(prefix) {
        return `${prefix}-${++this.seq}-${Date.now().toString(36)}`;
    }
    onEvent(handler) {
        this.handlers.add(handler);
        return () => { this.handlers.delete(handler); };
    }
    recordHistory(type, title, target, status, detail, engine) {
        if (!this.settings.keepHistory)
            return;
        this.history.unshift({
            id: this.nextId('h'), timestampMs: Date.now(), type, title, target, status, detail, engine,
        });
        this.history = this.history.slice(0, 500);
    }
    syntheticInspection(item, wantHash) {
        const lower = item.name.toLowerCase();
        const kind = lower.endsWith('.xapk') ? 'XAPK' : lower.endsWith('.apkm') ? 'APKM' : lower.endsWith('.apk') ? 'SINGLE_APK' : 'UNKNOWN';
        const stem = item.name.replace(/\.[^.]+$/, '');
        const isBundle = kind === 'XAPK' || kind === 'APKM';
        const splits = isBundle
            ? [
                { fileName: 'base.apk', sizeBytes: Math.round(item.sizeBytes * 0.7), kind: 'BASE', splitName: null, abi: null },
                { fileName: 'split_config.arm64_v8a.apk', sizeBytes: Math.round(item.sizeBytes * 0.3), kind: 'CONFIG_SPLIT', splitName: 'config.arm64_v8a', abi: 'arm64-v8a' },
            ]
            : [{ fileName: item.name, sizeBytes: item.sizeBytes, kind: 'BASE', splitName: null, abi: null }];
        void wantHash;
        return {
            kind,
            packageName: /[a-z]+\.[a-z0-9_.]+/i.test(stem) ? stem.split(/[\s_-]+v?\d/)[0] ?? stem : null,
            label: stem,
            versionName: '1.0.0 (preview)',
            versionCode: 100,
            minSdk: 26, targetSdk: 34,
            permissions: ['android.permission.INTERNET', 'android.permission.ACCESS_NETWORK_STATE', 'android.permission.CAMERA'],
            signature: {
                certificates: [{
                        subject: 'CN=Preview, O=KIMIA Preview', issuer: 'CN=Preview CA',
                        serialNumberHex: '01', sha256Fingerprint: '00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF',
                        notBeforeMs: 0, notAfterMs: 4102444800000, signatureAlgorithm: 'SHA256withRSA',
                    }],
                hasV1Scheme: false, hasV2OrLaterScheme: true,
            },
            sha256: item.sha256 ?? null,
            fileSizeBytes: item.sizeBytes,
            abis: isBundle ? ['arm64-v8a'] : [],
            splits,
            debuggable: false, allowBackup: true, testOnly: false,
            installerPackage: null, isSystemApp: false,
            isInstalled: false, installedVersionCode: null, installedVersionName: null,
            warnings: [],
            importId: item.id, importName: item.name,
        };
    }
    startSimulatedJob(type, title, onDone) {
        const job = {
            id: this.nextId('job'), type, title, state: 'running', progress: 0,
            message: 'Preview simulation…', errorCode: null, detail: null,
            createdAtMs: Date.now(), startedAtMs: Date.now(), finishedAtMs: null,
        };
        this.jobs.unshift(job);
        this.emit('job', { ...job });
        const timer = window.setInterval(() => {
            if (job.state === 'cancelled') {
                window.clearInterval(timer);
                return;
            }
            job.progress = Math.min(1, job.progress + 0.08 + Math.random() * 0.1);
            job.message = `Preview simulation… ${Math.round(job.progress * 100)}%`;
            if (job.progress >= 1) {
                window.clearInterval(timer);
                job.state = 'succeeded';
                job.finishedAtMs = Date.now();
                job.message = 'Done (preview simulation)';
                job.detail = job.message;
                onDone?.(job);
            }
            this.emit('job', { ...job });
        }, 160);
        job._timer = timer;
        return job.id;
    }
    cancelJob(id) {
        const job = this.jobs.find((j) => j.id === id);
        if (!job)
            return jobObj(false);
        const timer = job._timer;
        if (timer)
            window.clearInterval(timer);
        job.state = 'cancelled';
        job.finishedAtMs = Date.now();
        this.emit('job', { ...job });
        return jobObj(true);
    }
    async call(method, params = {}) {
        const importsJson = () => this.imports.map((i) => ({
            id: i.id, name: i.name, sizeBytes: i.sizeBytes, modifiedAtMs: i.modifiedAtMs,
        }));
        switch (method) {
            case 'getBootstrap': {
                const ua = navigator.userAgent;
                const boot = {
                    app: { packageName: 'com.kimia.apkinstaller', versionName: '1.0.0 (preview)', versionCode: 1, minSdk: 26, targetSdk: 35 },
                    device: {
                        manufacturer: 'Preview', brand: 'Browser', model: ua.slice(0, 48), device: 'preview',
                        androidRelease: '—', sdkInt: 35, supportedAbis: ['arm64-v8a', 'armeabi-v7a'], currentUserId: 0,
                    },
                    webViewVersion: null,
                    root: { state: 'not_rooted', suPath: null, checkedAtMs: Date.now(), managers: [] },
                    settings: this.settings,
                    features: { multiPackageSessions: true, chunkedImport: true, rootEngine: true },
                };
                return boot;
            }
            case 'getSettings': return this.settings;
            case 'setSettings': {
                this.settings = { ...this.settings, ...params };
                try {
                    localStorage.setItem(PV_SETTINGS_KEY, JSON.stringify(this.settings));
                }
                catch { /* ignore */ }
                return this.settings;
            }
            case 'getRootStatus':
            case 'requestRoot': {
                const st = { state: 'not_rooted', suPath: null, checkedAtMs: Date.now(), managers: [], users: [] };
                return st;
            }
            case 'getRootDiagnostics': return { state: 'not_rooted', note: 'Preview: no root shell in browser' };
            case 'listUsers': return { currentUserId: 0, users: [{ id: 0, name: 'owner' }] };
            case 'pickFiles': {
                const input = document.createElement('input');
                input.type = 'file';
                input.multiple = true;
                input.accept = '.apk,.xapk,.apkm,application/vnd.android.package-archive,application/zip';
                input.onchange = async () => {
                    for (const f of Array.from(input.files ?? [])) {
                        const item = {
                            id: this.nextId('import'), name: f.name, sizeBytes: f.size, modifiedAtMs: f.lastModified, file: f,
                        };
                        item.sha256 = await sha256Of(f).catch(() => undefined);
                        this.imports.unshift(item);
                    }
                    this.emit('imports', importsJson());
                };
                input.click();
                return { started: true };
            }
            case 'pickDirectory':
            case 'requestNotificationPermission':
            case 'requestLegacyStoragePermission':
                return { started: true, requested: true };
            case 'listImports': return importsJson();
            case 'inspectImport': {
                const item = this.imports.find((i) => i.id === params['id']);
                if (!item)
                    throw new BridgeError('NOT_FOUND', 'Import not found');
                if (!item.sha256 && item.file)
                    item.sha256 = await sha256Of(item.file).catch(() => undefined);
                return this.syntheticInspection(item, params['hash'] !== false);
            }
            case 'deleteImport': {
                const before = this.imports.length;
                this.imports = this.imports.filter((i) => i.id !== params['id']);
                return { deleted: this.imports.length < before };
            }
            case 'shareImport': {
                const item = this.imports.find((i) => i.id === params['id']);
                if (item?.file)
                    downloadBlob(item.file, item.name);
                return { shared: true };
            }
            case 'saveImportToDownloads': return { savedTo: '(browser download)' };
            case 'importChunkStart': {
                const id = this.nextId('chunk');
                this.chunkSessions.set(id, { name: String(params['name'] ?? 'package.apk'), parts: [] });
                return { sessionId: id };
            }
            case 'importChunk': {
                const s = this.chunkSessions.get(String(params['sessionId']));
                if (s) {
                    const bin = atob(String(params['data'] ?? ''));
                    const bytes = new Uint8Array(bin.length);
                    for (let i = 0; i < bin.length; i++)
                        bytes[i] = bin.charCodeAt(i);
                    s.parts.push(bytes);
                }
                return null;
            }
            case 'importChunkFinish': {
                const s = this.chunkSessions.get(String(params['sessionId']));
                if (!s)
                    throw new BridgeError('BAD_PARAMS', 'Unknown chunk session');
                this.chunkSessions.delete(String(params['sessionId']));
                const total = s.parts.reduce((a, p) => a + p.length, 0);
                const merged = new Uint8Array(total);
                let off = 0;
                for (const p of s.parts) {
                    merged.set(p, off);
                    off += p.length;
                }
                const blob = new Blob([merged]);
                const item = {
                    id: this.nextId('import'), name: s.name, sizeBytes: total, modifiedAtMs: Date.now(), file: blob,
                };
                item.sha256 = await sha256Of(blob).catch(() => undefined);
                this.imports.unshift(item);
                this.emit('imports', importsJson());
                return { id: item.id, name: item.name, sizeBytes: item.sizeBytes, modifiedAtMs: item.modifiedAtMs };
            }
            case 'importChunkAbort':
                this.chunkSessions.delete(String(params['sessionId']));
                return null;
            case 'listDownloads': return { needsLegacyPermission: false, entries: [] };
            case 'inspectDownload': throw new BridgeError('NOT_FOUND', 'Preview: downloads unavailable');
            case 'listRepository': {
                const entries = this.imports.map((i) => ({
                    id: `import://${i.id}`, name: i.name, sizeBytes: i.sizeBytes, kind: 'UNKNOWN',
                    source: 'IMPORTS', modifiedAtMs: i.modifiedAtMs, packageName: null, versionName: null, versionCode: null, sha256: i.sha256 ?? null,
                }));
                return { hasDirectory: false, entries };
            }
            case 'scanRepository': return { hasDirectory: false, count: this.imports.length, truncated: false };
            case 'inspectRepo': {
                const id = String(params['id'] ?? '');
                if (id.startsWith('import://')) {
                    return this.call('inspectImport', { id: id.slice('import://'.length), hash: params['hash'] });
                }
                throw new BridgeError('NOT_FOUND', 'Preview repository entry not found');
            }
            case 'enqueueInstall': {
                const ids = params['importIds'] ?? [];
                const first = this.imports.find((i) => i.id === ids[0]);
                const title = `Install ${first?.name ?? 'package'}`;
                const jobId = this.startSimulatedJob('install', title, (job) => {
                    job.detail = 'Installed (preview simulation)';
                    this.recordHistory('install', title, first?.name ?? null, 'success', 'Preview simulation', 'standard');
                    this.emit('job', { ...job });
                });
                return { jobId };
            }
            case 'getQueue': return this.jobs.map((j) => ({ ...j }));
            case 'cancelJob': return this.cancelJob(String(params['id'] ?? ''));
            case 'retryJob': {
                const src = this.jobs.find((j) => j.id === params['id']);
                if (!src)
                    throw new BridgeError('NOT_RETRYABLE', 'Job cannot be retried');
                const jobId = this.startSimulatedJob(src.type, src.title);
                return { jobId };
            }
            case 'moveJob': return { moved: true };
            case 'clearFinishedJobs':
                this.jobs = this.jobs.filter((j) => j.state === 'running' || j.state === 'queued');
                return null;
            case 'listApps': {
                const q = String(params['query'] ?? '').toLowerCase();
                const filter = String(params['filter'] ?? 'all');
                let apps = SEED_APPS.filter((a) => (filter === 'all' || (filter === 'system' ? a.isSystem : !a.isSystem)) &&
                    (!q || a.label.toLowerCase().includes(q) || a.packageName.includes(q)));
                const sort = String(params['sort'] ?? 'name');
                apps = [...apps].sort((x, y) => sort === 'size' ? y.sizeBytes - x.sizeBytes :
                    sort === 'updated' ? y.lastUpdateTimeMs - x.lastUpdateTimeMs :
                        x.label.localeCompare(y.label));
                return { apps };
            }
            case 'getAppDetail': {
                const pkg = String(params['packageName'] ?? '');
                const base = SEED_APPS.find((a) => a.packageName === pkg);
                if (!base)
                    throw new BridgeError('NOT_FOUND', 'App not found');
                const detail = {
                    ...base, debuggable: false, allowBackup: true,
                    permissions: ['android.permission.INTERNET', 'android.permission.CAMERA'],
                    signature: {
                        certificates: [{
                                subject: 'CN=Preview', issuer: 'CN=Preview CA', serialNumberHex: '02',
                                sha256Fingerprint: 'FF:EE:DD:CC:BB:AA:99:88:77:66:55:44:33:22:11:00:FF:EE:DD:CC:BB:AA:99:88:77:66:55:44:33:22:11:00',
                                notBeforeMs: 0, notAfterMs: 4102444800000, signatureAlgorithm: 'SHA256withRSA',
                            }],
                        hasV1Scheme: false, hasV2OrLaterScheme: true,
                    },
                    splits: [{ fileName: 'base.apk', sizeBytes: base.sizeBytes }],
                    totalSizeBytes: base.sizeBytes,
                };
                return detail;
            }
            case 'extractApp': return { dirName: `${String(params['packageName'] ?? 'app')}_extract`, files: ['base.apk'] };
            case 'shareExport': return { shared: true };
            case 'setAppEnabled': return { success: false, message: 'Preview: requires root (unavailable in browser)', launchedSystemUi: false };
            case 'uninstallApp': {
                const jobId = this.startSimulatedJob('uninstall', `Uninstall ${String(params['packageName'] ?? '')}`);
                return { jobId };
            }
            case 'batchAppOp': {
                const pkgs = params['packageNames'] ?? [];
                const jobId = this.startSimulatedJob('app_batch', `Batch ${String(params['op'] ?? '')} (${pkgs.length})`);
                return { jobId };
            }
            case 'openAppSettings': return null;
            case 'openApp': return { opened: false };
            case 'createBackup': {
                const pkg = String(params['packageName'] ?? 'app');
                const jobId = this.startSimulatedJob('backup', `Backup ${pkg}`, (job) => {
                    const ts = Date.now();
                    const summary = {
                        id: `${pkg}_1.0_${ts}`, fileName: `${pkg}_1.0_${ts}.kimia-backup.zip`, packageName: pkg,
                        label: pkg, versionName: '1.0', versionCode: 100, createdAtMs: ts,
                        sizeBytes: 12000000, fileCount: 1, totalApkBytes: 11000000, manifestValid: true,
                    };
                    this.backups.unshift(summary);
                    job.detail = JSON.stringify({ backupId: summary.id, fileName: summary.fileName, sizeBytes: summary.sizeBytes });
                    this.recordHistory('backup', `Backup ${pkg}`, pkg, 'success', summary.fileName, null);
                    this.emit('job', { ...job });
                    this.emit('backups', this.backups);
                });
                return { jobId };
            }
            case 'batchBackup': {
                const jobId = this.startSimulatedJob('backup', 'Batch backup');
                return { jobId };
            }
            case 'listBackups': return this.backups;
            case 'verifyBackup': {
                const jobId = this.startSimulatedJob('verify', 'Verify backup', (job) => {
                    job.detail = JSON.stringify({ verified: true, detail: 'Verified (preview)' });
                    this.emit('job', { ...job });
                });
                return { jobId };
            }
            case 'restoreBackup': {
                const jobId = this.startSimulatedJob('install', 'Restore backup (preview)');
                return { jobId };
            }
            case 'deleteBackup':
                this.backups = this.backups.filter((b) => b.id !== params['id']);
                return { deleted: true };
            case 'shareBackup': return { shared: true };
            case 'analyzeImport':
            case 'analyzePackage': {
                let inspection;
                if (method === 'analyzeImport') {
                    const item = this.imports.find((i) => i.id === params['id']);
                    if (!item)
                        throw new BridgeError('NOT_FOUND', 'Import not found');
                    inspection = this.syntheticInspection(item, true);
                }
                else {
                    const detail = await this.call('getAppDetail', { packageName: params['packageName'] });
                    inspection = {
                        kind: 'SINGLE_APK', packageName: detail.packageName, label: detail.label,
                        versionName: detail.versionName, versionCode: detail.versionCode,
                        minSdk: detail.minSdk, targetSdk: detail.targetSdk,
                        permissions: detail.permissions, signature: detail.signature,
                        sha256: null, fileSizeBytes: detail.sizeBytes, abis: [],
                        splits: detail.splits.map((s) => ({ ...s, kind: 'BASE', splitName: null, abi: null })),
                        debuggable: detail.debuggable, allowBackup: detail.allowBackup, testOnly: false,
                        installerPackage: detail.installerPackage, isSystemApp: detail.isSystem,
                        isInstalled: true, installedVersionCode: detail.versionCode, installedVersionName: detail.versionName,
                        warnings: [],
                    };
                }
                const report = {
                    inspection, grade: 'medium', score: 4,
                    dangerousPermissions: [{ permission: 'android.permission.CAMERA', group: 'CAMERA', weight: 3 }],
                    privilegedPermissions: [],
                    permissionReasons: ['1 dangerous runtime permission(s)'],
                    compatibility: { minSdkOk: true, targetSdk: inspection.targetSdk, abiOk: null, deviceAbis: ['arm64-v8a'], packageAbis: inspection.abis, note: null },
                    signatureCheck: {
                        signerFingerprint: inspection.signature.certificates[0]?.sha256Fingerprint ?? null,
                        installedFingerprint: null, matchesInstalled: null,
                        certificateCount: inspection.signature.certificates.length, certExpired: false,
                    },
                    versionDelta: 'unknown', signatureConflictRisk: false, downgradeRisk: false, malformed: false,
                    notes: ['Preview analysis — synthetic data.'],
                };
                return report;
            }
            case 'comparePackages': {
                const side = async (s) => {
                    if (s['kind'] === 'import') {
                        const item = this.imports.find((i) => i.id === s['id']);
                        if (!item)
                            throw new BridgeError('NOT_FOUND', 'Import not found');
                        return this.syntheticInspection(item, false);
                    }
                    const detail = await this.call('getAppDetail', { packageName: s['packageName'] });
                    return {
                        kind: 'SINGLE_APK', packageName: detail.packageName, label: detail.label,
                        versionName: detail.versionName, versionCode: detail.versionCode,
                        minSdk: detail.minSdk, targetSdk: detail.targetSdk, permissions: detail.permissions,
                        signature: detail.signature, sha256: null, fileSizeBytes: detail.sizeBytes, abis: [],
                        splits: [], debuggable: detail.debuggable, allowBackup: detail.allowBackup, testOnly: false,
                        installerPackage: detail.installerPackage, isSystemApp: detail.isSystem, isInstalled: true,
                        installedVersionCode: null, installedVersionName: null, warnings: [],
                    };
                };
                const a = await side((params['a'] ?? {}));
                const b = await side((params['b'] ?? {}));
                const rows = [
                    { field: 'packageName', a: a.packageName ?? '—', b: b.packageName ?? '—', same: a.packageName === b.packageName },
                    { field: 'versionName', a: a.versionName ?? '—', b: b.versionName ?? '—', same: a.versionName === b.versionName },
                    { field: 'permissions', a: String(a.permissions.length), b: String(b.permissions.length), same: a.permissions.length === b.permissions.length },
                ];
                const cmp = {
                    aLabel: a.label, bLabel: b.label, rows,
                    samePackage: !!a.packageName && a.packageName === b.packageName,
                    versionDelta: (b.versionCode ?? 0) > (a.versionCode ?? 0) ? 'upgrade' : (b.versionCode ?? 0) < (a.versionCode ?? 0) ? 'downgrade' : 'same',
                    signerSame: null,
                    permissionsAdded: b.permissions.filter((p) => !a.permissions.includes(p)),
                    permissionsRemoved: a.permissions.filter((p) => !b.permissions.includes(p)),
                    abisAdded: [], abisRemoved: [],
                };
                return cmp;
            }
            case 'getStorageStats': {
                let quota = 1000000000;
                let usage = 250000000;
                try {
                    const est = await navigator.storage?.estimate?.();
                    if (est?.quota)
                        quota = est.quota;
                    if (est?.usage)
                        usage = est.usage;
                }
                catch { /* ignore */ }
                const stats = {
                    internalTotalBytes: quota, internalFreeBytes: Math.max(0, quota - usage), internalAvailableBytes: Math.max(0, quota - usage),
                    appOwnBytes: { imports: this.imports.reduce((a, i) => a + i.sizeBytes, 0), backups: 49200000, exports: 0, work: 0, cache: 1200000 },
                    topApps: SEED_APPS.filter((a) => !a.isSystem).map((a) => ({ packageName: a.packageName, label: a.label, sizeBytes: a.sizeBytes, isSystem: a.isSystem })),
                };
                return stats;
            }
            case 'findDuplicates': {
                const jobId = this.startSimulatedJob('scan', 'Duplicate scan (preview)');
                return { jobId };
            }
            case 'listProfiles': return this.profiles;
            case 'saveProfile': {
                const p = params['profile'];
                const idx = this.profiles.findIndex((x) => x.id === p.id);
                if (idx >= 0)
                    this.profiles[idx] = p;
                else
                    this.profiles.push(p);
                return { saved: true, profiles: this.profiles };
            }
            case 'deleteProfile':
                this.profiles = this.profiles.filter((p) => p.id !== params['id']);
                return { profiles: this.profiles };
            case 'getHistory': {
                const type = params['type'];
                const entries = this.history.filter((h) => !type || type === 'all' || h.type === type);
                return { entries: entries.slice(0, Number(params['limit'] ?? 200)) };
            }
            case 'clearHistory':
                this.history = [];
                return null;
            case 'exportHistory': {
                downloadText(JSON.stringify(this.history, null, 2), 'kimia-history.json');
                return { fileName: 'kimia-history.json', shared: false };
            }
            case 'getDiagnostics':
                return {
                    generatedAtMs: Date.now(),
                    note: 'Preview diagnostics (browser)',
                    userAgent: navigator.userAgent,
                    language: navigator.language,
                    root: { state: 'not_rooted' },
                };
            case 'exportDiagnostics': {
                const data = await this.call('getDiagnostics');
                downloadText(JSON.stringify(data, null, 2), 'kimia-diagnostics.json');
                return { fileName: 'kimia-diagnostics.json', shared: false };
            }
            default:
                throw new BridgeError('UNKNOWN_METHOD', `Unknown method (preview): ${method}`);
        }
    }
}
function jobObj(ok) {
    return { cancelled: ok };
}
function downloadBlob(blob, name) {
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = name;
    a.click();
    setTimeout(() => URL.revokeObjectURL(url), 4000);
}
function downloadText(text, name) {
    downloadBlob(new Blob([text], { type: 'application/json' }), name);
}
function InstallProfileDefaults() {
    const now = Date.now();
    return [
        { id: 'pv-std', name: 'Standard (safe)', mode: 'STANDARD', allowDowngrade: false, grantAllRuntimePermissions: false, allowTestOnly: false, userId: null, createdAtMs: now },
        { id: 'pv-auto', name: 'Auto', mode: 'AUTO', allowDowngrade: false, grantAllRuntimePermissions: false, allowTestOnly: false, userId: null, createdAtMs: now },
        { id: 'pv-root', name: 'Root silent', mode: 'ROOT', allowDowngrade: false, grantAllRuntimePermissions: true, allowTestOnly: false, userId: null, createdAtMs: now },
    ];
}
export const bridge = isNativeAvailable ? new NativeBridge() : new PreviewBridge();
