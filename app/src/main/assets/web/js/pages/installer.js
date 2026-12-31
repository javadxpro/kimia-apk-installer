import { BridgeError, bridge } from '../bridge';
import { state } from '../state';
import { confirmDialog, el, emptyState, formatBytes, icon, openModal, permissionLabel, progressBar, shortHash, spinner, toast, } from '../ui';
const DANGEROUS = new Set([
    'android.permission.CAMERA', 'android.permission.RECORD_AUDIO',
    'android.permission.ACCESS_FINE_LOCATION', 'android.permission.ACCESS_COARSE_LOCATION',
    'android.permission.READ_SMS', 'android.permission.SEND_SMS', 'android.permission.RECEIVE_SMS',
    'android.permission.READ_CONTACTS', 'android.permission.WRITE_CONTACTS',
    'android.permission.CALL_PHONE', 'android.permission.READ_PHONE_STATE',
    'android.permission.READ_EXTERNAL_STORAGE', 'android.permission.WRITE_EXTERNAL_STORAGE',
    'android.permission.READ_MEDIA_IMAGES', 'android.permission.READ_MEDIA_VIDEO', 'android.permission.READ_MEDIA_AUDIO',
    'android.permission.BODY_SENSORS', 'android.permission.READ_CALENDAR',
]);
export async function renderInstaller(ctx) {
    const { root, t, lang } = ctx;
    const param = (ctx.param ?? {});
    root.innerHTML = '';
    const selected = new Set();
    const header = el('div', { class: 'page-head row-between' }, [
        el('div', {}, [
            el('h1', { text: t('installer_title') }),
            el('p', { class: 'page-sub muted', text: t('installer_subtitle') }),
        ]),
        el('button', {
            class: 'btn btn-primary', id: 'install-set-btn', disabled: true,
            onclick: () => { void installSelectedAsSet(); },
        }, [icon('download', 16), el('span', { text: t('install_set') })]),
    ]);
    const dropzone = el('button', { class: 'dropzone', type: 'button' }, [
        el('div', { class: 'dropzone-icon' }, [icon('upload', 26)]),
        el('div', { class: 'dropzone-title', text: t('drop_title') }),
        el('div', { class: 'muted small', text: t('drop_hint') }),
        el('span', { class: 'btn btn-soft btn-sm', text: t('drop_browse') }),
    ]);
    dropzone.addEventListener('click', async () => {
        await bridge.call('pickFiles').catch(() => null);
    });
    dropzone.addEventListener('dragover', (e) => { e.preventDefault(); dropzone.classList.add('dragging'); });
    dropzone.addEventListener('dragleave', () => dropzone.classList.remove('dragging'));
    dropzone.addEventListener('drop', async (e) => {
        e.preventDefault();
        dropzone.classList.remove('dragging');
        const files = Array.from(e.dataTransfer?.files ?? []);
        if (files.length)
            await importDroppedFiles(files);
    });
    const importsSection = el('div', {}, [
        el('h2', { class: 'section-title', text: t('imports_title') }),
        el('div', { id: 'imports-list' }),
    ]);
    const downloadsSection = el('div', { class: 'card' }, [
        el('div', { class: 'card-head' }, [
            icon('folder', 18), el('span', { text: t('downloads_title') }),
            el('button', { class: 'btn btn-ghost btn-sm', text: t('common_refresh'), onclick: () => { void loadDownloads(); } }),
        ]),
        el('div', { id: 'downloads-body' }, [el('div', { class: 'muted small', text: t('loading') })]),
    ]);
    root.append(header, dropzone, importsSection, downloadsSection);
    async function refreshImports() {
        const items = await bridge.call('listImports').catch(() => []);
        state.imports = items;
        drawImports(items);
    }
    function drawImports(items) {
        const holder = root.querySelector('#imports-list');
        if (!holder)
            return;
        holder.innerHTML = '';
        if (!items.length) {
            holder.appendChild(emptyState('file', t('imports_empty')));
            updateSetButton();
            return;
        }
        items.forEach((item) => holder.appendChild(importRow(ctx, item, selected, {
            onToggle: updateSetButton,
            onChanged: () => { void refreshImports(); },
            openInstallSheet: (ids, insp) => { void openInstallSheet(ctx, ids, insp); },
        })));
        updateSetButton();
    }
    function updateSetButton() {
        const btn = root.querySelector('#install-set-btn');
        if (btn)
            btn.disabled = selected.size === 0;
    }
    async function installSelectedAsSet() {
        const ids = Array.from(selected);
        if (!ids.length)
            return;
        const settings = state.settings;
        if (settings && !settings.confirmBeforeInstall) {
            await enqueueInstall(ctx, ids, {
                mode: settings.engineMode,
                allowDowngrade: settings.allowDowngradeDefault,
                grantAll: settings.grantAllDefault,
            });
            return;
        }
        await openInstallSheet(ctx, ids, null);
    }
    async function importDroppedFiles(files) {
        const pkgs = files.filter((f) => /\.(apk|xapk|apkm)$/i.test(f.name));
        if (!pkgs.length) {
            toast(t('err_generic'), 'err');
            return;
        }
        for (const file of pkgs) {
            try {
                await importFileChunks(ctx, file);
            }
            catch (e) {
                toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err');
            }
        }
        await refreshImports();
        // Auto-inspect the newest imports for immediate feedback.
        for (const item of state.imports.slice(0, pkgs.length)) {
            void inspectOne(item.id);
        }
    }
    async function inspectOne(id) {
        const insp = await bridge.call('inspectImport', { id, hash: true }).catch(() => null);
        if (insp) {
            state.inspections.set(id, insp);
            await refreshImports();
        }
    }
    async function loadDownloads() {
        const holder = root.querySelector('#downloads-body');
        if (!holder)
            return;
        holder.innerHTML = '';
        holder.appendChild(spinner(t('loading')));
        const res = await bridge.call('listDownloads').catch(() => null);
        holder.innerHTML = '';
        if (!res) {
            holder.appendChild(el('div', { class: 'muted', text: t('err_generic') }));
            return;
        }
        if (res.needsLegacyPermission) {
            holder.appendChild(el('div', { class: 'inline-actions' }, [
                el('span', { class: 'muted small', text: t('downloads_need_perm') }),
                el('button', {
                    class: 'btn btn-soft btn-sm', text: t('downloads_request_perm'),
                    onclick: async () => { await bridge.call('requestLegacyStoragePermission').catch(() => null); },
                }),
            ]));
            return;
        }
        if (!res.entries.length) {
            holder.appendChild(el('div', { class: 'muted small', text: t('downloads_empty') }));
            return;
        }
        res.entries.forEach((entry) => {
            holder.appendChild(el('div', { class: 'list-row' }, [
                icon('file', 18),
                el('div', { class: 'grow' }, [
                    el('div', { class: 'ellipsis', text: entry.name }),
                    el('div', { class: 'muted small', text: formatBytes(entry.sizeBytes) }),
                ]),
                el('button', {
                    class: 'btn btn-soft btn-sm', text: t('common_inspect'),
                    onclick: async () => {
                        const insp = await bridge.call('inspectDownload', { id: entry.id, hash: true }).catch(() => null);
                        if (insp?.importId)
                            state.inspections.set(insp.importId, insp);
                        await refreshImports();
                    },
                }),
            ]));
        });
    }
    // Native events: imports changed elsewhere (picker/intent) or downloads permission result.
    const unsub = bridge.onEvent((event) => {
        if (event === 'imports')
            void refreshImports();
        if (event === 'downloads')
            void loadDownloads();
    });
    ctx.onCleanup(unsub);
    await refreshImports();
    void loadDownloads();
    if (param.files?.length) {
        await importDroppedFiles(param.files);
    }
    if (param.importId && !state.inspections.has(param.importId)) {
        void inspectOne(param.importId);
    }
    void lang;
}
function kindBadge(insp, t) {
    if (!insp)
        return el('span', { class: 'chip chip-neutral', text: t('common_unknown') });
    const cls = insp.kind === 'SINGLE_APK' ? 'chip chip-info' : insp.kind === 'UNKNOWN' ? 'chip chip-err' : 'chip chip-ok';
    return el('span', { class: cls, text: insp.kind });
}
function importRow(ctx, item, selected, hooks) {
    const { t, lang } = ctx;
    const insp = state.inspections.get(item.id);
    const dangerCount = insp ? insp.permissions.filter((p) => DANGEROUS.has(p)).length : 0;
    const checkbox = el('input', {
        type: 'checkbox', class: 'row-check', 'aria-label': t('common_select'),
        onchange: () => {
            if (checkbox.checked)
                selected.add(item.id);
            else
                selected.delete(item.id);
            hooks.onToggle();
        },
    });
    if (selected.has(item.id))
        checkbox.checked = true;
    const detail = [];
    if (insp) {
        const delta = versionDelta(insp);
        detail.push(el('div', { class: 'muted small' }, [
            el('span', { class: 'mono', text: insp.packageName ?? '—' }),
            el('span', { text: ` • v${insp.versionName ?? '—'} (${insp.versionCode ?? '—'})` }),
            ...(insp.isInstalled ? [el('span', { class: `chip chip-${delta === 'downgrade' ? 'warn' : 'ok'}`, text: ' ' + t(delta === 'downgrade' ? 'insp_delta_downgrade' : delta === 'upgrade' ? 'insp_delta_upgrade' : 'insp_delta_same') })] : []),
        ]));
        if (insp.warnings.length) {
            detail.push(el('div', { class: 'warn-line' }, [icon('alert', 14), el('span', { text: insp.warnings[0] ?? '' })]));
        }
    }
    const row = el('div', { class: 'card import-row' }, [
        el('div', { class: 'row-between gap' }, [
            checkbox,
            el('span', { class: 'file-icon' }, [icon('box', 20)]),
            el('div', { class: 'grow' }, [
                el('div', { class: 'import-name ellipsis', text: item.name }),
                el('div', { class: 'muted small', text: formatBytes(item.sizeBytes) }),
                ...detail,
            ]),
            kindBadge(insp, t),
        ]),
        el('div', { class: 'row-actions' }, [
            el('button', {
                class: 'btn btn-ghost btn-sm', onclick: async () => {
                    const fresh = await bridge.call('inspectImport', { id: item.id, hash: true }).catch(() => null);
                    if (fresh) {
                        state.inspections.set(item.id, fresh);
                        hooks.onChanged();
                    }
                },
            }, [icon('eye', 15), el('span', { text: t('common_inspect') })]),
            el('button', {
                class: 'btn btn-primary btn-sm', onclick: async () => {
                    const fresh = insp ?? await bridge.call('inspectImport', { id: item.id, hash: true }).catch(() => null);
                    if (fresh)
                        state.inspections.set(item.id, fresh);
                    const settings = state.settings;
                    if (settings && !settings.confirmBeforeInstall) {
                        await enqueueInstall(ctx, [item.id], {
                            mode: settings.engineMode,
                            allowDowngrade: settings.allowDowngradeDefault,
                            grantAll: settings.grantAllDefault,
                        });
                    }
                    else {
                        hooks.openInstallSheet([item.id], fresh);
                    }
                },
            }, [icon('download', 15), el('span', { text: t('common_install') })]),
            el('button', {
                class: 'btn btn-ghost btn-sm',
                onclick: () => ctx.navigate('security', { importId: item.id }),
            }, [icon('shield', 15), el('span', { text: t('common_analyze') })]),
            el('button', {
                class: 'icon-btn', title: t('common_share'), 'aria-label': t('common_share'),
                onclick: async () => { await bridge.call('shareImport', { id: item.id }).catch(() => null); },
            }, [icon('share', 16)]),
            el('button', {
                class: 'icon-btn danger', title: t('common_delete'), 'aria-label': t('common_delete'),
                onclick: async () => {
                    const ok = await confirmDialog({ title: t('confirm_delete_title'), body: t('confirm_delete_body'), danger: true, confirmText: t('common_delete') });
                    if (!ok)
                        return;
                    await bridge.call('deleteImport', { id: item.id }).catch(() => null);
                    state.inspections.delete(item.id);
                    selected.delete(item.id);
                    hooks.onChanged();
                    toast(t('toast_deleted'));
                },
            }, [icon('trash', 16)]),
        ]),
        ...(insp?.splits?.length ? [el('div', { class: 'muted small splits-line', text: `${t('splits_title')}: ${insp.splits.map((s) => s.fileName).join(', ')}` })] : []),
        ...(insp ? [el('div', { class: 'perm-line' }, [
                el('span', { class: 'muted small', text: `${t('common_permissions')}: ${insp.permissions.length}` }),
                ...(dangerCount ? [el('span', { class: 'chip chip-warn', text: `${dangerCount} ⚠` })] : []),
                ...(insp.sha256 ? [el('span', { class: 'mono muted small', text: `SHA-256 ${shortHash(insp.sha256, 12)}` })] : []),
            ])] : []),
    ]);
    void lang;
    return row;
}
export function versionDelta(insp) {
    if (!insp.isInstalled)
        return 'unknown';
    if (insp.versionCode !== null && insp.installedVersionCode !== null) {
        if (insp.versionCode > insp.installedVersionCode)
            return 'upgrade';
        if (insp.versionCode < insp.installedVersionCode)
            return 'downgrade';
        return 'same';
    }
    return 'unknown';
}
// ---------------------------------------------------------------------------
// Install sheet
// ---------------------------------------------------------------------------
async function openInstallSheet(ctx, importIds, inspection) {
    const { t, lang } = ctx;
    const body = el('div', { class: 'sheet-body' });
    const close = openModal(t('sheet_install_title'), body, { wide: true });
    const insp = inspection ?? (importIds.length === 1
        ? await bridge.call('inspectImport', { id: importIds[0], hash: true }).catch(() => null)
        : null);
    const profiles = await bridge.call('listProfiles').catch(() => []);
    const rootGranted = state.root?.state === 'granted';
    let users = [];
    if (rootGranted) {
        const res = await bridge.call('listUsers').catch(() => null);
        users = res?.users ?? [];
    }
    body.innerHTML = '';
    // Summary
    if (insp) {
        const delta = versionDelta(insp);
        body.appendChild(el('div', { class: 'sheet-summary' }, [
            el('div', { class: 'sheet-app' }, [
                el('div', { class: 'file-icon lg' }, [icon('box', 26)]),
                el('div', { class: 'grow' }, [
                    el('div', { class: 'sheet-label', text: insp.label ?? insp.packageName ?? '—' }),
                    el('div', { class: 'muted small mono', text: insp.packageName ?? '' }),
                ]),
                kindBadge(insp, t),
            ]),
            el('div', { class: 'kv' }, [
                kv(t('insp_candidate'), `v${insp.versionName ?? '—'} (${insp.versionCode ?? '—'})`),
                kv(t('insp_installed'), insp.isInstalled ? `v${insp.installedVersionName ?? '—'} (${insp.installedVersionCode ?? '—'})` : t('common_none')),
                kv(t('common_size'), formatBytes(insp.fileSizeBytes)),
                kv('ABI', insp.abis.join(', ') || '—'),
            ]),
            el('div', { class: 'auto-lines' }, [
                insp.isInstalled
                    ? el('div', { class: `notice ${delta === 'downgrade' ? 'notice-warn' : 'notice-ok'}` }, [icon(delta === 'downgrade' ? 'alert' : 'check', 15), el('span', { text: t(delta === 'downgrade' ? 'warn_downgrade' : 'signer_match') })])
                    : el('div', { class: 'notice notice-info' }, [icon('info', 15), el('span', { text: t('signer_unknown') })]),
                ...(insp.minSdk ? [el('div', { class: 'notice notice-info' }, [icon('info', 15), el('span', { text: `${t('min_sdk')}: ${insp.minSdk}` })])] : []),
            ]),
            ...(insp.splits.length > 1 ? [el('div', {}, [
                    el('div', { class: 'field-label', text: t('splits_title') }),
                    ...insp.splits.map((s) => el('div', { class: 'split-row' }, [
                        el('span', { class: `chip ${s.kind === 'BASE' ? 'chip-ok' : 'chip-neutral'}`, text: t(s.kind === 'BASE' ? 'split_base' : s.kind === 'CONFIG_SPLIT' ? 'split_config' : 'split_split') }),
                        el('span', { class: 'grow ellipsis mono small', text: s.fileName }),
                        el('span', { class: 'muted small', text: formatBytes(s.sizeBytes) }),
                    ])),
                ])] : []),
            el('div', { class: 'muted small', text: `${t('common_permissions')}: ${insp.permissions.length} — ${insp.permissions.slice(0, 6).map((p) => permissionLabel(p, lang)).join(', ')}${insp.permissions.length > 6 ? '…' : ''}` }),
        ]));
    }
    else if (importIds.length > 1) {
        body.appendChild(el('div', { class: 'notice notice-info' }, [icon('layers', 15), el('span', { text: `${importIds.length} APKs — ${t('install_set')}` })]));
    }
    // Profile select
    const profileSelect = el('select', { class: 'select wide' }, [
        el('option', { value: '', text: t('profile_none') }),
        ...profiles.map((p) => el('option', { value: p.id, text: p.name })),
    ]);
    // Mode segmented
    const settings = state.settings;
    let mode = settings?.engineMode ?? 'auto';
    const modeButtons = new Map();
    const modeSeg = el('div', { class: 'segmented' });
    ['auto', 'root', 'standard'].forEach((m) => {
        const btn = el('button', {
            class: 'seg-btn' + (m === mode ? ' active' : ''),
            text: t(m === 'auto' ? 'mode_auto' : m === 'root' ? 'mode_root' : 'mode_standard'),
            onclick: () => {
                mode = m;
                modeButtons.forEach((b, k) => b.classList.toggle('active', k === m));
                syncRootOnly();
            },
        });
        modeButtons.set(m, btn);
        modeSeg.appendChild(btn);
    });
    const modeDesc = el('div', { class: 'muted small', text: '' });
    const syncModeDesc = () => {
        modeDesc.textContent = mode === 'auto' ? t('mode_auto_desc') : mode === 'root' ? t('mode_root_desc') : t('mode_standard_desc');
    };
    const downgradeInput = el('input', { type: 'checkbox', class: 'switch-input', checked: settings?.allowDowngradeDefault ?? false });
    const grantInput = el('input', { type: 'checkbox', class: 'switch-input', checked: settings?.grantAllDefault ?? false });
    const testInput = el('input', { type: 'checkbox', class: 'switch-input' });
    const grantRow = el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text', text: t('opt_grant') }),
        el('span', { class: 'switch' }, [grantInput, el('span', { class: 'switch-track' })]),
    ]);
    const testRow = el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text', text: t('opt_test') }),
        el('span', { class: 'switch' }, [testInput, el('span', { class: 'switch-track' })]),
    ]);
    function syncRootOnly() {
        const rootOnly = mode === 'standard';
        grantRow.classList.toggle('disabled', rootOnly);
        testRow.classList.toggle('disabled', rootOnly);
        grantInput.disabled = rootOnly;
        testInput.disabled = rootOnly;
        syncModeDesc();
    }
    profileSelect.addEventListener('change', () => {
        const p = profiles.find((x) => x.id === profileSelect.value);
        if (!p)
            return;
        mode = p.mode.toLowerCase();
        modeButtons.forEach((b, k) => b.classList.toggle('active', k === mode));
        downgradeInput.checked = p.allowDowngrade;
        grantInput.checked = p.grantAllRuntimePermissions;
        testInput.checked = p.allowTestOnly;
        syncRootOnly();
        if (p.userId !== null && p.userId !== undefined)
            userSelect.value = String(p.userId);
    });
    const userSelect = el('select', { class: 'select wide' }, [
        el('option', { value: '', text: t('opt_user_current') }),
        ...users.map((u) => el('option', { value: String(u.id), text: `${u.name} (${u.id})` })),
    ]);
    const optionsBlock = el('div', {}, [
        el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('sheet_profile') }), profileSelect]),
        el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('sheet_mode') }), modeSeg, modeDesc]),
        el('label', { class: 'switch-row' }, [
            el('span', { class: 'switch-text' }, [
                el('span', { text: t('opt_downgrade') }),
                el('span', { class: 'muted small block', text: t('opt_downgrade_hint') }),
            ]),
            el('span', { class: 'switch' }, [downgradeInput, el('span', { class: 'switch-track' })]),
        ]),
        grantRow,
        testRow,
        ...(rootGranted && users.length > 1
            ? [el('div', { class: 'field' }, [el('label', { class: 'field-label', text: t('opt_user') }), userSelect])]
            : []),
        ...(mode === 'root' && !rootGranted
            ? [el('div', { class: 'notice notice-warn' }, [icon('alert', 15), el('span', { text: t('err_requires_root') })])]
            : []),
    ]);
    const actions = el('div', { class: 'modal-actions sticky' }, [
        el('button', { class: 'btn btn-ghost', text: t('common_cancel'), onclick: () => close() }),
        el('button', {
            class: 'btn btn-primary grow-btn', onclick: async () => {
                close();
                await enqueueInstall(ctx, importIds, {
                    mode,
                    allowDowngrade: downgradeInput.checked,
                    grantAll: grantInput.checked,
                    allowTestOnly: testInput.checked,
                    userId: userSelect.value ? Number(userSelect.value) : null,
                }, profileSelect.value || undefined);
            },
        }, [icon('download', 16), el('span', { text: t('btn_install_now') })]),
    ]);
    body.append(optionsBlock, actions);
    syncRootOnly();
}
async function enqueueInstall(ctx, importIds, options, profileId) {
    try {
        await bridge.call('enqueueInstall', {
            importIds,
            profileId,
            options: {
                mode: options.mode,
                allowDowngrade: options.allowDowngrade ?? false,
                grantAll: options.grantAll ?? false,
                allowTestOnly: options.allowTestOnly ?? false,
                userId: options.userId ?? null,
            },
        });
        toast(ctx.t('queued_toast'));
        ctx.navigate('queue');
    }
    catch (e) {
        toast(e instanceof BridgeError ? e.message : ctx.t('err_generic'), 'err');
    }
}
function kv(k, v) {
    return el('div', { class: 'kv-row' }, [
        el('span', { class: 'muted', text: k }),
        el('span', { class: 'kv-val', text: v }),
    ]);
}
// ---------------------------------------------------------------------------
// Chunked import (drag & drop — works in WebView and preview)
// ---------------------------------------------------------------------------
async function importFileChunks(ctx, file) {
    const res = await bridge.call('importChunkStart', { name: file.name, size: file.size });
    const sessionId = res.sessionId;
    const CHUNK = 256 * 1024;
    try {
        for (let offset = 0; offset < file.size; offset += CHUNK) {
            const slice = file.slice(offset, offset + CHUNK);
            const buf = new Uint8Array(await slice.arrayBuffer());
            await bridge.call('importChunk', { sessionId, data: base64FromBytes(buf) });
        }
        if (file.size === 0) {
            await bridge.call('importChunk', { sessionId, data: base64FromBytes(new Uint8Array(0)) });
        }
        await bridge.call('importChunkFinish', { sessionId });
    }
    catch (e) {
        await bridge.call('importChunkAbort', { sessionId }).catch(() => null);
        throw e;
    }
    void ctx;
}
function base64FromBytes(bytes) {
    let binary = '';
    const STEP = 0x8000;
    for (let i = 0; i < bytes.length; i += STEP) {
        binary += String.fromCharCode(...bytes.subarray(i, i + STEP));
    }
    return btoa(binary);
}
export function installerIcon(name) {
    return icon(name, 18);
}
export { progressBar };
