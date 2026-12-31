import { BridgeError, bridge } from '../bridge';
import { confirmDialog, el, emptyState, formatBytes, formatDate, icon, openModal, spinner, toast, } from '../ui';
export async function renderBackups(ctx) {
    const { root, t } = ctx;
    root.innerHTML = '';
    const header = el('div', { class: 'page-head row-between' }, [
        el('div', {}, [
            el('h1', { text: t('backups_title') }),
            el('p', { class: 'page-sub muted', text: t('backups_subtitle') }),
        ]),
        el('button', {
            class: 'btn btn-primary', onclick: () => { void pickAppToBackup(ctx); },
        }, [icon('archive', 16), el('span', { text: t('create_backup') })]),
    ]);
    const scopeNote = el('div', { class: 'notice notice-info' }, [icon('info', 15), el('span', { text: t('backups_scope') })]);
    const list = el('div', { class: 'backup-list' }, [spinner(t('loading'))]);
    async function load() {
        const backups = await bridge.call('listBackups').catch(() => []);
        list.innerHTML = '';
        if (!backups.length) {
            list.appendChild(emptyState('archive', t('no_backups')));
            return;
        }
        backups.forEach((b) => list.appendChild(backupCard(ctx, b, load)));
    }
    root.append(header, scopeNote, list);
    void load();
    const unsub = bridge.onEvent((event) => {
        if (event === 'backups')
            void load();
    });
    ctx.onCleanup(unsub);
}
function backupCard(ctx, b, reload) {
    const { t } = ctx;
    return el('div', { class: 'card backup-card' }, [
        el('div', { class: 'row-between gap' }, [
            el('span', { class: 'file-icon' }, [icon('archive', 20)]),
            el('div', { class: 'grow' }, [
                el('div', { class: 'backup-title ellipsis', text: b.label ?? b.packageName }),
                el('div', { class: 'muted small mono ellipsis', text: b.packageName }),
                el('div', { class: 'muted small', text: `v${b.versionName ?? '—'} • ${formatDate(b.createdAtMs)} • ${formatBytes(b.sizeBytes)} • ${b.fileCount} ${t('backup_files')}` }),
            ]),
            b.manifestValid
                ? el('span', { class: 'chip chip-ok', text: '✓' })
                : el('span', { class: 'chip chip-err', text: '!' }),
        ]),
        el('div', { class: 'row-actions' }, [
            el('button', {
                class: 'btn btn-ghost btn-sm', onclick: async () => {
                    await bridge.call('verifyBackup', { id: b.id }).catch(() => null);
                    toast(t('loading') + '…', 'info');
                    ctx.navigate('queue');
                },
            }, [icon('verified', 15), el('span', { text: t('common_verify') })]),
            el('button', {
                class: 'btn btn-primary btn-sm', onclick: async () => {
                    const ok = await confirmDialog({ title: t('restore_title'), body: t('restore_note'), confirmText: t('common_restore') });
                    if (!ok)
                        return;
                    await bridge.call('restoreBackup', { id: b.id, options: { mode: stateSettingsMode() } }).catch(() => null);
                    ctx.navigate('queue');
                },
            }, [icon('rotate', 15), el('span', { text: t('common_restore') })]),
            el('button', {
                class: 'icon-btn', title: t('common_share'), 'aria-label': t('common_share'),
                onclick: async () => { await bridge.call('shareBackup', { id: b.id }).catch(() => null); },
            }, [icon('share', 16)]),
            el('button', {
                class: 'icon-btn danger', title: t('common_delete'), 'aria-label': t('common_delete'),
                onclick: async () => {
                    const ok = await confirmDialog({ title: t('delete_backup_title'), body: t('delete_backup_body'), danger: true, confirmText: t('common_delete') });
                    if (!ok)
                        return;
                    await bridge.call('deleteBackup', { id: b.id }).catch(() => null);
                    toast(t('toast_deleted'));
                    reload();
                },
            }, [icon('trash', 16)]),
        ]),
    ]);
}
function stateSettingsMode() {
    // Read via window-level state import avoided to keep this module lean;
    // restoreBackup without options uses AUTO on the native side.
    return 'auto';
}
async function pickAppToBackup(ctx) {
    const { t } = ctx;
    const body = el('div', { class: 'sheet-body' });
    const close = openModal(t('pick_app'), body, { wide: true });
    body.appendChild(spinner(t('loading')));
    const res = await bridge.call('listApps', { filter: 'user', sort: 'name' }).catch(() => null);
    body.innerHTML = '';
    const apps = (res?.apps ?? []).filter((a) => a.enabled);
    if (!apps.length) {
        body.appendChild(el('div', { class: 'muted', text: t('apps_empty') }));
        return;
    }
    const search = el('input', { class: 'input', type: 'search', placeholder: t('search_apps') });
    const list = el('div', { class: 'picker-list' });
    function draw(q = '') {
        list.innerHTML = '';
        apps
            .filter((a) => !q || a.label.toLowerCase().includes(q) || a.packageName.includes(q))
            .slice(0, 80)
            .forEach((a) => {
            list.appendChild(el('button', {
                class: 'picker-row',
                onclick: async () => {
                    try {
                        await bridge.call('createBackup', { packageName: a.packageName, includeSplits: true });
                        toast(t('backup_started'));
                        close();
                        ctx.navigate('queue');
                    }
                    catch (e) {
                        toast(e instanceof BridgeError ? e.message : t('err_generic'), 'err');
                    }
                },
            }, [
                el('span', { class: 'app-avatar sm', text: a.label.trim().slice(0, 1).toUpperCase() }),
                el('span', { class: 'grow', text: a.label }),
                el('span', { class: 'muted small', text: `v${a.versionName ?? '—'}` }),
            ]));
        });
    }
    search.addEventListener('input', () => draw(search.value.trim().toLowerCase()));
    draw();
    body.append(search, list);
}
