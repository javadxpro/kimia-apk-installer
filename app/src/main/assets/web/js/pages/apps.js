import { BridgeError, bridge } from '../bridge';
import { state } from '../state';
import { confirmDialog, el, emptyState, formatBytes, formatDate, icon, openModal, permissionLabel, shortHash, spinner, toast, } from '../ui';
export async function renderApps(ctx) {
    const { root, t } = ctx;
    let filter = 'all';
    let sort = 'name';
    let query = '';
    let selectMode = false;
    const selected = new Set();
    root.innerHTML = '';
    const header = el('div', { class: 'page-head' }, [
        el('h1', { text: t('apps_title') }),
        el('p', { class: 'page-sub muted', text: t('apps_subtitle') }),
    ]);
    const searchInput = el('input', {
        class: 'input search-input', type: 'search', placeholder: t('search_apps'),
        'aria-label': t('common_search'),
    });
    let debounce;
    searchInput.addEventListener('input', () => {
        window.clearTimeout(debounce);
        debounce = window.setTimeout(() => { query = searchInput.value.trim(); void load(); }, 320);
    });
    const filterSeg = el('div', { class: 'segmented' });
    ['all', 'user', 'system'].forEach((f) => {
        const btn = el('button', {
            class: 'seg-btn' + (f === filter ? ' active' : ''),
            text: f === 'all' ? t('common_all') : f === 'user' ? t('common_user') : t('common_system'),
            onclick: () => {
                filter = f;
                filterSeg.querySelectorAll('.seg-btn').forEach((b) => b.classList.remove('active'));
                btn.classList.add('active');
                void load();
            },
        });
        filterSeg.appendChild(btn);
    });
    const sortSelect = el('select', {
        class: 'select', onchange: () => { sort = sortSelect.value; void load(); },
    }, [
        el('option', { value: 'name', text: t('sort_name') }),
        el('option', { value: 'size', text: t('sort_size') }),
        el('option', { value: 'updated', text: t('sort_updated') }),
        el('option', { value: 'installed', text: t('sort_installed') }),
    ]);
    const selectBtn = el('button', {
        class: 'btn btn-soft btn-sm', text: t('common_select'),
        onclick: () => {
            selectMode = !selectMode;
            if (!selectMode)
                selected.clear();
            selectBtn.textContent = selectMode ? t('exit_select') : t('common_select');
            selectBtn.classList.toggle('active-soft', selectMode);
            batchBar.classList.toggle('hidden', !selectMode);
            void load();
        },
    });
    const toolbar = el('div', { class: 'toolbar' }, [
        el('div', { class: 'search-wrap' }, [icon('search', 17), searchInput]),
        filterSeg,
        sortSelect,
        selectBtn,
    ]);
    const batchBar = el('div', { class: 'batch-bar hidden' }, [
        el('span', { class: 'muted small', text: t('batch_bar') }),
        batchBtn(ctx, 'extract', t('common_extract'), 'download'),
        batchBtn(ctx, 'backup', t('common_backup'), 'archive'),
        batchBtn(ctx, 'enable', t('common_enable'), 'check'),
        batchBtn(ctx, 'disable', t('common_disable'), 'ban'),
        batchBtn(ctx, 'uninstall', t('common_uninstall'), 'trash', true),
    ]);
    function batchBtn(c, op, label, iconName, danger = false) {
        return el('button', {
            class: `btn btn-sm ${danger ? 'btn-danger-soft' : 'btn-soft'}`,
            onclick: async () => {
                if (!selected.size)
                    return;
                if (op === 'uninstall') {
                    const ok = await confirmDialog({ title: t('confirm_uninstall_title'), body: t('confirm_uninstall_body'), danger: true, confirmText: t('common_uninstall') });
                    if (!ok)
                        return;
                }
                if (op === 'disable') {
                    const ok = await confirmDialog({ title: t('confirm_disable_title'), body: t('confirm_disable_body'), danger: true, confirmText: t('common_disable') });
                    if (!ok)
                        return;
                }
                try {
                    await bridge.call('batchAppOp', { op, packageNames: Array.from(selected), includeSplits: true, keepData: false });
                    toast(t('batch_done'));
                    ctx.navigate('queue');
                }
                catch (e) {
                    toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err');
                }
                void c;
            },
        }, [icon(iconName, 14), el('span', { text: label })]);
    }
    const list = el('div', { class: 'app-list' }, [spinner(t('loading'))]);
    async function load() {
        const res = await bridge.call('listApps', { query, filter, sort }).catch(() => null);
        list.innerHTML = '';
        const apps = res?.apps ?? [];
        if (!apps.length) {
            list.appendChild(emptyState('grid', t('apps_empty')));
            return;
        }
        apps.forEach((app) => list.appendChild(appRow(ctx, app, selectMode, selected, () => void load())));
    }
    root.append(header, toolbar, batchBar, list);
    void load();
}
function appRow(ctx, app, selectMode, selected, reload) {
    const { t } = ctx;
    const monogram = app.label.trim().slice(0, 1).toUpperCase() || '?';
    const check = selectMode ? el('input', {
        type: 'checkbox', class: 'row-check', checked: selected.has(app.packageName),
        onchange: () => {
            const inp = check;
            if (inp.checked)
                selected.add(app.packageName);
            else
                selected.delete(app.packageName);
        },
    }) : el('span');
    const row = el('div', { class: 'card app-row', role: 'button', tabindex: '0' }, [
        check,
        el('div', { class: 'app-avatar', text: monogram }),
        el('div', { class: 'grow' }, [
            el('div', { class: 'app-label ellipsis', text: app.label }),
            el('div', { class: 'muted small mono ellipsis', text: app.packageName }),
            el('div', { class: 'muted small', text: `v${app.versionName ?? '—'} • ${formatBytes(app.sizeBytes)}${app.splitCount ? ` • +${app.splitCount}` : ''}` }),
        ]),
        app.isSystem
            ? el('span', { class: 'chip chip-neutral', text: t('common_system') })
            : el('span', { class: 'chip chip-info', text: t('common_user') }),
        ...(app.enabled ? [] : [el('span', { class: 'chip chip-warn', text: t('disabled_label') })]),
    ]);
    const open = () => { if (!selectMode)
        void openDetail(ctx, app.packageName, reload); };
    row.addEventListener('click', open);
    row.addEventListener('keydown', (e) => { if (e.key === 'Enter')
        open(); });
    return row;
}
async function openDetail(ctx, pkg, reload) {
    const { t, lang } = ctx;
    const body = el('div', { class: 'sheet-body' });
    const close = openModal(pkg, body, { wide: true });
    body.appendChild(spinner(t('loading')));
    const detail = await bridge.call('getAppDetail', { packageName: pkg }).catch(() => null);
    body.innerHTML = '';
    if (!detail) {
        body.appendChild(el('div', { class: 'muted', text: t('err_not_found') }));
        return;
    }
    const rootGranted = state.root?.state === 'granted';
    const includeSplitsInput = el('input', { type: 'checkbox', class: 'switch-input', checked: true });
    const keepDataInput = el('input', { type: 'checkbox', class: 'switch-input' });
    body.appendChild(el('div', { class: 'kv' }, [
        kv(t('common_name'), detail.label),
        kv(t('common_package'), detail.packageName),
        kv(t('common_version'), `${detail.versionName ?? '—'} (${detail.versionCode})`),
        kv(t('min_sdk'), String(detail.minSdk ?? '—')),
        kv(t('target_sdk'), String(detail.targetSdk ?? '—')),
        kv(t('installer_from'), detail.installerPackage ?? '—'),
        kv(t('first_installed'), formatDate(detail.firstInstallTimeMs)),
        kv(t('last_updated'), formatDate(detail.lastUpdateTimeMs)),
        kv(t('common_size'), formatBytes(detail.totalSizeBytes)),
        kv(t('enabled_label'), detail.enabled ? t('common_yes') : t('common_no')),
    ]));
    if (detail.splits.length) {
        body.appendChild(el('div', {}, [
            el('div', { class: 'field-label', text: t('app_splits') }),
            ...detail.splits.map((s) => el('div', { class: 'split-row' }, [
                el('span', { class: 'grow mono small ellipsis', text: s.fileName }),
                el('span', { class: 'muted small', text: formatBytes(s.sizeBytes) }),
            ])),
        ]));
    }
    const certs = detail.signature.certificates;
    if (certs.length) {
        body.appendChild(el('div', {}, [
            el('div', { class: 'field-label', text: t('app_signature') }),
            ...certs.map((c) => el('div', { class: 'cert-box' }, [
                el('div', { class: 'mono small', text: c.subject }),
                el('div', { class: 'muted small mono ellipsis', text: shortHash(c.sha256Fingerprint, 32) }),
            ])),
        ]));
    }
    if (detail.permissions.length) {
        body.appendChild(el('div', {}, [
            el('div', { class: 'field-label', text: `${t('common_permissions')} (${detail.permissions.length})` }),
            el('div', { class: 'perm-chips' }, detail.permissions.slice(0, 40).map((p) => el('span', { class: 'chip chip-neutral', title: p, text: permissionLabel(p, lang) }))),
            ...(detail.permissions.length > 40 ? [el('div', { class: 'muted small', text: `+${detail.permissions.length - 40}` })] : []),
        ]));
    }
    body.appendChild(el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text', text: t('include_splits') }),
        el('span', { class: 'switch' }, [includeSplitsInput, el('span', { class: 'switch-track' })]),
    ]));
    body.appendChild(el('label', { class: 'switch-row' }, [
        el('span', { class: 'switch-text', text: t('keep_data') }),
        el('span', { class: 'switch' }, [keepDataInput, el('span', { class: 'switch-track' })]),
    ]));
    const actions = el('div', { class: 'detail-actions' }, [
        actionBtn(t('common_extract'), 'download', async () => {
            const res = await bridge.call('extractApp', {
                packageName: pkg, includeSplits: includeSplitsInput.checked, saveToDownloads: false,
            }).catch(() => null);
            if (res)
                toast(`${t('extract_done')}: ${res.dirName}`);
        }),
        actionBtn(t('common_backup'), 'archive', async () => {
            await bridge.call('createBackup', { packageName: pkg, includeSplits: includeSplitsInput.checked }).catch(() => null);
            toast(t('backup_started'));
            close();
            ctx.navigate('queue');
        }),
        actionBtn(detail.enabled ? t('common_disable') : t('common_enable'), detail.enabled ? 'ban' : 'check', async () => {
            const ok = await confirmDialog({
                title: detail.enabled ? t('confirm_disable_title') : t('confirm_enable_title'),
                body: detail.enabled ? t('confirm_disable_body') : t('confirm_enable_body'),
                danger: detail.enabled, confirmText: detail.enabled ? t('common_disable') : t('common_enable'),
            });
            if (!ok)
                return;
            const res = await bridge.call('setAppEnabled', {
                packageName: pkg, enabled: !detail.enabled,
            }).catch(() => null);
            if (res?.launchedSystemUi)
                toast(t('requires_root_note'), 'info');
            else if (res)
                toast(res.message, res.success ? 'ok' : 'err');
            close();
            reload();
        }),
        actionBtn(t('common_uninstall'), 'trash', async () => {
            const ok = await confirmDialog({ title: t('confirm_uninstall_title'), body: t('confirm_uninstall_body'), danger: true, confirmText: t('common_uninstall') });
            if (!ok)
                return;
            await bridge.call('uninstallApp', { packageName: pkg, keepData: keepDataInput.checked && rootGranted }).catch(() => null);
            toast(t('uninstall_started'));
            close();
            ctx.navigate('queue');
        }, true),
        actionBtn(t('common_open'), 'play', async () => {
            await bridge.call('openApp', { packageName: pkg }).catch(() => null);
        }),
        actionBtn(t('nav_settings'), 'gear', async () => {
            await bridge.call('openAppSettings', { packageName: pkg }).catch(() => null);
        }),
    ]);
    body.appendChild(actions);
}
function actionBtn(label, iconName, onclick, danger = false) {
    return el('button', { class: `btn btn-sm ${danger ? 'btn-danger-soft' : 'btn-soft'}`, onclick }, [
        icon(iconName, 15), el('span', { text: label }),
    ]);
}
function kv(k, v) {
    return el('div', { class: 'kv-row' }, [
        el('span', { class: 'muted', text: k }),
        el('span', { class: 'kv-val', text: v }),
    ]);
}
